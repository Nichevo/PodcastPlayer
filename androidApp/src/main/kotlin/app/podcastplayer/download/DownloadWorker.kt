package app.podcastplayer.download

import app.podcastplayer.diagnostics.CrashLog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.Http
import app.podcastplayer.transcribe.Transcription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.UUID

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_EPISODE = "episodeId"
        /** True for "Get now", which still runs while automatic downloads are paused. */
        const val KEY_GET_NOW = "getNow"
        private const val CHANNEL = "downloads"

        /**
         * Episodes downloaded at the same time. WorkManager would otherwise run up to 20 at once,
         * which is no faster on one connection and holds far more in memory.
         */
        const val PARALLEL = 3
        private val slots = Semaphore(PARALLEL)
        /** Up Next episodes (from the top) whose sound is measured as soon as they're downloaded. */
        private const val SOUND_AHEAD = 5
    }

    private val repo get() = (applicationContext as PodcastApp).repository

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getLong(KEY_EPISODE, -1)
        val dao = repo.db.episodes()
        val episode = dao.get(id) ?: return@withContext Result.success()
        if (episode.downloadState == DownloadState.DONE && episode.downloadPath?.let { File(it).exists() } == true) {
            return@withContext Result.success()
        }
        val settings = repo.settings.current()
        val getNow = inputData.getBoolean(KEY_GET_NOW, false)
        if (!getNow && settings.download.autoPaused(System.currentTimeMillis())) {
            // Paused (e.g. plane Wi-Fi): drop it; resuming re-plans what should be downloaded.
            dao.setDownload(id, DownloadState.NONE, 0f, null, 0, null)
            return@withContext Result.success()
        }
        val dir = repo.episodesDir()

        // Wait for a free slot; the notification appears once this download really starts.
        slots.withPermit {
            CrashLog.during("download") {
                // Never eat into the minimum free space.
                val free = StatFs(dir.path).availableBytes
                val needed = episode.sizeBytes ?: (60L * 1024 * 1024)
                if (free - needed < settings.download.minFreeBytes) {
                    dao.setDownload(id, DownloadState.FAILED, 0f, null, 0, "Not enough free space")
                    return@withContext Result.failure()
                }

                runCatching { setForeground(foregroundInfo(episode.title, 0, getNow)) }

                val ext = when {
                    episode.mimeType?.contains("mp4") == true || episode.mimeType?.contains("m4a") == true -> "m4a"
                    episode.mimeType?.contains("ogg") == true -> "ogg"
                    episode.mimeType?.contains("opus") == true -> "opus"
                    else -> "mp3"
                }
                val target = File(dir, "$id.$ext")
                // Its own name: "Get now" can start a second run while this one is still stopping, and
                // this one's clean-up mustn't delete the new run's file. (Leftovers are found by "$id.".)
                val part = File(dir, "$id.$ext.${UUID.randomUUID()}.part")
                dao.setDownload(id, DownloadState.DOWNLOADING, 0f, null, 0, null)

                try {
                    val req = Request.Builder().url(episode.audioUrl).build()
                    Http.downloadClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        val body = resp.body
                        // A Wi-Fi sign-in page answers in place of the publisher.
                        if (body.contentType()?.subtype == "html") throw IOException("Got a web page instead of audio (does this Wi-Fi need a sign-in?)")
                        val total = body.contentLength().takeIf { it > 0 } ?: episode.sizeBytes ?: -1
                        var read = 0L
                        var lastPct = 0
                        var lastReportAt = 0L
                        body.byteStream().use { input ->
                            part.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    read += n
                                    // Each report rewrites the episode's row, which makes every open list reload:
                                    // report whole steps of 5%, and at most once a second.
                                    if (total > 0) {
                                        val pct = (read * 100 / total).toInt().coerceIn(0, 100)
                                        val now = System.currentTimeMillis()
                                        if (pct >= lastPct + 5 && now - lastReportAt >= 1000) {
                                            lastPct = pct
                                            lastReportAt = now
                                            dao.setProgress(id, pct / 100f)
                                            runCatching { setForeground(foregroundInfo(episode.title, pct, getNow)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    coroutineContext.ensureActive()
                    if (!part.renameTo(target)) throw IOException("Could not save file")
                    // Before it's marked downloaded, so a player that switches to the file never sees the old file's ads.
                    repo.downloaded(id, target.length())
                    dao.setDownload(id, DownloadState.DONE, 1f, target.path, target.length(), null)
                    afterDownload(id)
                    Result.success()
                } catch (e: Exception) {
                    part.delete()
                    if (isStopped || e is CancellationException) {
                        // Cancelled by the app (deleted, paused, or replaced by "Get now"): whoever did that has
                        // set the state. Stopped by the system: it runs again later. This coroutine is already
                        // cancelled, so the write needs NonCancellable to happen at all.
                        if (stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP) withContext(NonCancellable) {
                            val pausedNow = !getNow && repo.settings.current().download.autoPaused(System.currentTimeMillis())
                            dao.downloadStopped(id, if (pausedNow) DownloadState.NONE else DownloadState.QUEUED)
                        }
                        Result.retry()
                    } else if (runAttemptCount < 3) {
                        dao.setDownload(id, DownloadState.QUEUED, 0f, null, 0, e.message)
                        Result.retry()
                    } else {
                        dao.setDownload(id, DownloadState.FAILED, 0f, null, 0, e.message ?: e.toString())
                        Result.failure()
                    }
                }
            }
        }
    }

    /**
     * Publisher transcript and chapter ads now; on-device transcription later, when the phone allows.
     * Measures the sound of what's playing or near the top of Up Next.
     */
    private suspend fun afterDownload(id: Long) {
        runCatching {
            val settings = repo.settings.current()
            // The publisher's transcript is readable straight away. If ads need exact times for this
            // file, the phone redoes it later (see TranscribePlan).
            if (settings.fetchFeedTranscripts && repo.db.transcripts().get(id) == null) {
                repo.transcripts.fetchFromFeed(id)
            }
            repo.transcripts.detectAds(id)
            Transcription.schedule(applicationContext)
        }
        // The sound graph for what's playing or coming up soon, so it's there before you open it.
        runCatching {
            if (id == repo.nowPlayingId || id in repo.db.queue().ids().take(SOUND_AHEAD)) repo.sound.measureLater(id)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo("Downloading", 0, inputData.getBoolean(KEY_GET_NOW, false))

    private fun foregroundInfo(title: String, percent: Int, getNow: Boolean): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    applicationContext.getString(R.string.notification_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, percent == 0)
            .apply {
                // One tap to stop automatic downloads (e.g. on plane Wi-Fi); "Get now" downloads keep going.
                if (!getNow) addAction(0, "Pause auto-downloads", DownloadPause.actionIntent(applicationContext, DownloadPause.ACTION_PAUSE))
            }
            .build()
        return ForegroundInfo(id.hashCode(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}
