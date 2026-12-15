package app.podcastplayer.core.discovery

import app.podcastplayer.core.stats.EpisodeHistory
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.util.LocalDates.DAY_MS
import kotlin.math.max
import kotlin.math.min

/** A subscribed show, as far as interest is concerned. */
data class ShowFacts(
    val podcastId: Long,
    val title: String,
    /** When it was subscribed (0 if unknown). */
    val subscribedAt: Long,
)

/** One episode's release, for working out how much of a show's output gets played. */
data class Release(val podcastId: Long, val publishedAt: Long)

/** Why a show is suggested for unsubscribing. */
enum class TidyReason {
    /** Nothing played for the whole look-back. */
    NEVER,
    /** Plays only a small share of what it releases. */
    RARELY,
}

/** How much one show actually gets listened to. */
data class ShowInterest(
    val podcastId: Long,
    /** Since when listening to this show has been watched: the later of subscribing and the first logged event. */
    val trackedSince: Long,
    /** Episodes heard (2+ minutes, or finished) over all time. */
    val heard: Int,
    /** Time spent on it in the last [ShowInterests.WINDOW_DAYS] days. */
    val recentListenedMs: Long,
    /** When an episode was last heard. */
    val lastHeardAt: Long?,
    /** Episodes released in the look-back window. */
    val recentReleased: Int,
    /** Of those, how many were heard. */
    val recentHeard: Int,
    /** Episodes released since the last one heard (or since subscribing). */
    val newSinceLastHeard: Int,
    /** Episodes heard in each of the last 12 months (30-day steps), oldest first. */
    val monthly: List<Int>,
    /** Kept by hand: not suggested for removal until this time. */
    val keptUntil: Long?,
    /** Shows you usually play: their new episodes stay in "My usual shows" on the New tab. */
    val usual: Boolean,
    /** Set when the show is suggested for unsubscribing. */
    val tidy: TidyReason?,
) {
    /** Share of recent releases heard, or null if nothing came out recently. */
    val playRate: Float? get() = if (recentReleased > 0) recentHeard.toFloat() / recentReleased else null
}

/**
 * Works out which shows are actually listened to. Judged only from listening logged in this app,
 * so a show needs some history here ([MIN_TRACKED_DAYS]) before it is ever called unloved.
 */
object ShowInterests {
    const val WINDOW_DAYS = 90
    /** History needed before a show can be suggested for removal. */
    const val MIN_TRACKED_DAYS = 30
    /** History needed before a show can drop out of "My usual shows". */
    const val USUAL_MIN_TRACKED_DAYS = 14
    /** A show heard within this many days always counts as usual. */
    const val USUAL_RECENT_DAYS = 30
    /** Share of new episodes played that makes a show usual. */
    const val USUAL_RATE = 0.25f
    /** Below this share of new episodes played, a show counts as rarely played. */
    const val RARE_RATE = 0.15f
    const val RARE_MIN_RELEASES = 4
    /** How long "Keep" hides a show from the suggestions. */
    const val KEEP_DAYS = 182
    /** Two minutes of listening, or a finish, counts as having heard an episode. */
    const val HEARD_MS = 120_000L

    fun isHeard(h: EpisodeHistory): Boolean =
        h.listenedMs >= HEARD_MS || (h.outcome == EpisodeOutcome.FINISHED && h.listenedMs > 0)

    fun compute(
        shows: List<ShowFacts>,
        releases: List<Release>,
        histories: Collection<EpisodeHistory>,
        /** When the listening log starts (first event), or null if it's empty. */
        logStartedAt: Long?,
        kept: Map<Long, Long>,
        now: Long,
    ): Map<Long, ShowInterest> {
        val byShow = histories.filter { it.info?.podcastId != null }.groupBy { it.info!!.podcastId!! }
        val releasesBy = releases.groupBy { it.podcastId }
        val logStart = logStartedAt ?: now
        return shows.associate { show ->
            val hs = byShow[show.podcastId].orEmpty()
            val heard = hs.filter(::isHeard)
            val trackedSince = max(show.subscribedAt, logStart)
            val trackedDays = (now - trackedSince) / DAY_MS
            val windowStart = max(trackedSince, now - WINDOW_DAYS * DAY_MS)
            val lastHeard = heard.mapNotNull { it.lastListenedAt }.maxOrNull()
            val recent = releasesBy[show.podcastId].orEmpty().filter { it.publishedAt in windowStart..now }
            // An episode counts once, whenever it was heard, if it came out in the window.
            val recentHeard = heard.count { (it.info?.publishedAt ?: 0) in windowStart..now }
            val newSince = releasesBy[show.podcastId].orEmpty().count { it.publishedAt > (lastHeard ?: show.subscribedAt) }
            val recentMs = hs.filter { (it.lastListenedAt ?: 0) >= now - WINDOW_DAYS * DAY_MS }.sumOf { it.listenedMs }
            val monthly = (11 downTo 0).map { m ->
                val to = now - m * 30 * DAY_MS
                val from = to - 30 * DAY_MS
                heard.count { (it.lastListenedAt ?: 0) in from until to }
            }
            val rate = if (recent.isNotEmpty()) min(1f, recentHeard.toFloat() / recent.size) else null
            val heardInWindow = lastHeard != null && lastHeard >= windowStart
            val keptUntil = kept[show.podcastId]?.takeIf { it > now }

            val tidy = when {
                keptUntil != null || trackedDays < MIN_TRACKED_DAYS -> null
                !heardInWindow -> TidyReason.NEVER
                recent.size >= RARE_MIN_RELEASES && rate != null && rate < RARE_RATE &&
                    (lastHeard ?: 0) < now - USUAL_RECENT_DAYS * DAY_MS -> TidyReason.RARELY
                else -> null
            }
            val usual = trackedDays < USUAL_MIN_TRACKED_DAYS ||
                (lastHeard != null && lastHeard >= now - USUAL_RECENT_DAYS * DAY_MS) ||
                (rate != null && rate >= USUAL_RATE)

            show.podcastId to ShowInterest(
                podcastId = show.podcastId,
                trackedSince = trackedSince,
                heard = heard.size,
                recentListenedMs = recentMs,
                lastHeardAt = lastHeard,
                recentReleased = recent.size,
                recentHeard = min(recentHeard, recent.size),
                newSinceLastHeard = newSince,
                monthly = monthly,
                keptUntil = keptUntil,
                usual = usual,
                tidy = tidy,
            )
        }
    }
}

/** One genre's share of listening, for the taste bar on Discover. */
data class GenreShare(val genre: String, val listenedMs: Long, val share: Float)

object Taste {
    /**
     * Splits recent listening time by each show's main genre (its first category).
     * Shows with no category are left out; the rest add up to 1.
     */
    fun genres(listenedMs: Map<Long, Long>, categories: Map<Long, List<String>>): List<GenreShare> {
        val byGenre = HashMap<String, Long>()
        listenedMs.forEach { (id, ms) ->
            val genre = categories[id]?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            if (ms > 0) byGenre[genre] = (byGenre[genre] ?: 0) + ms
        }
        val total = byGenre.values.sum().takeIf { it > 0 } ?: return emptyList()
        return byGenre.entries.sortedByDescending { it.value }.map { GenreShare(it.key, it.value, it.value.toFloat() / total) }
    }
}
