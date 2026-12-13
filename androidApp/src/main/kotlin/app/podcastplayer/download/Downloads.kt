package app.podcastplayer.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.download.PodcastDownloadOverrides
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.PodcastEntity
import java.util.concurrent.TimeUnit

/** Schedules feed refresh and episode downloads with WorkManager, which enforces the network rules. */
object Downloads {
    private const val SYNC_PERIODIC = "sync-periodic"
    private const val SYNC_NOW = "sync-now"

    fun downloadName(episodeId: Long) = "download-$episodeId"

    fun overridesOf(p: PodcastEntity?) = p?.let {
        PodcastDownloadOverrides(
            autoDownload = it.autoDownload,
            network = it.networkOverride?.let { n -> runCatching { NetworkPolicy.valueOf(n) }.getOrNull() },
            keepLatest = it.keepLatest,
        )
    }

    fun schedulePeriodicSync(context: Context) {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(3, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(SYNC_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun syncNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /**
     * Queues a download. Automatic downloads wait for the network the rules allow;
     * [getNow] is the per-episode override that downloads once on any network.
     */
    fun enqueue(
        context: Context,
        episodeId: Long,
        settings: AppSettings,
        podcast: PodcastEntity?,
        getNow: Boolean,
    ) {
        val policy = overridesOf(podcast)?.network ?: settings.download.network
        val constraints = Constraints.Builder().apply {
            when {
                getNow -> setRequiredNetworkType(NetworkType.CONNECTED)
                policy == NetworkPolicy.WIFI_AND_CELLULAR -> setRequiredNetworkType(NetworkType.CONNECTED)
                else -> setRequiredNetworkType(NetworkType.UNMETERED)
            }
            if (!getNow && settings.download.requireCharging) setRequiresCharging(true)
            setRequiresStorageNotLow(true)
        }.build()
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(DownloadWorker.KEY_EPISODE to episodeId))
            .addTag("download")
            .apply { if (getNow) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(downloadName(episodeId), if (getNow) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(context: Context, episodeId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(downloadName(episodeId))
    }
}
