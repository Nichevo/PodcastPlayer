package app.podcastplayer.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.MainActivity
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.core.download.DownloadSettings
import app.podcastplayer.data.DownloadState
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * "Pause auto-downloads": for plane Wi-Fi, hotel Wi-Fi, a phone hotspot and so on.
 * While paused, nothing downloads automatically on any network, but "Get now" on an episode still works.
 * Reachable from Settings, a Quick Settings tile, the download notification, and the "paused" notification.
 */
object DownloadPause {
    const val ACTION_PAUSE = "app.podcastplayer.action.PAUSE_AUTO_DOWNLOADS"
    const val ACTION_RESUME = "app.podcastplayer.action.RESUME_AUTO_DOWNLOADS"

    private const val RESUME_WORK = "resume-auto-downloads"
    private const val CHANNEL = "download_pause"
    private const val NOTIFICATION_ID = 4201

    /** Pause choices offered in the app. */
    val durationsHours = listOf(1, 3, 8, 24)

    suspend fun pause(app: PodcastApp, untilMillis: Long = DownloadSettings.PAUSED_UNTIL_TURNED_ON) {
        val repo = app.repository
        repo.settings.update { it.copy(download = it.download.copy(autoPausedUntil = untilMillis)) }

        // Stop automatic downloads that are waiting or running; "Get now" downloads are left alone.
        val wm = WorkManager.getInstance(app)
        val pending = runCatching { wm.getWorkInfosByTag(Downloads.TAG_AUTO).await() }.getOrDefault(emptyList())
            .filter { !it.state.isFinished }
        wm.cancelAllWorkByTag(Downloads.TAG_AUTO)
        for (info in pending) {
            val id = Downloads.episodeIdOf(info.tags) ?: continue
            val e = repo.db.episodes().get(id) ?: continue
            if (e.downloadState == DownloadState.QUEUED || e.downloadState == DownloadState.DOWNLOADING) {
                repo.db.episodes().setDownload(id, DownloadState.NONE, 0f, null, 0, null)
            }
        }

        wm.cancelUniqueWork(RESUME_WORK)
        if (untilMillis != DownloadSettings.PAUSED_UNTIL_TURNED_ON) {
            val delay = (untilMillis - System.currentTimeMillis()).coerceAtLeast(0)
            wm.enqueueUniqueWork(
                RESUME_WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ResumeWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
            )
        }
        showPausedNotification(app, untilMillis)
        refreshTile(app)
    }

    suspend fun resume(app: PodcastApp) {
        app.repository.settings.update { it.copy(download = it.download.copy(autoPausedUntil = 0)) }
        WorkManager.getInstance(app).cancelUniqueWork(RESUME_WORK)
        app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        refreshTile(app)
        // Queue whatever the keep rules and Up Next want on the phone (no feed refresh needed).
        runCatching { SyncWorker.applyStoragePlan(app) }
    }

    suspend fun toggle(app: PodcastApp) {
        if (isPaused(app)) resume(app) else pause(app)
    }

    suspend fun isPaused(app: PodcastApp): Boolean =
        app.repository.settings.current().download.autoPaused(System.currentTimeMillis())

    /** "until 6:30 PM", "until Tue 9:00 AM", or "until you turn them back on". */
    fun untilLabel(context: Context, untilMillis: Long): String {
        if (untilMillis == DownloadSettings.PAUSED_UNTIL_TURNED_ON) return "until you turn them back on"
        val now = System.currentTimeMillis()
        val time = DateFormat.getTimeFormat(context).format(Date(untilMillis))
        return if (untilMillis - now < TimeUnit.HOURS.toMillis(20)) "until $time"
        else "until ${DateFormat.format("EEE", untilMillis)} $time"
    }

    fun actionIntent(context: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            Intent(context, DownloadPauseReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun showPausedNotification(context: Context, untilMillis: Long) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Auto-downloads paused", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_download_pause)
            .setContentTitle("Auto-downloads paused")
            .setContentText("${untilLabel(context, untilMillis).replaceFirstChar { it.uppercase() }}. Get now still works.")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, "Resume", actionIntent(context, ACTION_RESUME))
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    private fun refreshTile(context: Context) {
        runCatching { TileService.requestListeningState(context, ComponentName(context, DownloadPauseTileService::class.java)) }
    }
}

/** Handles the "Pause auto-downloads" and "Resume" notification actions. */
class DownloadPauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PodcastApp
        val result = goAsync()
        app.appScope.launch {
            try {
                when (intent.action) {
                    DownloadPause.ACTION_PAUSE -> DownloadPause.pause(app)
                    DownloadPause.ACTION_RESUME -> DownloadPause.resume(app)
                }
            } finally {
                result.finish()
            }
        }
    }
}

/** Ends a timed pause. */
class ResumeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PodcastApp
        val until = app.repository.settings.current().download.autoPausedUntil
        if (until != 0L && until != DownloadSettings.PAUSED_UNTIL_TURNED_ON && until <= System.currentTimeMillis()) {
            DownloadPause.resume(app)
        }
        return Result.success()
    }
}
