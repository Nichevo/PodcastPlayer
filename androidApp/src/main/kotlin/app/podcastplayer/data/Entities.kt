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
    /**
     * When the podcast was subscribed. 0 means not subscribed: the show is only kept because an
     * episode of it was picked from guest search, so it isn't listed, refreshed or exported.
     */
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
    /** Skip detected ads without asking (with an undo). Off: ads are only marked, with a tap to skip. */
    @ColumnInfo(defaultValue = "0") val autoSkipAds: Boolean = false,
    /** Folder on the Podcasts tab; null or blank = not in a folder. */
    val folder: String? = null,
    /** Post a notification for each new episode. */
    @ColumnInfo(defaultValue = "0") val notifyNew: Boolean = false,
)

/** False for a show kept only for episodes picked from guest search. */
val PodcastEntity.isSubscribed: Boolean get() = subscribedAt > 0

object DownloadState {
    const val NONE = 0
    const val QUEUED = 1
    const val DOWNLOADING = 2
    const val DONE = 3
    const val FAILED = 4
    /** Deleted or cancelled by the listener, so it isn't downloaded again until they ask for it. It streams meanwhile. */
    const val REMOVED = 5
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
    /** Has stars, whatever their number. */
    val favourite: Boolean = false,
    /** 0 to 5; [favourite] goes along with it. */
    @ColumnInfo(defaultValue = "0") val stars: Int = 0,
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
    /** The output device's name (e.g. a Bluetooth device), when known. */
    val device: String? = null,
)

/** Episode row joined with its podcast, for lists that mix podcasts. */
data class EpisodeWithPodcast(
    @androidx.room.Embedded val episode: EpisodeEntity,
    @ColumnInfo(name = "podcastTitle") val podcastTitle: String,
    @ColumnInfo(name = "podcastImageUrl") val podcastImageUrl: String?,
) {
    val artworkUrl: String? get() = episode.imageUrl ?: podcastImageUrl
}

data class QueuedFile(val episodeId: Long, val path: String?)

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
    /** Episodes with a finished transcript. */
    @ColumnInfo(name = "transcriptCount") val transcriptCount: Int = 0,
    @ColumnInfo(name = "episodeCount") val episodeCount: Int = 0,
)

/** An episode's transcript state (TranscriptStatus), without the rest of the row. */
data class TranscriptStatusRow(val episodeId: Long, val status: Int)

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

/** When an episode of a show came out. */
data class ReleaseRow(val podcastId: Long, val publishedAt: Long)

/** What the storage rules need to know about an episode. */
data class EpisodeStorageRow(
    val id: Long,
    val podcastId: Long,
    val publishedAt: Long,
    val downloadState: Int,
    val downloadedBytes: Long,
    val downloadPath: String?,
    val played: Boolean,
    val favourite: Boolean,
    val lastPlayedAt: Long?,
)

object TranscriptStatus {
    const val QUEUED = 1
    const val WORKING = 2
    const val DONE = 3
    const val FAILED = 4
    /** Deleted by the listener, so it isn't made again until they ask for it. */
    const val DELETED = 5
}

/** One row per episode that has, or is getting, a transcript. */
@Entity(tableName = "transcripts")
data class TranscriptEntity(
    @PrimaryKey val episodeId: Long,
    val status: Int,
    /** TranscriptSource: "feed" or "on-device". */
    val source: String? = null,
    /** Feed format (vtt, json…) or the Whisper model used. */
    val detail: String? = null,
    /** False for plain-text transcripts: no follow-along or tap to seek. */
    val timed: Boolean = true,
    val progress: Float = 0f,
    val error: String? = null,
    val segmentCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** A line of a transcript. Full-text search lives in the transcript_fts table (docid = id). */
@Entity(tableName = "transcript_segments", indices = [Index("episodeId")])
data class TranscriptSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val position: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
)

/** A detected ad break in one downloaded file (positions differ per download). */
@Entity(tableName = "ad_segments", indices = [Index("episodeId")])
data class AdSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    val source: String,
    val confidence: Float,
)

/**
 * A saved clip. Episode and podcast details are copied in, so clips outlive
 * unsubscribing and deleted episodes.
 */
@Entity(tableName = "clips", indices = [Index("episodeId"), Index("createdAt")])
data class ClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val note: String? = null,
    /** The cut audio, if the episode was downloaded when the clip was saved. */
    val audioPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val podcastTitle: String,
    val episodeTitle: String,
    val episodeGuid: String,
    val feedUrl: String,
    val episodeLink: String? = null,
    val artworkUrl: String? = null,
)

/** A search hit in a transcript line. */
data class TranscriptHit(
    val segmentId: Long,
    val episodeId: Long,
    val startMs: Long,
    val text: String,
    val episodeTitle: String,
    val podcastTitle: String,
    val artworkUrl: String?,
    val publishedAt: Long,
)

data class EpisodeNotesRow(val id: Long, val showNotes: String?)

data class EpisodeAddressRow(val guid: String, val audioUrl: String)

data class PlaylistCount(val playlistId: Long, val n: Int)

/**
 * Details of an episode whose podcast was unsubscribed, kept so listening stats and the
 * export can still name it. Only episodes with listening history are archived.
 */
@Entity(tableName = "episode_archive")
data class EpisodeArchiveEntity(
    @PrimaryKey val episodeId: Long,
    val podcastTitle: String,
    val feedUrl: String,
    val title: String,
    val guid: String,
    val durationSec: Long? = null,
    val publishedAt: Long = 0,
    val played: Boolean = false,
    val favourite: Boolean = false,
)

/** What the stats need about an episode (live or archived). */
data class StatsEpisodeRow(
    val id: Long,
    val podcastId: Long?,
    val podcastTitle: String,
    val title: String,
    val durationSec: Long?,
    val publishedAt: Long,
    val played: Boolean,
    val favourite: Boolean,
    val guid: String,
    val feedUrl: String,
)

/** What [app.podcastplayer.core.insights.EpisodeAbout] works from. */
data class AboutRow(val id: Long, val summary: String?, val notes: String?)

/**
 * Chapters and a summary the phone made from the transcript (on-device Gemini Nano).
 * [chaptersJson] is a list of AutoChapter.
 */
@Entity(tableName = "episode_insights")
data class EpisodeInsightEntity(
    @PrimaryKey val episodeId: Long,
    val summary: String?,
    val chaptersJson: String,
    val createdAt: Long = System.currentTimeMillis(),
)
