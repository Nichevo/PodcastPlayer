package app.podcastplayer.core.library

import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets

/** How the "New" feed (recent episodes from every podcast) is ordered. */
enum class RecentSort(val label: String, val byDay: Boolean) {
    NEWEST("Newest first", true),
    OLDEST("Oldest first", true),
    SHORTEST("Shortest first", false),
    LONGEST("Longest first", false),
    PODCAST("Podcast A–Z", false),
}

/** How far back the feed reaches. */
enum class RecentWindow(val label: String, val days: Int?) {
    DAY("24 hours", 1),
    THREE_DAYS("3 days", 3),
    WEEK("Week", 7),
    MONTH("Month", 30),
    ALL("All", null),
    ;

    /** The oldest publish time shown, or 0 for everything. */
    fun since(nowMs: Long): Long = days?.let { nowMs - it * LocalDates.DAY_MS } ?: 0L
}

data class RecentOptions(
    val sort: RecentSort = RecentSort.NEWEST,
    val window: RecentWindow = RecentWindow.WEEK,
    /** Hide finished and part-played episodes. */
    val unplayedOnly: Boolean = true,
    /** Hide episodes already in Up Next or a playlist. */
    val hideQueued: Boolean = false,
    /** Only shows you usually play (see ShowInterests). */
    val usualOnly: Boolean = false,
)

/** What the feed needs to know about one episode. */
data class RecentFacts(
    val id: Long,
    val podcastTitle: String,
    val publishedAt: Long,
    val durationSec: Long?,
    val played: Boolean,
    val positionMs: Long,
    val queued: Boolean,
    /** From a show you usually play. */
    val usual: Boolean = true,
)

/** A run of episodes under one heading ("Today", "Yesterday", …). Heading is null when not grouped by day. */
data class RecentSection<T>(val heading: String?, val items: List<T>)

object RecentFeed {
    private val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun <T> arrange(items: List<T>, options: RecentOptions, nowMs: Long, facts: (T) -> RecentFacts): List<T> {
        val since = options.window.since(nowMs)
        // Each episode once: the list is keyed by episode, and a repeated key closes the app.
        val kept = items.distinctBy { facts(it).id }.filter {
            val f = facts(it)
            f.publishedAt >= since &&
                (!options.unplayedOnly || (!f.played && f.positionMs == 0L)) &&
                (!options.hideQueued || !f.queued) &&
                (!options.usualOnly || f.usual)
        }
        val newest = compareByDescending<T> { facts(it).publishedAt }.thenBy { facts(it).id }
        val comparator: Comparator<T> = when (options.sort) {
            RecentSort.NEWEST -> newest
            RecentSort.OLDEST -> compareBy<T> { facts(it).publishedAt }.thenBy { facts(it).id }
            // Episodes with no known length go last either way.
            RecentSort.SHORTEST -> compareBy<T> { facts(it).durationSec ?: Long.MAX_VALUE }.then(newest)
            RecentSort.LONGEST -> compareByDescending<T> { facts(it).durationSec ?: -1L }.then(newest)
            RecentSort.PODCAST -> compareBy<T, String>(String.CASE_INSENSITIVE_ORDER) { facts(it).podcastTitle }.then(newest)
        }
        return kept.sortedWith(comparator)
    }

    /** Splits an arranged list into day sections for date sorts, or podcast sections for the A–Z sort. */
    fun <T> sections(
        arranged: List<T>,
        sort: RecentSort,
        nowMs: Long,
        zone: ZoneOffsets,
        facts: (T) -> RecentFacts,
    ): List<RecentSection<T>> {
        if (arranged.isEmpty()) return emptyList()
        val heading: (T) -> String? = when {
            sort.byDay -> { t -> dayHeading(facts(t).publishedAt, nowMs, zone) }
            sort == RecentSort.PODCAST -> { t -> facts(t).podcastTitle }
            else -> { _ -> null }
        }
        val out = mutableListOf<RecentSection<T>>()
        var current: String? = heading(arranged.first())
        var run = mutableListOf<T>()
        for (t in arranged) {
            val h = heading(t)
            if (h != current) {
                out += RecentSection(current, run)
                current = h
                run = mutableListOf()
            }
            run += t
        }
        out += RecentSection(current, run)
        return out
    }

    /** "Today", "Yesterday", a weekday within the last week, else "7 Dec" (or "7 Dec 2025" in another year). */
    fun dayHeading(publishedAt: Long, nowMs: Long, zone: ZoneOffsets): String {
        if (publishedAt <= 0) return "Unknown date"
        val day = LocalDates.epochDay(publishedAt, zone)
        val today = LocalDates.epochDay(nowMs, zone)
        val ago = today - day
        return when {
            ago < 0 -> "Upcoming"
            ago == 0L -> "Today"
            ago == 1L -> "Yesterday"
            ago < 7 -> weekdays[LocalDates.dayOfWeek(day) - 1]
            else -> {
                val d = LocalDates.civil(day)
                val sameYear = d.year == LocalDates.civil(today).year
                "${d.day} ${months[d.month - 1]}" + if (sameYear) "" else " ${d.year}"
            }
        }
    }
}
