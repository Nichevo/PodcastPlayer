package app.podcastplayer.core.books

import app.podcastplayer.core.stats.MonthTotal
import app.podcastplayer.core.stats.Period
import app.podcastplayer.core.stats.Periods
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlinx.serialization.Serializable

/** How long one book was listened to on one day, on one device. [day] is days since 1970-01-01, local. */
@Serializable
data class BookDay(val day: Long, val id: String, /** By the clock. */ val listenedMs: Long, /** Of the book: more at 2x. */ val audioMs: Long)

object BookDays {
    fun add(days: List<BookDay>, day: Long, id: String, listenedMs: Long, audioMs: Long): List<BookDay> {
        if (listenedMs <= 0) return days
        val i = days.indexOfLast { it.day == day && it.id == id }
        if (i < 0) return days + BookDay(day, id, listenedMs, audioMs)
        return days.toMutableList().also { it[i] = it[i].copy(listenedMs = it[i].listenedMs + listenedMs, audioMs = it[i].audioMs + audioMs) }
    }

    /** What the other device says now, with what it said before: a device that was set up anew has forgotten. */
    fun keep(old: List<BookDay>, new: List<BookDay>): List<BookDay> =
        if (old == new) old else (old + new).groupBy { it.day to it.id }.values.map { same -> same.maxBy { it.listenedMs } }.sortedWith(compareBy({ it.day }, { it.id }))
}

/** Measures listening between beats that come while a book plays, and once more when it stops. */
class BookMeter {
    private var last = -1L

    /** Returns how long was listened since the beat before. [now] only has to go forward. */
    fun beat(playing: Boolean, now: Long): Long {
        // A gap longer than any beat takes is a device that slept.
        val took = if (last >= 0) (now - last).takeIf { it in 0..60_000 } ?: 0 else 0
        last = if (playing) now else -1
        return took
    }
}

/** Everything the book stats are made of. */
data class BookHistory(val books: List<Book> = emptyList(), val states: Map<String, BookState> = emptyMap(), val days: List<BookDay> = emptyList()) {
    fun book(id: String): Book? = books.firstOrNull { it.id == id }
}

data class BookTime(val id: String, val listenedMs: Long, val audioMs: Long)

data class BookReport(
    val fromDay: Long,
    val toDay: Long,
    /** Every day of the period with how long was listened, also the ones with nothing. */
    val days: List<Pair<Long, Long>>,
    val listenedMs: Long,
    val audioMs: Long,
    /** Longest first. */
    val books: List<BookTime>,
    /** Latest first; for all time, also those with no date. */
    val finished: List<BookState>,
    /** How long the finished books are together. */
    val finishedMs: Long,
    /** Who wrote the finished ones, most first. */
    val authors: List<Pair<String, Int>>,
) {
    val daysListened: Int get() = days.count { it.second > 0 }
    val speed: Float get() = if (listenedMs > 0) audioMs.toFloat() / listenedMs else 1f
    val isEmpty: Boolean get() = listenedMs == 0L && finished.isEmpty()
}

object BookStats {
    fun firstDay(h: BookHistory, zone: ZoneOffsets): Long? =
        (h.days.map { it.day } + h.states.values.mapNotNull { s -> s.finishedAt?.takeIf { s.status == BookStatus.FINISHED }?.let { LocalDates.epochDay(it, zone) } }).minOrNull()

    fun report(h: BookHistory, period: Period, zone: ZoneOffsets): BookReport {
        val from = period.fromDay ?: h.days.minOfOrNull { it.day } ?: period.toDay
        val inside = h.days.filter { it.day in from..period.toDay }
        val byDay = inside.groupBy { it.day }.mapValues { (_, d) -> d.sumOf { it.listenedMs } }
        val finished = h.states.values.filter { s ->
            s.status == BookStatus.FINISHED && h.book(s.id) != null &&
                (period.fromDay == null || s.finishedAt?.let { LocalDates.epochDay(it, zone) in from..period.toDay } == true)
        }.sortedWith(compareByDescending<BookState> { it.finishedAt ?: 0L }.thenBy { BookText.sortKey(h.book(it.id)!!.title) })
        return BookReport(
            from, period.toDay, (from..period.toDay).map { it to (byDay[it] ?: 0L) },
            inside.sumOf { it.listenedMs }, inside.sumOf { it.audioMs },
            inside.groupBy { it.id }.map { (id, d) -> BookTime(id, d.sumOf { it.listenedMs }, d.sumOf { it.audioMs }) }.sortedByDescending { it.listenedMs },
            finished, finished.sumOf { h.book(it.id)!!.durationMs },
            finished.flatMap { BookText.authors(h.book(it.id)!!.author).take(1) }.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }),
        )
    }

    /** Listening in the [count] months up to the one with [toDay]. */
    fun months(h: BookHistory, toDay: Long, count: Int): List<MonthTotal> {
        val byMonth = h.days.groupBy { Periods.monthIndex(it.day) }
        val end = Periods.monthIndex(toDay)
        return (end - count + 1..end).map { i -> MonthTotal(i.floorDiv(12), i.mod(12) + 1, byMonth[i].orEmpty().sumOf { it.listenedMs }, byMonth[i].orEmpty().sumOf { it.audioMs }) }
    }
}
