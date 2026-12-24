package app.podcastplayer.core.download

/** What the storage planner needs to know about one episode. */
data class StoredEpisode(
    val id: Long,
    val podcastId: Long,
    val publishedAtMillis: Long,
    /** Bytes on disk, 0 when not downloaded. */
    val downloadedBytes: Long,
    val played: Boolean,
    val inUpNext: Boolean,
    val favourite: Boolean,
    val lastPlayedAtMillis: Long? = null,
    /** In a manual playlist that downloads its episodes. */
    val inPlaylist: Boolean = false,
    /** The listener deleted its download, so it isn't fetched again by itself. */
    val removed: Boolean = false,
)

data class StoragePlan(
    /** Episodes that should be downloaded, most wanted first. */
    val toDownload: List<Long>,
    /** Downloaded episodes to delete, in deletion order. */
    val toDelete: List<Long>,
)

/**
 * Applies the keep rule: keep the latest N unplayed episodes of every podcast,
 * plus everything in Up Next, then unplayed episodes in playlists (and favourites, if enabled). New
 * downloads get their room under the storage cap from files outside the rules, the oldest played first.
 *
 * A download the listener deleted is not planned again, wherever the episode is.
 *
 * Up Next is never touched: an episode that is in Up Next (by [upNextOrder] or its
 * [StoredEpisode.inUpNext] flag) is never in [StoragePlan.toDelete], whether it is
 * played, old, outside the keep-latest rule, from a podcast without auto-download,
 * or the storage cap is full.
 */
object StoragePlanner {

    fun plan(
        episodes: List<StoredEpisode>,
        settings: DownloadSettings,
        keepLatestByPodcast: (podcastId: Long) -> Int,
        autoDownloadByPodcast: (podcastId: Long) -> Boolean,
        upNextOrder: List<Long>,
        averageEpisodeBytes: Long = 50L * 1024 * 1024,
        /**
         * Get under the cap even when nothing new needs the room: for "Clean up now". Otherwise
         * files outside the rules stay until their space is wanted, so an old episode someone
         * downloaded by hand isn't gone an hour later.
         */
        enforceCap: Boolean = false,
    ): StoragePlan {
        val byId = episodes.associateBy { it.id }

        val latest = episodes.groupBy { it.podcastId }.flatMap { (podcastId, list) ->
            if (!autoDownloadByPodcast(podcastId)) emptyList()
            else list.sortedByDescending { it.publishedAtMillis }.take(keepLatestByPodcast(podcastId))
                .filterNot { it.played }
        }
        val queued = upNextOrder.mapNotNull { byId[it] }
        val favourites = if (settings.keepFavourites) episodes.filter { it.favourite } else emptyList()

        // Order matters: queued first (in queue order), then newest releases.
        val wanted = LinkedHashSet<Long>()
        queued.forEach { wanted += it.id }
        latest.sortedByDescending { it.publishedAtMillis }.forEach { wanted += it.id }
        episodes.filter { it.inPlaylist && !it.played }.sortedByDescending { it.publishedAtMillis }.forEach { wanted += it.id }
        val upNext = upNextOrder.toSet() + episodes.filter { it.inUpNext }.map { it.id }
        val protected = wanted + upNext + favourites.filter { it.downloadedBytes > 0 }.map { it.id }

        val downloaded = episodes.filter { it.downloadedBytes > 0 }
        // A set that keeps its order: "is it already going?" is asked for every file, every time room is made.
        val toDelete = LinkedHashSet<Long>()

        // 1) Played and not wanted: delete if the setting says so.
        if (settings.deleteAfterPlayed) {
            downloaded.filter { it.played && it.id !in protected }
                .sortedBy { it.lastPlayedAtMillis ?: it.publishedAtMillis }
                .forEach { toDelete += it.id }
        }

        // 2) Fit under the cap, counting planned downloads at an estimated size.
        val queuedSet = queued.map { it.id }.toSet()
        var used = downloaded.filter { it.id !in toDelete }.sumOf { it.downloadedBytes }
        /** Deletes unwanted files until [bytes] more fit, oldest played first, then oldest unplayed. */
        fun makeRoom(bytes: Long) {
            if (used + bytes <= settings.storageCapBytes) return
            val victims = downloaded.filter { it.id !in toDelete && it.id !in protected }
                .sortedWith(compareBy<StoredEpisode>({ !it.played }, { it.lastPlayedAtMillis ?: it.publishedAtMillis }))
            for (v in victims) {
                if (used + bytes <= settings.storageCapBytes) break
                toDelete += v.id
                used -= v.downloadedBytes
            }
        }
        if (enforceCap) makeRoom(0)
        val toDownload = mutableListOf<Long>()
        for (id in wanted) {
            val e = byId[id] ?: continue
            if (e.downloadedBytes > 0 || e.removed) continue
            makeRoom(averageEpisodeBytes)
            if (used + averageEpisodeBytes <= settings.storageCapBytes || id in queuedSet) {
                toDownload += id
                used += averageEpisodeBytes
            }
        }
        // Belt and braces: whatever the rules above decide, Up Next files stay.
        toDelete.removeAll(upNext)
        return StoragePlan(toDownload, toDelete.toList())
    }
}
