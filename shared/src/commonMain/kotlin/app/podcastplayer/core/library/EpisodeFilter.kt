package app.podcastplayer.core.library

/** Filters on the podcast page. */
enum class EpisodeFilter { ALL, UNPLAYED, IN_PROGRESS, PLAYED, FAVOURITES, DOWNLOADED }

enum class EpisodeSort { NEWEST_FIRST, OLDEST_FIRST }

data class EpisodeState(
    val played: Boolean,
    val positionMs: Long,
    val favourite: Boolean,
    val downloaded: Boolean,
)

object EpisodeFilters {
    fun matches(filter: EpisodeFilter, s: EpisodeState): Boolean = when (filter) {
        EpisodeFilter.ALL -> true
        EpisodeFilter.UNPLAYED -> !s.played && s.positionMs == 0L
        EpisodeFilter.IN_PROGRESS -> !s.played && s.positionMs > 0L
        EpisodeFilter.PLAYED -> s.played
        EpisodeFilter.FAVOURITES -> s.favourite
        EpisodeFilter.DOWNLOADED -> s.downloaded
    }
}
