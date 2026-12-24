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
import app.podcastplayer.core.transcript.TranscribePlan.Need
import app.podcastplayer.core.transcript.PartialTranscript
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.export.PcHelper
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    suspend fun schedule(context: Context, replace: Boolean = false) {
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
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
    }

    /**
     * The listener changed how transcription works: a background run that's waiting or going starts
     * over under the new settings (its progress is kept), or stops. One asked for by hand goes on.
     */
    suspend fun settingsChanged(context: Context) {
        if (live.value?.manual == true) return
        val repo = (context.applicationContext as PodcastApp).repository
        if (repo.settings.current().onDeviceTranscription) return schedule(context, replace = true)
        stop(context)
        repo.db.transcripts().requeueStuck()
    }

    /** Transcribes one episode now, whatever the charging rule says, then carries on with the queue if allowed. */
    suspend fun transcribeNow(context: Context, episodeId: Long) {
        val transcripts = (context.applicationContext as PodcastApp).repository.db.transcripts()
        // A transcript that's already there stays readable until the new one is ready.
        if (transcripts.get(episodeId)?.status != TranscriptStatus.DONE) {
            transcripts.upsert(TranscriptEntity(episodeId, TranscriptStatus.QUEUED, TranscriptSource.ON_DEVICE))
        }
        val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
            .setInputData(workDataOf(TranscribeWorker.KEY_EPISODE to episodeId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    fun stop(context: Context) {
        WhisperNative.abort()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    /**
     * What the phone is transcribing right now; null when idle. [redo]: there's a transcript already,
     * shown until the new one is ready. [manual]: asked for by hand, not picked from the queue.
     */
    data class Live(val episodeId: Long, val title: String, val progress: Float, val redo: Boolean, val manual: Boolean) {
        val redoingForAds: Boolean get() = redo && !manual
    }
    val live = MutableStateFlow<Live?>(null)

    fun isCharging(context: Context): Boolean =
        context.getSystemService(BatteryManager::class.java)?.isCharging == true
}

/**
 * Works through the transcription queue (see [TranscribePlan]): Up Next first, then your usual
 * shows, then everything else downloaded. Publisher transcripts are used straight away; episodes
 * you're likely to hear are redone on the phone when ads are marked, because ads are inserted per
 * download and only a transcript of the file itself has the right times.
 *
 * Work is saved after every 10-minute chunk, so an interruption resumes where it stopped, and a
 * newly queued episode that matters more takes over at the next chunk.
 */
class TranscribeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_EPISODE = "episodeId"
        private const val NOTIFICATION_ID = 0x7a5c
        /**
         * Two minutes: progress is saved, the thread count re-checked and Up Next re-checked this often.
         * (Ten-minute chunks could outlast Android's 10-minute limit on background jobs and never finish.)
         */
        private const val CHUNK_MS = 2 * 60_000L

        /** One run at a time: a request that replaces a running one waits until that has let go of the model. */
        private val engine = Mutex()
    }

    private val app get() = applicationContext as PodcastApp
    @Volatile private var progressText = ""
    @Volatile private var progress = 0f

    private enum class Outcome { DONE, STOPPED, PREEMPTED, FAILED }

    override suspend fun doWork(): Result = engine.withLock {
        CrashLog.during("transcribe") {
            try { work() } finally { Transcription.live.value = null }
        }
    }

    private suspend fun work(): Result = withContext(Dispatchers.IO) {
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

        val usual = TranscribeQueue.usualShows(applicationContext)
        // Half-done work for episodes that have since been deleted.
        PartialTranscripts.progressMs(applicationContext).keys.forEach { pid ->
            if (repo.db.episodes().get(pid)?.downloadState != DownloadState.DONE) PartialTranscripts.delete(applicationContext, pid)
        }
        val foregroundOk = runCatching { setForeground(foreground()) }.isSuccess
        TranscribeSpeed.noteRun(applicationContext, foregroundOk)
        val tried = HashSet<Long>()
        var next: Long? = manualId
        var conditionsLost = false
        WhisperNative.open(modelFile).use { session ->
            // whisper itself only stops when it's told to: do that the moment this run is cancelled
            // (its time is up, or a newer request took its place).
            val stopper = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { WhisperNative.abort() }
            }
            while (!isStopped) {
                val id = next ?: nextEntry(settings, usual, tried)?.episode?.id ?: break
                val manual = id == manualId
                next = null
                if (!manual && (settings.transcribeOnlyWhileCharging && !Transcription.isCharging(applicationContext))) {
                    conditionsLost = true
                    break
                }
                when (transcribe(session, id, model, manual, usual, tried)) {
                    // Something more urgent came up: it's picked next, this one resumes later.
                    Outcome.PREEMPTED -> {}
                    else -> tried += id
                }
            }
            stopper.cancel()
        }
        // Stopped by the system (charger out, time limit) or by us: run again when allowed.
        if (isStopped || conditionsLost) Result.retry() else Result.success()
    }

    /** The PC helper is running and has this one: it's much faster there. */
    private suspend fun leftToPc(entry: TranscribeQueue.Entry): Boolean =
        entry.need != Need.FEED_FIRST && PcHelper.leaveToPc(applicationContext, entry.episode.id)

    /** Notes why [id] has no transcript, unless it has one or the listener deleted it. */
    private suspend fun fail(id: Long, message: String) {
        val transcripts = app.repository.db.transcripts()
        val status = transcripts.get(id)?.status
        if (status == TranscriptStatus.DONE || status == TranscriptStatus.DELETED) return
        transcripts.upsert(TranscriptEntity(id, TranscriptStatus.FAILED, TranscriptSource.ON_DEVICE, error = message))
    }

    /** The listener deleted the transcript of [id], maybe while this run was making it. */
    private suspend fun deleted(id: Long): Boolean =
        app.repository.db.transcripts().get(id)?.status == TranscriptStatus.DELETED

    /** The first episode that needs work, fetching publisher transcripts on the way (they're instant). */
    private suspend fun nextEntry(settings: AppSettings, usual: Set<Long>?, tried: Set<Long>): TranscribeQueue.Entry? {
        val fetched = HashSet<Long>()
        while (true) {
            val entry = TranscribeQueue.build(applicationContext, settings, usual)
                .firstOrNull {
                    it.workable && it.episode.id !in tried && !(it.need == Need.FEED_FIRST && it.episode.id in fetched) &&
                        !leftToPc(it)
                }
                ?: return null
            if (entry.need != Need.FEED_FIRST) return entry
            fetched += entry.episode.id
            // Saved: look again, it may still want redoing for ads. Failed: it's recorded and transcribed on the phone.
            if (!app.repository.transcripts.fetchFromFeed(entry.episode.id)) return entry.copy(need = Need.TRANSCRIBE)
        }
    }

    private suspend fun transcribe(
        session: WhisperNative.Session,
        id: Long,
        model: WhisperModel,
        manual: Boolean,
        usual: Set<Long>?,
        tried: Set<Long>,
    ): Outcome = coroutineScope {
        val db = app.repository.db
        if (deleted(id)) return@coroutineScope Outcome.STOPPED
        val e = db.episodes().get(id) ?: return@coroutineScope Outcome.FAILED
        val file = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() }
        if (file == null) {
            fail(id, "Download the episode first")
            return@coroutineScope Outcome.FAILED
        }
        // Redoing one that's there (the publisher's for ads, or by request): keep showing it until the new one is ready.
        val upgrade = db.transcripts().get(id)?.status == TranscriptStatus.DONE
        if (!upgrade) db.transcripts().upsert(TranscriptEntity(id, TranscriptStatus.WORKING, TranscriptSource.ON_DEVICE, model.id))
        val durationMs = (e.durationSec ?: 0) * 1000
        val partial = PartialTranscripts.load(applicationContext, id, model.id, file.length())
        val segments = ArrayList<TranscriptSegment>(partial?.segments.orEmpty())
        val resumeMs = partial?.doneMs ?: 0L
        var computeMs = partial?.computeMs ?: 0L
        progress = if (durationMs > 0) (resumeMs.toFloat() / durationMs * 0.95f).coerceIn(0f, 0.99f) else 0f
        progressText = e.title
        Transcription.live.value = Transcription.Live(id, e.title, progress, upgrade, manual)
        val ticker = launch {
            while (isActive) {
                delay(3_000)
                if (!upgrade) db.transcripts().setProgress(id, progress)
                Transcription.live.value = Transcription.Live(id, e.title, progress, upgrade, manual)
                runCatching { setForeground(foreground()) }
            }
        }
        val language = if (model.englishOnly) "en" else "auto"
        var aborted = false
        var preempted = false
        var firstChunk = true
        try {
            AudioDecoder(file).decode(
                chunkSamples = (CHUNK_MS * AudioDecoder.RATE / 1000).toInt(),
                startMs = resumeMs,
                isStopped = { isStopped },
                onProgress = { pos -> if (durationMs > 0) progress = (pos.toFloat() / durationMs * 0.95f).coerceIn(0f, 0.99f) },
                onChunk = { samples, offsetMs ->
                    val started = System.currentTimeMillis()
                    val threads = WhisperNative.threads()
                    val result = session.transcribe(samples, offsetMs, threads, language)
                    if (result == null) {
                        aborted = true
                        false
                    } else {
                        computeMs += System.currentTimeMillis() - started
                        // Seeking lands on the frame at or before the resume point: drop lines already kept.
                        segments += if (firstChunk && resumeMs > 0) result.filter { it.startMs >= resumeMs - 1_000 } else result
                        firstChunk = false
                        val doneMs = offsetMs + samples.size * 1000L / AudioDecoder.RATE
                        PartialTranscripts.save(applicationContext, id, PartialTranscript(model.id, doneMs, segments, computeMs, file.length()))
                        TranscribeSpeed.record(
                            applicationContext, samples.size * 1000L / AudioDecoder.RATE, System.currentTimeMillis() - started,
                            threads, WhisperNative.usableCores(), model.id,
                        )
                        when {
                            runBlocking { deleted(id) } -> false
                            !manual && runBlocking { morePressing(id, usual, tried) } -> {
                                preempted = true
                                false
                            }
                            else -> true
                        }
                    }
                },
            )
        } catch (ex: Exception) {
            ticker.cancel()
            PartialTranscripts.delete(applicationContext, id)
            fail(id, ex.message ?: "Couldn't read the audio file")
            return@coroutineScope Outcome.FAILED
        }
        ticker.cancel()
        when {
            deleted(id) -> {
                PartialTranscripts.delete(applicationContext, id)
                Outcome.STOPPED
            }
            aborted || isStopped || preempted -> {
                // A transcript that arrived meanwhile (from the PC, say) is kept; this run resumes later if still needed.
                if (!upgrade && db.transcripts().get(id)?.status != TranscriptStatus.DONE) {
                    db.transcripts().upsert(TranscriptEntity(id, TranscriptStatus.QUEUED, TranscriptSource.ON_DEVICE, model.id, progress = progress))
                }
                if (preempted) Outcome.PREEMPTED else Outcome.STOPPED
            }
            segments.isEmpty() -> {
                PartialTranscripts.delete(applicationContext, id)
                fail(id, "No speech found")
                Outcome.FAILED
            }
            else -> {
                app.repository.transcripts.save(id, Transcripts.merge(Transcripts.normalize(segments, durationMs.takeIf { it > 0 })), TranscriptSource.ON_DEVICE, model.id)
                PartialTranscripts.delete(applicationContext, id)
                Outcome.DONE
            }
        }
    }

    /** True when an episode ahead of [current] in the queue now needs work (e.g. it was just added to Up Next). */
    private suspend fun morePressing(current: Long, usual: Set<Long>?, tried: Set<Long>): Boolean {
        val settings = app.repository.settings.current()
        for (entry in TranscribeQueue.build(applicationContext, settings, usual)) {
            if (entry.episode.id == current) return false
            // Not for one the PC is doing: it would be passed over, and this one stopped for nothing.
            if (entry.workable && entry.episode.id !in tried && !leftToPc(entry)) return true
        }
        return false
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
