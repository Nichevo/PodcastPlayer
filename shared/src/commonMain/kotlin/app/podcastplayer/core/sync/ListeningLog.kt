package app.podcastplayer.core.sync

import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.stats.EpisodeInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An episode as the stats need it, in the shared listening log. */
@Serializable
data class LogEpisode(
    val id: Long,
    val podcastId: Long? = null,
    val podcastTitle: String = "",
    val title: String = "",
    val durationMs: Long? = null,
    val publishedAt: Long = 0,
    val played: Boolean = false,
    val favourite: Boolean = false,
    val guid: String = "",
    val feedUrl: String = "",
) {
    fun toInfo() = EpisodeInfo(id, podcastId, podcastTitle, title, durationMs, publishedAt, played, favourite, guid, feedUrl)

    companion object {
        fun of(i: EpisodeInfo) = LogEpisode(i.id, i.podcastId, i.podcastTitle, i.title, i.durationMs, i.publishedAt, i.played, i.favourite, i.guid, i.feedUrl)
    }
}

/**
 * The phone's whole listening history (`sync/listening-log.json.gz`), so the PC can show the same
 * stats pages. The phone is the one place the history lives: PC listening reaches it through
 * `sync/pc.json` first. Gzipped by each platform; this is the JSON inside.
 */
@Serializable
data class ListeningLog(
    val format: String = FORMAT,
    val v: Int = 1,
    val writtenAt: Long,
    val episodes: List<LogEpisode>,
    val events: List<PlaybackEvent>,
) {
    fun infos(): Map<Long, EpisodeInfo> = episodes.associate { it.id to it.toInfo() }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val FORMAT = "podcastplayer-listening-log"
        const val PATH = SyncFiles.FOLDER + "listening-log.json.gz"

        /** The phone writes the log at most this often (it can be a few megabytes before zipping). */
        const val MIN_INTERVAL_MS = 20L * 60 * 1000

        // Defaults left out: most events have no seek target, device or odd speed.
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

        fun parse(text: String?): ListeningLog? =
            text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }?.takeIf { it.format == FORMAT }

        /** A short fingerprint of the history, so an unchanged log isn't uploaded again. */
        fun signature(events: List<PlaybackEvent>, episodes: Int): String =
            "${events.size}:${events.maxOfOrNull { it.atMillis } ?: 0}:$episodes"
    }
}
