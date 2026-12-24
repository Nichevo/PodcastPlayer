package app.podcastplayer.download

import app.podcastplayer.diagnostics.CrashLog
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.download.DownloadRules
import app.podcastplayer.core.download.StoragePlanner
import app.podcastplayer.core.download.StoredEpisode
import app.podcastplayer.data.DownloadState
import app.podcastplayer.transcribe.Transcription
import java.io.File

/**
 * Refreshes every feed (which runs the auto-add rules), removes expired episodes from
 * Up Next and playlists, then applies the keep rule and storage cap:
 * queues downloads for what should be on the phone and deletes what should not.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = CrashLog.during("sync") { work() }

    private suspend fun work(): Result {
        val app = applicationContext as PodcastApp
        val repo = app.repository
        // The app's own refresh button has just refreshed the feeds: don't download them all twice.
        if (!inputData.getBoolean(KEY_SKIP_REFRESH, false)) repo.refreshAll()
        repo.expireOld()
        applyStoragePlan(app)
        runCatching { Transcription.schedule(app) }
        // Also catches episodes that were waiting for Wi-Fi to get the voice model.
        runCatching { SoundWorker.schedule(app) }
        return Result.success()
    }

    companion object {
        /** True when the feeds were refreshed just before this run was asked for. */
        const val KEY_SKIP_REFRESH = "skipRefresh"

        /** Leftover files are only removed once they are this old, so a download finishing right now is safe. */
        private const val ORPHAN_AGE_MS = 6 * 60 * 60 * 1000L

        /** [enforceCap] true for "Clean up now": gets under the storage cap even when nothing new needs the room. */
        suspend fun applyStoragePlan(app: PodcastApp, enforceCap: Boolean = false) {
            val repo = app.repository
            val settings = repo.settings.current()
            val podcasts = repo.db.podcasts().all().associateBy { it.id }
            val queue = repo.db.queue().ids()
            val queueSet = queue.toSet()
            val episodes = repo.db.episodes().storageRows()
            val downloadingPlaylists = repo.db.playlists().all().filter { !it.smart && it.download }.map { it.id }.toSet()
            val inPlaylists = repo.db.playlists().allEntries().filter { it.playlistId in downloadingPlaylists }.map { it.episodeId }.toSet()

            val plan = StoragePlanner.plan(
                episodes = episodes.map {
                    StoredEpisode(
                        id = it.id,
                        podcastId = it.podcastId,
                        publishedAtMillis = it.publishedAt,
                        downloadedBytes = if (it.downloadState == DownloadState.DONE) it.downloadedBytes else 0,
                        played = it.played,
                        inUpNext = it.id in queueSet,
                        favourite = it.favourite,
                        lastPlayedAtMillis = it.lastPlayedAt,
                        inPlaylist = it.id in inPlaylists,
                        removed = it.downloadState == DownloadState.REMOVED,
                    )
                },
                settings = settings.download,
                keepLatestByPodcast = { DownloadRules.keepLatestFor(settings.download, Downloads.overridesOf(podcasts[it])) },
                autoDownloadByPodcast = { podcasts[it]?.autoDownload ?: false },
                upNextOrder = queue,
                enforceCap = enforceCap,
            )

            val byId = episodes.associateBy { it.id }
            // Up Next may have changed while the plan was made: read it again and never delete from it.
            val upNextNow = repo.db.queue().ids().toSet()
            for (id in plan.toDelete) {
                if (id in upNextNow) continue
                val e = byId[id] ?: continue
                e.downloadPath?.let { File(it).delete() }
                repo.db.episodes().setDownload(id, DownloadState.NONE, 0f, null, 0, null)
            }
            for (id in plan.toDownload) {
                val e = byId[id] ?: continue
                if (e.downloadState == DownloadState.DOWNLOADING) continue
                // Nothing is queued while automatic downloads are paused; resuming runs this again.
                if (Downloads.enqueue(app, id, settings, podcasts[e.podcastId], getNow = false)) {
                    repo.db.episodes().markQueued(id)
                }
            }
            runCatching { removeLeftoverFiles(app) }
        }

        /**
         * Deletes audio files nothing points at any more: half-finished downloads left behind when
         * the app was stopped mid-download, and files whose episode is gone.
         */
        private suspend fun removeLeftoverFiles(app: PodcastApp) {
            val repo = app.repository
            val files = repo.episodesDir().listFiles() ?: return
            if (files.isEmpty()) return
            val rows = repo.db.episodes().storageRows()
            val kept = rows.mapNotNull { it.downloadPath }.toSet()
            val busy = rows.filter { it.downloadState == DownloadState.QUEUED || it.downloadState == DownloadState.DOWNLOADING }
                .map { it.id.toString() }.toSet()
            val cutoff = System.currentTimeMillis() - ORPHAN_AGE_MS
            for (f in files) {
                if (!f.isFile || f.path in kept || f.lastModified() > cutoff) continue
                if (f.name.substringBefore('.') in busy) continue
                f.delete()
            }
        }
    }
}
