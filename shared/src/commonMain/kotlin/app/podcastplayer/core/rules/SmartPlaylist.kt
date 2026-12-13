package app.podcastplayer.core.rules

import kotlinx.serialization.Serializable

@Serializable
enum class PlaylistSort { NEWEST_FIRST, OLDEST_FIRST, SHORTEST_FIRST, LONGEST_FIRST }

/** A saved filter: whatever matches right now, in the chosen order. */
@Serializable
data class SmartPlaylistQuery(
    val conditions: EpisodeConditions = EpisodeConditions(),
    val sort: PlaylistSort = PlaylistSort.NEWEST_FIRST,
    /** At most this many episodes; null for all. */
    val limit: Int? = 100,
)

object SmartPlaylists {
    fun evaluate(query: SmartPlaylistQuery, episodes: List<EpisodeFacts>, nowMillis: Long): List<Long> =
        sort(episodes.filter { Conditions.matches(query.conditions, it, nowMillis) }, query.sort)
            .let { list -> query.limit?.let { list.take(it.coerceAtLeast(0)) } ?: list }
            .map { it.id }

    fun sort(episodes: List<EpisodeFacts>, sort: PlaylistSort): List<EpisodeFacts> = when (sort) {
        PlaylistSort.NEWEST_FIRST -> episodes.sortedWith(compareByDescending<EpisodeFacts> { it.publishedAtMillis }.thenBy { it.id })
        PlaylistSort.OLDEST_FIRST -> episodes.sortedWith(compareBy<EpisodeFacts> { it.publishedAtMillis }.thenBy { it.id })
        // Unknown lengths go last either way.
        PlaylistSort.SHORTEST_FIRST -> episodes.sortedWith(compareBy<EpisodeFacts> { it.durationSec ?: Long.MAX_VALUE }.thenBy { it.id })
        PlaylistSort.LONGEST_FIRST -> episodes.sortedWith(compareByDescending<EpisodeFacts> { it.durationSec ?: -1L }.thenBy { it.id })
    }
}
