package app.podcastplayer.download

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
    override suspend fun doWork(): Result {
        val app = applicationContext as PodcastApp
        val repo = app.repository
        repo.refreshAll()
        repo.expireOld()
        applyStoragePlan(app)
        runCatching { Transcription.schedule(app) }
        return Result.success()
    }

    companion object {
        suspend fun applyStoragePlan(app: PodcastApp) {
            val repo = app.repository
            val settings = repo.settings.current()
            val podcasts = repo.db.podcasts().all().associateBy { it.id }
            val queue = repo.db.queue().ids()
            val queueSet = queue.toSet()
            val episodes = repo.db.episodes().everything()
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
                    )
                },
                settings = settings.download,
                keepLatestByPodcast = { DownloadRules.keepLatestFor(settings.download, Downloads.overridesOf(podcasts[it])) },
                autoDownloadByPodcast = { podcasts[it]?.autoDownload ?: false },
                upNextOrder = queue,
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
                    repo.db.episodes().setDownload(id, DownloadState.QUEUED, 0f, null, 0, null)
                }
            }
        }
    }
}
