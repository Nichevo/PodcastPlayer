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
    /** Seconds skipped at the start of every episode. */
    val trimIntroSec: Int? = null,
    /** Seconds skipped at the end of every episode. */
    val trimOutroSec: Int? = null,
    /** Auto-added episodes leave Up Next, if unstarted, this many days after release. */
    val expireAfterDays: Int? = null,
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
    /** Why it was added: "user", "auto" (podcast setting) or "rule:<name>". Shown in the Up Next list. */
    val source: String = "user",
    /** Removed automatically after this time if still unstarted. */
    val expiresAt: Long? = null,
)

/** A manual playlist (episodes added by hand or by rules) or a smart one (a saved filter). */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val smart: Boolean,
    /** JSON SmartPlaylistQuery for smart playlists. */
    val queryJson: String? = null,
    /** Manual playlists: download their episodes like Up Next (within the storage cap). */
    val download: Boolean = true,
    val position: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "playlist_entries",
    primaryKeys = ["playlistId", "episodeId"],
    indices = [Index("episodeId")],
)
data class PlaylistEntry(
    val playlistId: Long,
    val episodeId: Long,
    val position: Int,
    val source: String = "user",
    val expiresAt: Long? = null,
)

/** An auto-add rule. Conditions and action are JSON of the shared rule model. */
@Entity(tableName = "rules")
data class RuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val enabled: Boolean = true,
    val position: Int = 0,
    val conditionsJson: String,
    val actionJson: String,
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
    @ColumnInfo(name = "expiresAt") val expiresAt: Long?,
) {
    val artworkUrl: String? get() = episode.imageUrl ?: podcastImageUrl
}

data class PodcastWithCounts(
    @androidx.room.Embedded val podcast: PodcastEntity,
    @ColumnInfo(name = "unplayedCount") val unplayedCount: Int,
    @ColumnInfo(name = "latestAt") val latestAt: Long?,
    @ColumnInfo(name = "downloadedBytes") val downloadedBytes: Long,
)

/** The few columns rules and smart playlists look at, so all episodes can be scanned cheaply. */
data class EpisodeFactsRow(
    val id: Long,
    val podcastId: Long,
    val title: String,
    val publishedAt: Long,
    val durationSec: Long?,
    val played: Boolean,
    val positionMs: Long,
    val favourite: Boolean,
    val downloadState: Int,
    val episodeType: String?,
)

data class EpisodeNotesRow(val id: Long, val showNotes: String?)

data class PlaylistCount(val playlistId: Long, val n: Int)
