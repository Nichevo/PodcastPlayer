package app.podcastplayer.export

import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.core.export.AudioBackup
import app.podcastplayer.core.export.AudioBackupMode
import app.podcastplayer.core.export.AudioCandidate
import app.podcastplayer.core.export.AudioManifest
import app.podcastplayer.core.export.AudioReason
import app.podcastplayer.core.export.AudioRecord
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.data.Http
import app.podcastplayer.data.Repository
import app.podcastplayer.transcribe.Transcription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Copies episode audio to the export target: starred and clipped episodes (kept), and
 * optionally Up Next (removed a week after it leaves Up Next). Uses the downloaded file when
 * there is one, so clip and transcript times match; otherwise streams it from the feed.
 * Runs only on unmetered networks.
 */
class AudioBackupRunner(private val context: Context, private val repo: Repository) {

    data class Outcome(val uploaded: Int, val removed: Int, val failed: Int, val totalFiles: Int, val totalBytes: Long, val lastError: String?)

    internal fun manifestFile(target: ExportTarget): File {
        val name = MessageDigest.getInstance("SHA-256").digest(target.id.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "export").apply { mkdirs() }, "audio-$name.json")
    }

    /** Episodes whose audio is already in the backup, with the file's path there and what was sent. */
    fun backedUp(target: ExportTarget): Map<Long, Pair<String, AudioRecord>> =
        AudioManifest.parse(manifestFile(target).takeIf { it.exists() }?.readText()).files
            .filterValues { it.unwantedSince == null }
            .entries.associate { (path, r) -> r.episodeId to (path to r) }

    suspend fun candidates(mode: AudioBackupMode): List<AudioCandidate> = withContext(Dispatchers.IO) {
        if (mode == AudioBackupMode.OFF) return@withContext emptyList()
        val db = repo.db
        val reasons = linkedMapOf<Long, MutableSet<AudioReason>>()
        if (mode == AudioBackupMode.KEPT_AND_UP_NEXT) db.queue().ids().forEach { reasons.getOrPut(it) { mutableSetOf() } += AudioReason.UP_NEXT }
        db.episodes().favouriteIds().forEach { reasons.getOrPut(it) { mutableSetOf() } += AudioReason.STARRED }
        db.clips().episodeIds().forEach { reasons.getOrPut(it) { mutableSetOf() } += AudioReason.CLIPPED }
        val podcasts = db.podcasts().all().associateBy { it.id }
        val episodes = reasons.keys.toList().chunked(500).flatMap { db.episodes().getAll(it) }.associateBy { it.id }
        reasons.mapNotNull { (id, why) ->
            val e = episodes[id] ?: return@mapNotNull null
            val p = podcasts[e.podcastId]
            AudioCandidate(
                info = EpisodeInfo(
                    id = e.id, podcastId = e.podcastId, podcastTitle = p?.title.orEmpty(), title = e.title,
                    durationMs = e.durationSec?.let { it * 1000 }, publishedAt = e.publishedAt,
                    favourite = e.favourite, guid = e.guid, feedUrl = p?.feedUrl.orEmpty(),
                ),
                reasons = why,
                extension = AudioBackup.extension(e.downloadPath, e.audioUrl, e.mimeType),
                fileBytes = e.downloadPath?.takeIf { e.downloadState == DownloadState.DONE }?.let(::File)?.takeIf { it.isFile }?.length(),
            )
        }
    }

    suspend fun run(settings: ExportSettings, onProgress: suspend (String) -> Unit = {}): Outcome = lock.withLock {
        val mode = AudioBackupMode.parse(settings.audio)
        val target = Exporter(context, repo).target(settings) ?: throw IOException("Choose where to export first")
        val mf = manifestFile(target)
        val before = AudioManifest.parse(mf.takeIf { it.exists() }?.readText())
        val plan = AudioBackup.plan(candidates(mode), before, repo.stats.zone, System.currentTimeMillis())
        // A file stays listed until it's really deleted, so one that couldn't be is tried again next time.
        val files = (plan.manifest.files + before.files.filterKeys { it in plan.delete }).toMutableMap()
        fun save() = mf.writeText(AudioManifest(files).toJson())
        var removed = 0
        for (path in plan.delete) {
            try {
                target.delete(path)
                files.remove(path)
                removed++
            } catch (e: IOException) {
                Log.w("AudioBackup", "Couldn't delete a file from the export", e)
            }
        }
        save()
        var uploaded = 0
        var failed = 0
        var lastError: String? = null
        plan.upload.forEachIndexed { i, (path, c) ->
            onProgress("Copying audio ${i + 1} of ${plan.upload.size}: ${c.info.title}")
            try {
                val bytes = open(c.info.id).use { input -> target.upload(path, input) }
                files[path] = AudioRecord(c.info.id, bytes, System.currentTimeMillis(), keep = c.keep)
                save()
                uploaded++
            } catch (e: IOException) {
                failed++
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        Outcome(uploaded, removed, failed, files.size, files.values.sumOf { it.bytes }, lastError)
    }

    /** The downloaded file, or the episode streamed from its feed URL. */
    private suspend fun open(episodeId: Long): InputStream = withContext(Dispatchers.IO) {
        val e = repo.db.episodes().get(episodeId) ?: throw IOException("Episode is gone")
        val file = e.downloadPath?.takeIf { e.downloadState == DownloadState.DONE }?.let(::File)?.takeIf { it.isFile }
        if (file != null) return@withContext file.inputStream().buffered(256 * 1024)
        val resp = Http.downloadClient.newCall(Request.Builder().url(e.audioUrl).build()).execute()
        if (!resp.isSuccessful) {
            resp.close()
            throw IOException("HTTP ${resp.code} fetching the audio")
        }
        resp.body.byteStream()
    }

    companion object {
        private val lock = Mutex()
    }
}

class AudioBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as PodcastApp).repository
        val s = repo.settings.current().export
        if (!s.ready || AudioBackupMode.parse(s.audio) == AudioBackupMode.OFF) return Result.success()
        runCatching { setForeground(info("Copying audio to your export")) }
        return try {
            val o = AudioBackupRunner(applicationContext, repo).run(s) { text -> runCatching { setForeground(info(text)) } }
            val parts = buildList {
                add("Audio: ${o.totalFiles} files, ${AudioBackup.size(o.totalBytes)}")
                if (o.uploaded > 0) add("${o.uploaded} new")
                if (o.removed > 0) add("${o.removed} removed")
                if (o.failed > 0) add("${o.failed} failed (${o.lastError})")
            }
            record(repo, parts.joinToString(", "))
            if (o.failed > 0 && runAttemptCount < 2) Result.retry() else Result.success()
        } catch (e: Exception) {
            record(repo, "Audio copy failed: ${e.message ?: e.javaClass.simpleName}")
            if (e is IOException && runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private suspend fun record(repo: Repository, message: String) {
        repo.settings.update { it.copy(export = it.export.copy(lastAudioAt = System.currentTimeMillis(), lastAudioMessage = message)) }
    }

    private fun info(text: String): ForegroundInfo {
        Transcription.ensureChannel(applicationContext)
        val n = NotificationCompat.Builder(applicationContext, Transcription.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Backing up audio")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info("Copying audio to your export")

    companion object {
        private const val NOTIFICATION_ID = 0x4175
    }
}

object AudioBackups {
    private const val PERIODIC = "audio-backup"
    private const val NOW = "audio-backup-now"

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .build()

    /** Every few hours on Wi-Fi, so Up Next audio is there before you need it. */
    fun schedule(context: Context, s: ExportSettings) {
        val wm = WorkManager.getInstance(context)
        if (!s.ready || AudioBackupMode.parse(s.audio) == AudioBackupMode.OFF) {
            wm.cancelUniqueWork(PERIODIC)
            return
        }
        val req = PeriodicWorkRequestBuilder<AudioBackupWorker>(4, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun runNow(context: Context, s: ExportSettings) {
        if (!s.ready || AudioBackupMode.parse(s.audio) == AudioBackupMode.OFF) return
        val req = OneTimeWorkRequestBuilder<AudioBackupWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, req)
    }
}
