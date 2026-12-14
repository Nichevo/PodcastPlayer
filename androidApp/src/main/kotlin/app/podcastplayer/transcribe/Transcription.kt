package app.podcastplayer.transcribe

import app.podcastplayer.diagnostics.CrashLog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Schedules on-device transcription: overnight while charging by default, or right away when asked. */
object Transcription {
    const val CHANNEL = "transcription"
    private const val WORK = "transcribe"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Transcription", NotificationManager.IMPORTANCE_LOW))
        }
    }

    /** Runs the background queue when the phone's conditions allow (charging, battery not low). */
    suspend fun schedule(context: Context) {
        val app = context.applicationContext as PodcastApp
        val s = app.repository.settings.current()
        if (!s.onDeviceTranscription || !WhisperModelStore.isInstalled(context, WhisperModels.byId(s.whisperModel))) return
        val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiresStorageNotLow(true)
                    .setRequiresCharging(s.transcribeOnlyWhileCharging)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    /** Transcribes one episode now, whatever the charging rule says, then carries on with the queue if allowed. */
    suspend fun transcribeNow(context: Context, episodeId: Long) {
        val app = context.applicationContext as PodcastApp
        app.repository.db.transcripts().upsert(TranscriptEntity(episodeId, TranscriptStatus.QUEUED, TranscriptSource.ON_DEVICE))
        val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
            .setInputData(workDataOf(TranscribeWorker.KEY_EPISODE to episodeId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    fun stop(context: Context) {
        WhisperNative.abort()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    fun isCharging(context: Context): Boolean =
        context.getSystemService(BatteryManager::class.java)?.isCharging == true
}

/**
 * Works through episodes that need a transcript: Up Next first, then other downloaded,
 * unplayed episodes, newest first. Publisher transcripts are used when the feed has one,
 * except for podcasts with automatic ad skipping, which need times that match the
 * downloaded file (ads are inserted per download).
 */
class TranscribeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_EPISODE = "episodeId"
        private const val NOTIFICATION_ID = 0x7a5c
        private const val CHUNK_MS = 10 * 60_000L
    }

    private val app get() = applicationContext as PodcastApp
    @Volatile private var progressText = ""
    @Volatile private var progress = 0f

    override suspend fun doWork(): Result = CrashLog.during("transcribe") { work() }

    private suspend fun work(): Result = withContext(Dispatchers.IO) {
        coroutineContext[Job]?.invokeOnCompletion { if (it != null) WhisperNative.abort() }
        val repo = app.repository
        val settings = repo.settings.current()
        repo.db.transcripts().requeueStuck()
        val manualId = inputData.getLong(KEY_EPISODE, -1).takeIf { it > 0 }
        if (manualId == null && !settings.onDeviceTranscription) return@withContext Result.success()
        val model = WhisperModels.byId(settings.whisperModel)
        val modelFile = WhisperModelStore.file(applicationContext, model)
        if (!WhisperModelStore.isInstalled(applicationContext, model)) {
            manualId?.let { fail(it, "Download a transcription model in Settings first") }
            return@withContext Result.success()
        }
        if (!WhisperNative.available) {
            manualId?.let { fail(it, "On-device transcription isn't available on this phone") }
            return@withContext Result.success()
        }

        runCatching { setForeground(foreground()) }
        val tried = HashSet<Long>()
        var next: Long? = manualId
        WhisperNative.open(modelFile).use { session ->
            while (!isStopped) {
                val id = next ?: nextCandidate(settings, tried) ?: break
                next = null
                tried += id
                if (id != manualId && (!settings.onDeviceTranscription ||
                        (settings.transcribeOnlyWhileCharging && !Transcription.isCharging(applicationContext)))
                ) break
                transcribe(session, id, model)
            }
        }
        Result.success()
    }

    private suspend fun fail(id: Long, message: String) {
        app.repository.db.transcripts().upsert(TranscriptEntity(id, TranscriptStatus.FAILED, TranscriptSource.ON_DEVICE, error = message))
    }

    private suspend fun nextCandidate(settings: AppSettings, tried: Set<Long>): Long? {
        val db = app.repository.db
        val statuses = db.transcripts().all().associateBy { it.episodeId }
        val podcasts = db.podcasts().all().associateBy { it.id }
        val queue = db.queue().ids()
        val downloaded = db.episodes().downloaded().map { it.episode }.filter { !it.played }.sortedByDescending { it.publishedAt }
        val byId = (db.episodes().getAll(queue) + downloaded).associateBy { it.id }
        val order = (queue + downloaded.map { it.id }).distinct()
        for (id in order) {
            if (id in tried) continue
            val e = byId[id] ?: continue
            if (e.downloadState != DownloadState.DONE || e.downloadPath?.let { File(it).exists() } != true) continue
            val t = statuses[id]
            val autoSkip = podcasts[e.podcastId]?.autoSkipAds == true
            val needs = when {
                t == null -> true
                t.status == TranscriptStatus.QUEUED -> true
                t.status == TranscriptStatus.DONE -> t.source == TranscriptSource.FEED && autoSkip
                t.status == TranscriptStatus.FAILED -> t.source == TranscriptSource.FEED
                else -> false
            }
            if (!needs) continue
            // A publisher transcript is instant and free: use it unless ads need exact times.
            if (t == null && settings.fetchFeedTranscripts && !autoSkip && app.repository.transcripts.hasFeedTranscript(e)) {
                if (app.repository.transcripts.fetchFromFeed(id)) continue
            }
            return id
        }
        return null
    }

    private suspend fun transcribe(session: WhisperNative.Session, id: Long, model: WhisperModel) = coroutineScope {
        val db = app.repository.db
        val e = db.episodes().get(id) ?: return@coroutineScope
        val file = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() }
        if (file == null) {
            fail(id, "Download the episode first")
            return@coroutineScope
        }
        db.transcripts().upsert(TranscriptEntity(id, TranscriptStatus.WORKING, TranscriptSource.ON_DEVICE, model.id))
        val durationMs = (e.durationSec ?: 0) * 1000
        progress = 0f
        progressText = e.title
        val ticker = launch {
            while (isActive) {
                delay(3_000)
                db.transcripts().setProgress(id, progress)
                runCatching { setForeground(foreground()) }
            }
        }
        val segments = ArrayList<TranscriptSegment>()
        val language = if (model.englishOnly) "en" else "auto"
        var aborted = false
        try {
            AudioDecoder(file).decode(
                chunkSamples = (CHUNK_MS * AudioDecoder.RATE / 1000).toInt(),
                isStopped = { isStopped },
                onProgress = { pos -> if (durationMs > 0) progress = (pos.toFloat() / durationMs * 0.95f).coerceIn(0f, 0.99f) },
                onChunk = { samples, offsetMs ->
                    val result = session.transcribe(samples, offsetMs, WhisperNative.threads(), language)
                    if (result == null) { aborted = true; false } else { segments += result; true }
                },
            )
        } catch (ex: Exception) {
            ticker.cancel()
            fail(id, ex.message ?: "Couldn't read the audio file")
            return@coroutineScope
        }
        ticker.cancel()
        when {
            aborted || isStopped -> db.transcripts().upsert(TranscriptEntity(id, TranscriptStatus.QUEUED, TranscriptSource.ON_DEVICE, model.id))
            segments.isEmpty() -> fail(id, "No speech found")
            else -> app.repository.transcripts.save(id, Transcripts.merge(Transcripts.normalize(segments, durationMs.takeIf { it > 0 })), TranscriptSource.ON_DEVICE, model.id)
        }
    }

    private fun foreground(): ForegroundInfo {
        Transcription.ensureChannel(applicationContext)
        val pct = (progress * 100).toInt()
        val n = NotificationCompat.Builder(applicationContext, Transcription.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Transcribing")
            .setContentText(progressText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct, pct == 0)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(NOTIFICATION_ID, n, type)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground()
}
