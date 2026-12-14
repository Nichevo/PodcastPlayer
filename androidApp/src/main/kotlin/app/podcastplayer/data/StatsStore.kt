package app.podcastplayer.data

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.util.ZoneOffsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone

/** Loads the listening log and turns it into statistics, off the main thread. */
class StatsStore(private val db: AppDatabase) {

    /** The phone's current time zone, daylight saving included. */
    val zone: ZoneOffsets = ZoneOffsets { TimeZone.getDefault().getOffset(it).toLong() }

    data class Loaded(val stats: ListeningStats, val events: List<PlaybackEvent>, val infos: Map<Long, EpisodeInfo>)

    suspend fun load(now: Long = System.currentTimeMillis()): Loaded = withContext(Dispatchers.IO) {
        val events = db.events().all().mapNotNull { it.toModel() }
        val infos = db.stats().episodes().associate { r ->
            r.id to EpisodeInfo(
                id = r.id,
                podcastId = r.podcastId,
                podcastTitle = r.podcastTitle,
                title = r.title,
                durationMs = r.durationSec?.let { it * 1000 },
                publishedAt = r.publishedAt,
                played = r.played,
                favourite = r.favourite,
                guid = r.guid,
                feedUrl = r.feedUrl,
            )
        }
        val stats = withContext(Dispatchers.Default) { ListeningStats(events, infos, zone, now) }
        Loaded(stats, events, infos)
    }

    suspend fun stats(): ListeningStats = load().stats
}

fun PlaybackEventEntity.toModel(): PlaybackEvent? {
    val t = runCatching { PlaybackEventType.valueOf(type) }.getOrNull() ?: return null
    return PlaybackEvent(
        episodeId = episodeId,
        type = t,
        atMillis = atMillis,
        positionMs = positionMs,
        toPositionMs = toPositionMs,
        speed = speed,
        output = runCatching { AudioOutput.valueOf(output) }.getOrDefault(AudioOutput.UNKNOWN),
        device = device,
    )
}
