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
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.download.PodcastDownloadOverrides
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.PodcastEntity
import kotlinx.coroutines.guava.await
import java.util.concurrent.TimeUnit

/** Schedules feed refresh and episode downloads with WorkManager, which enforces the network rules. */
object Downloads {
    private const val SYNC_PERIODIC = "sync-periodic"
    private const val SYNC_NOW = "sync-now"

    /** Tag on automatic (not "Get now") downloads, so pausing can cancel them. */
    const val TAG_AUTO = "auto-download"
    private const val EPISODE_TAG_PREFIX = "episode:"

    fun downloadName(episodeId: Long) = "download-$episodeId"

    fun episodeIdOf(tags: Set<String>): Long? =
        tags.firstOrNull { it.startsWith(EPISODE_TAG_PREFIX) }?.removePrefix(EPISODE_TAG_PREFIX)?.toLongOrNull()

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

    /** [refreshFeeds] false when the feeds were refreshed a moment ago and only downloads need planning. */
    fun syncNow(context: Context, refreshFeeds: Boolean = true) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf(SyncWorker.KEY_SKIP_REFRESH to !refreshFeeds))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /**
     * Queues a download. Automatic downloads wait for the network the rules allow;
     * [getNow] is the per-episode override that downloads once on any network.
     * Returns false (and queues nothing) for an automatic download while automatic downloads are paused
     * or set to "Never". [replace] an automatic one that's already waiting, for when the rules have changed.
     */
    fun enqueue(
        context: Context,
        episodeId: Long,
        settings: AppSettings,
        podcast: PodcastEntity?,
        getNow: Boolean,
        replace: Boolean = false,
    ): Boolean {
        if (!getNow && settings.download.autoPaused(System.currentTimeMillis())) return false
        val policy = overridesOf(podcast)?.network ?: settings.download.network
        if (!getNow && policy == NetworkPolicy.NEVER) return false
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
            .setInputData(workDataOf(DownloadWorker.KEY_EPISODE to episodeId, DownloadWorker.KEY_GET_NOW to getNow))
            .addTag("download")
            .addTag("$EPISODE_TAG_PREFIX$episodeId")
            .apply { if (!getNow) addTag(TAG_AUTO) }
            .apply { if (getNow) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(downloadName(episodeId), if (getNow || replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        return true
    }

    /**
     * The rules for automatic downloads changed, for every show or just one. Downloads that are already
     * waiting still wait for what the old rules asked for (Wi-Fi, the charger), so they're queued again
     * under the new ones.
     */
    suspend fun rulesChanged(app: PodcastApp) {
        val db = app.repository.db
        val settings = app.repository.settings.current()
        val waiting = WorkManager.getInstance(app).getWorkInfosByTag(TAG_AUTO).await()
            .filter { !it.state.isFinished }
            .mapNotNull { episodeIdOf(it.tags) }
        for (e in db.episodes().getAll(waiting)) {
            if (e.downloadState == DownloadState.DONE) continue
            if (enqueue(app, e.id, settings, db.podcasts().get(e.podcastId), getNow = false, replace = true)) {
                // Also one that was running: it starts again when the new rules allow it.
                db.episodes().setDownload(e.id, DownloadState.QUEUED, 0f, null, 0, null)
            } else {
                cancel(app, e.id)
                db.episodes().setDownload(e.id, DownloadState.NONE, 0f, null, 0, null)
            }
        }
        SyncWorker.applyStoragePlan(app)
    }

    fun cancel(context: Context, episodeId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(downloadName(episodeId))
    }
}
