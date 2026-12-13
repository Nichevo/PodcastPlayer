package app.podcastplayer.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "podcasts", indices = [Index(value = ["feedUrl"], unique = true)])
data class PodcastEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val link: String? = null,
    val subscribedAt: Long = System.currentTimeMillis(),
    val lastRefreshedAt: Long = 0,
    val lastRefreshError: String? = null,
    /** Per-podcast settings; null means "use the global default". */
    val autoDownload: Boolean = true,
    val networkOverride: String? = null,
    val keepLatest: Int? = null,
    val speed: Float? = null,
    /** New episodes go straight to the end of Up Next. */
    val autoAddToUpNext: Boolean = false,
)

object DownloadState {
    const val NONE = 0
    const val QUEUED = 1
    const val DOWNLOADING = 2
    const val DONE = 3
    const val FAILED = 4
}

@Entity(
    tableName = "episodes",
    indices = [
        Index(value = ["podcastId", "guid"], unique = true),
        Index(value = ["podcastId"]),
        Index(value = ["publishedAt"]),
    ],
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val podcastId: Long,
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val publishedAt: Long = 0,
    val durationSec: Long? = null,
    val showNotes: String? = null,
    val link: String? = null,
    val imageUrl: String? = null,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    val episodeType: String? = null,
    val chaptersUrl: String? = null,
    /** JSON list of chapters (inline from the feed, or fetched from chaptersUrl). */
    val chaptersJson: String? = null,
    val transcriptsJson: String? = null,
    val personsJson: String? = null,
    // Listening state
    val positionMs: Long = 0,
    val played: Boolean = false,
    val playedAt: Long? = null,
    val lastPlayedAt: Long? = null,
    val favourite: Boolean = false,
    // Download state
    val downloadState: Int = DownloadState.NONE,
    val downloadPath: String? = null,
    val downloadedBytes: Long = 0,
    val downloadProgress: Float = 0f,
    val downloadError: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "up_next")
data class QueueEntry(
    @PrimaryKey val episodeId: Long,
    val position: Int,
    /** Why it was added: "user", "auto" (new episode rule). Shown in the Up Next list. */
    val source: String = "user",
)

@Entity(tableName = "playback_events", indices = [Index("episodeId"), Index("atMillis")])
data class PlaybackEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val type: String,
    val atMillis: Long,
    val positionMs: Long,
    val toPositionMs: Long? = null,
    val speed: Float,
    val output: String,
)

/** Episode row joined with its podcast, for lists that mix podcasts. */
data class EpisodeWithPodcast(
    @androidx.room.Embedded val episode: EpisodeEntity,
    @ColumnInfo(name = "podcastTitle") val podcastTitle: String,
    @ColumnInfo(name = "podcastImageUrl") val podcastImageUrl: String?,
) {
    val artworkUrl: String? get() = episode.imageUrl ?: podcastImageUrl
}

data class QueuedEpisode(
    @androidx.room.Embedded val episode: EpisodeEntity,
    @ColumnInfo(name = "podcastTitle") val podcastTitle: String,
    @ColumnInfo(name = "podcastImageUrl") val podcastImageUrl: String?,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "source") val source: String,
) {
    val artworkUrl: String? get() = episode.imageUrl ?: podcastImageUrl
}

data class PodcastWithCounts(
    @androidx.room.Embedded val podcast: PodcastEntity,
    @ColumnInfo(name = "unplayedCount") val unplayedCount: Int,
    @ColumnInfo(name = "latestAt") val latestAt: Long?,
    @ColumnInfo(name = "downloadedBytes") val downloadedBytes: Long,
)
