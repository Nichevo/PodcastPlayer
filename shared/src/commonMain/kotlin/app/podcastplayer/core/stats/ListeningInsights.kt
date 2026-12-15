package app.podcastplayer.core.stats

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.LocalStamp
import kotlin.math.max
import kotlin.math.min

/** How long a stats period is. */
enum class PeriodKind { WEEK, MONTH, YEAR, ALL }

/**
 * One stretch of local days to report on. [toDay] never goes past today, so the current
 * week, month or year is the part of it so far.
 */
data class Period(
    val kind: PeriodKind,
    /** Null for all time. */
    val fromDay: Long?,
    val toDay: Long,
    /** Where the whole period would end (past [toDay] while it is still running). */
    val endDay: Long,
    val label: String,
    /** "Oct", "last week", "2025": the period before, for comparisons. */
    val previousLabel: String?,
)

object Periods {
    /** The period of [kind] that contains today, moved back [offset] periods (offset 0 = now, -1 = the one before). */
    fun of(kind: PeriodKind, offset: Int, today: Long): Period = when (kind) {
        PeriodKind.WEEK -> {
            val from = LocalDates.weekStart(today) + 7L * offset
            val end = from + 6
            Period(kind, from, min(end, today), end, weekLabel(from, end, today), if (offset == 0) "last week" else "the week before")
        }
        PeriodKind.MONTH -> {
            val now = LocalDates.civil(today)
            val index = now.year * 12 + (now.month - 1) + offset
            val (from, end) = monthBounds(index)
            val prev = (index - 1).mod(12)
            val year = index.floorDiv(12)
            Period(kind, from, min(end, today), end, "${LocalDates.monthNames[index.mod(12)]} $year", LocalDates.monthNames[prev].take(3))
        }
        PeriodKind.YEAR -> {
            val year = LocalDates.civil(today).year + offset
            val from = LocalDates.epochDay(CivilDate(year, 1, 1))
            val end = LocalDates.epochDay(CivilDate(year, 12, 31))
            Period(kind, from, min(end, today), end, "$year", "${year - 1}")
        }
        PeriodKind.ALL -> Period(kind, null, today, today, "All time", null)
    }

    /**
     * The same stretch of the period before: for a period still running, only as many days
     * into it as have passed in this one, so half a month is compared with half a month.
     */
    fun previous(p: Period, today: Long): Period? {
        val from = p.fromDay ?: return null
        val before = when (p.kind) {
            PeriodKind.WEEK -> of(PeriodKind.WEEK, 0, from - 1)
            PeriodKind.MONTH -> of(PeriodKind.MONTH, 0, from - 1)
            PeriodKind.YEAR -> of(PeriodKind.YEAR, 0, from - 1)
            PeriodKind.ALL -> return null
        }
        val prevFrom = before.fromDay ?: return null
        val elapsed = p.toDay - from
        val to = min(before.endDay, prevFrom + elapsed)
        return before.copy(toDay = min(to, today))
    }

    /** First and last epoch day of month number [index] (year * 12 + month - 1). */
    fun monthBounds(index: Int): Pair<Long, Long> {
        val year = index.floorDiv(12)
        val month = index.mod(12) + 1
        val from = LocalDates.epochDay(CivilDate(year, month, 1))
        val nextIndex = index + 1
        val next = LocalDates.epochDay(CivilDate(nextIndex.floorDiv(12), nextIndex.mod(12) + 1, 1))
        return from to next - 1
    }

    fun monthIndex(epochDay: Long): Int = LocalDates.civil(epochDay).let { it.year * 12 + it.month - 1 }

    private fun weekLabel(from: Long, end: Long, today: Long): String {
        if (today in from..end) return "This week"
        if (today in from + 7..end + 7) return "Last week"
        val a = LocalDates.civil(from)
        val b = LocalDates.civil(end)
        val aText = if (a.month == b.month) "${a.day}" else "${a.day} ${LocalDates.monthNames[a.month - 1].take(3)}"
        return "$aText–${b.day} ${LocalDates.monthNames[b.month - 1].take(3)} ${b.year}"
    }
}

data class MonthTotal(val year: Int, val month: Int, val listenedMs: Long, val audioMs: Long) {
    val index: Int get() = year * 12 + month - 1
}

/** A stretch of days that a chart draws as one point or bar. */
data class TimeBucket(val fromDay: Long, val toDay: Long, val label: String)

/** One podcast in a share-over-time chart; [podcastId] null with [isOther] for everything else together. */
data class ShareSeries(val podcastId: Long?, val title: String, val totalMs: Long, val isOther: Boolean = false)

data class ShareOverTime(
    val buckets: List<TimeBucket>,
    val series: List<ShareSeries>,
    /** Time spent, [bucket][series]. */
    val values: List<List<Long>>,
) {
    /** Share of each bucket's listening, 0..1, [bucket][series]; all zeros for an empty bucket. */
    val shares: List<List<Float>> get() = values.map { row ->
        val total = row.sum()
        row.map { if (total > 0) it.toFloat() / total else 0f }
    }
}

/** How a podcast's share of listening has moved: recent window against the stretch before it. */
data class ShowTrend(
    val podcastId: Long?,
    val title: String,
    val recentShare: Float,
    val earlierShare: Float,
    /** 1 = most listened; null when it wasn't heard at all in that window. */
    val recentRank: Int?,
    val earlierRank: Int?,
    /** Share in each of the last few windows, oldest first, for a sparkline. */
    val history: List<Float>,
    val lastHeardAt: Long?,
) {
    val change: Float get() = recentShare - earlierShare
}

data class ShowTrends(val rising: List<ShowTrend>, val fading: List<ShowTrend>, val recentDays: Int, val earlierDays: Int)

/** Listening without a break of more than a couple of minutes, possibly over several episodes. */
data class Sitting(
    val startedAt: Long,
    val endedAt: Long,
    val start: LocalStamp,
    val listenedMs: Long,
    val episodeIds: List<Long>,
)

data class Rhythm(
    /** Time spent, [day of week, Monday first][hour]. */
    val grid: List<List<Long>>,
    val byHour: List<Long>,
    val byWeekday: List<Long>,
    val peakHour: Int?,
    /** The busiest two hours in a row: starting hour, and the days of the week (0 = Monday) that make it busy. */
    val peakWindowStart: Int?,
    val peakWindowDays: List<Int>,
    /** The output used most in the busiest two hours. */
    val peakWindowOutput: AudioOutput?,
    val weekdayPerDayMs: Long,
    val weekendPerDayMs: Long,
    val weekdayMedianSittingMs: Long?,
    val weekendMedianSittingMs: Long?,
)

data class Habits(
    /** Episodes by how old they were when first started: same day, within a week, within a month, older. */
    val freshness: List<Int>,
    /** Sittings by length: <5m, 5-15m, 15-30m, 30-45m, 45-60m, 1-2h, 2h+. */
    val sittingLengths: List<Int>,
    val medianSittingMs: Long?,
    val longestSitting: Sitting?,
    /** Average speed in each bucket of [buckets]; null where nothing was heard. */
    val speedOverTime: List<Float?>,
    val buckets: List<TimeBucket>,
    /** Median time from adding an episode to Up Next to starting it. */
    val medianUpNextWaitMs: Long?,
    val finished: Int,
    val abandoned: Int,
) {
    /** Of the episodes that ended one way or the other, how many were finished. */
    val finishRate: Float? get() = (finished + abandoned).takeIf { it > 0 }?.let { finished.toFloat() / it }
}

enum class MilestoneKind { HOURS, FINISHED, LONGEST_SITTING, BIGGEST_DAY, LONGEST_STREAK, FIRST_LISTEN }

data class Milestone(
    val kind: MilestoneKind,
    /** Hours, episodes, milliseconds or days, depending on [kind]. */
    val value: Long,
    val atMillis: Long,
    val epochDay: Long,
    val episodeId: Long? = null,
    val episodes: Int = 0,
)

/** Rhythm, trends, habits and milestones, worked out from the same listening history as [ListeningStats]. */
class ListeningInsights(private val stats: ListeningStats) {

    private val zone get() = stats.zone

    /** All listening grouped into sittings, oldest first. */
    val sittings: List<Sitting> by lazy { buildSittings() }

    /** Time per calendar month from the first month with listening to the current one, zeros included. */
    val months: List<MonthTotal> by lazy {
        val byMonth = stats.listens.groupBy { Periods.monthIndex(it.start.epochDay) }
        val first = byMonth.keys.minOrNull() ?: return@lazy emptyList()
        val last = Periods.monthIndex(stats.today)
        (first..max(first, last)).map { i ->
            val l = byMonth[i].orEmpty()
            MonthTotal(i.floorDiv(12), i.mod(12) + 1, l.sumOf { it.listenedMs }, l.sumOf { it.audioMs })
        }
    }

    /** The [count] months ending with the month of [lastDay], zeros included. */
    fun monthsEnding(lastDay: Long, count: Int): List<MonthTotal> {
        val last = Periods.monthIndex(lastDay)
        val known = months.associateBy { it.index }
        return (last - count + 1..last).map { i -> known[i] ?: MonthTotal(i.floorDiv(12), i.mod(12) + 1, 0, 0) }
    }

    /** Sensible chart buckets for a range: days for a week, weeks for a month or two, months beyond that. */
    fun buckets(fromDay: Long, toDay: Long): List<TimeBucket> {
        val days = toDay - fromDay + 1
        return when {
            days <= 14 -> (fromDay..toDay).map { d -> TimeBucket(d, d, LocalDates.dayNames[LocalDates.dayOfWeek(d) - 1].take(1)) }
            days <= 70 -> {
                val out = mutableListOf<TimeBucket>()
                var start = LocalDates.weekStart(fromDay)
                while (start <= toDay) {
                    val c = LocalDates.civil(max(start, fromDay))
                    out += TimeBucket(max(start, fromDay), min(start + 6, toDay), "${c.day} ${LocalDates.monthNames[c.month - 1].take(3)}")
                    start += 7
                }
                out
            }
            else -> (Periods.monthIndex(fromDay)..Periods.monthIndex(toDay)).map { i ->
                val (a, b) = Periods.monthBounds(i)
                TimeBucket(max(a, fromDay), min(b, toDay), LocalDates.monthNames[i.mod(12)].take(3))
            }
        }
    }

    private fun podcastKey(id: Long): Pair<Long?, String> {
        val h = stats.histories[id]
        return (h?.info?.podcastId) to (h?.podcastTitle ?: "Removed podcast")
    }

    /** Each podcast's share of listening over the range, the top [top] podcasts by time and the rest as "Other". */
    fun shareOverTime(fromDay: Long, toDay: Long, top: Int = 5): ShareOverTime {
        val buckets = buckets(fromDay, toDay)
        val ls = stats.listens.filter { it.start.epochDay in fromDay..toDay }
        val totals = ls.groupBy { podcastKey(it.episodeId) }.mapValues { (_, l) -> l.sumOf { it.listenedMs } }
        val ranked = totals.entries.sortedByDescending { it.value }
        val kept = ranked.take(top).map { it.key }
        val series = kept.map { k -> ShareSeries(k.first, k.second, totals.getValue(k)) }.toMutableList()
        val otherMs = ranked.drop(top).sumOf { it.value }
        if (otherMs > 0) series += ShareSeries(null, "Other", otherMs, isOther = true)
        val index = kept.withIndex().associate { (i, k) -> k to i }
        val values = buckets.map { b ->
            val row = MutableList(series.size) { 0L }
            ls.filter { it.start.epochDay in b.fromDay..b.toDay }.forEach { l ->
                val i = index[podcastKey(l.episodeId)] ?: (series.size - 1)
                if (i >= 0) row[i] += l.listenedMs
            }
            row
        }
        return ShareOverTime(buckets, series, values)
    }

    /**
     * Podcasts whose share of listening went up or down: the last [recentDays] up to [toDay]
     * against the [earlierDays] before that. Small moves (under [minChange]) are left out.
     */
    fun trends(toDay: Long, recentDays: Int = 30, earlierDays: Int = 90, minChange: Float = 0.03f, limit: Int = 3): ShowTrends {
        val recentFrom = toDay - recentDays + 1
        val earlierFrom = recentFrom - earlierDays
        fun shares(from: Long, to: Long): Map<Pair<Long?, String>, Float> {
            val m = stats.listens.filter { it.start.epochDay in from..to }.groupBy { podcastKey(it.episodeId) }
                .mapValues { (_, l) -> l.sumOf { it.listenedMs } }
            val total = m.values.sum().toFloat()
            return if (total <= 0f) emptyMap() else m.mapValues { it.value / total }
        }
        fun ranks(s: Map<Pair<Long?, String>, Float>) = s.entries.sortedByDescending { it.value }.withIndex().associate { (i, e) -> e.key to i + 1 }
        val recent = shares(recentFrom, toDay)
        val earlier = shares(earlierFrom, recentFrom - 1)
        if (recent.isEmpty() || earlier.isEmpty()) return ShowTrends(emptyList(), emptyList(), recentDays, earlierDays)
        val recentRanks = ranks(recent)
        val earlierRanks = ranks(earlier)
        val windows = (5 downTo 0).map { k -> shares(toDay - recentDays * (k + 1) + 1, toDay - recentDays * k) }
        val lastHeard = stats.listens.groupBy { podcastKey(it.episodeId) }.mapValues { (_, l) -> l.maxOf { it.startedAt + it.listenedMs } }
        val all = (recent.keys + earlier.keys).map { k ->
            ShowTrend(
                podcastId = k.first,
                title = k.second,
                recentShare = recent[k] ?: 0f,
                earlierShare = earlier[k] ?: 0f,
                recentRank = recentRanks[k],
                earlierRank = earlierRanks[k],
                history = windows.map { it[k] ?: 0f },
                lastHeardAt = lastHeard[k],
            )
        }
        return ShowTrends(
            rising = all.filter { it.change >= minChange }.sortedByDescending { it.change }.take(limit),
            fading = all.filter { it.change <= -minChange }.sortedBy { it.change }.take(limit),
            recentDays = recentDays,
            earlierDays = earlierDays,
        )
    }

    fun rhythm(fromDay: Long, toDay: Long): Rhythm {
        val ls = stats.listens.filter { it.start.epochDay in fromDay..toDay }
        val grid = List(7) { MutableList(24) { 0L } }
        val outputs = mutableMapOf<Pair<Int, AudioOutput>, Long>()
        for (l in ls) {
            grid[l.start.dayOfWeek - 1][l.start.hour] += l.listenedMs
            outputs[l.start.hour to l.output] = (outputs[l.start.hour to l.output] ?: 0) + l.listenedMs
        }
        val byHour = (0 until 24).map { h -> grid.sumOf { it[h] } }
        val byWeekday = grid.map { it.sum() }
        val peakHour = byHour.indices.maxByOrNull { byHour[it] }?.takeIf { byHour[it] > 0 }
        val window = (0 until 23).maxWithOrNull(compareBy<Int>({ byHour[it] + byHour[it + 1] }, { byHour[it] }))?.takeIf { byHour[it] + byHour[it + 1] > 0 }
        val windowDays = window?.let { w ->
            val perDay = grid.map { it[w] + it[w + 1] }
            val best = perDay.max()
            perDay.indices.filter { best > 0 && perDay[it] >= best * 0.6 }
        }.orEmpty()
        val windowOutput = window?.let { w ->
            outputs.filterKeys { it.first == w || it.first == w + 1 }.entries.groupBy { it.key.second }
                .mapValues { (_, e) -> e.sumOf { it.value } }.maxByOrNull { it.value }?.key
        }
        val days = (fromDay..toDay)
        val weekdays = days.count { LocalDates.dayOfWeek(it) <= 5 }.coerceAtLeast(1)
        val weekends = days.count { LocalDates.dayOfWeek(it) > 5 }.coerceAtLeast(1)
        val inRange = sittings.filter { it.start.epochDay in fromDay..toDay }
        return Rhythm(
            grid = grid,
            byHour = byHour,
            byWeekday = byWeekday,
            peakHour = peakHour,
            peakWindowStart = window,
            peakWindowDays = windowDays,
            peakWindowOutput = windowOutput,
            weekdayPerDayMs = byWeekday.take(5).sum() / weekdays,
            weekendPerDayMs = byWeekday.drop(5).sum() / weekends,
            weekdayMedianSittingMs = median(inRange.filter { it.start.dayOfWeek <= 5 }.map { it.listenedMs }),
            weekendMedianSittingMs = median(inRange.filter { it.start.dayOfWeek > 5 }.map { it.listenedMs }),
        )
    }

    fun habits(fromDay: Long, toDay: Long): Habits {
        val fromMs = LocalDates.startOfDayMillis(fromDay, zone)
        val toMs = LocalDates.startOfDayMillis(toDay + 1, zone)
        val fresh = MutableList(4) { 0 }
        stats.histories.values.forEach { h ->
            val started = h.firstListenedAt ?: return@forEach
            val published = h.info?.publishedAt?.takeIf { it > 0 } ?: return@forEach
            if (started !in fromMs until toMs || h.audioMs < ListeningStats.STARTED_MS) return@forEach
            val age = max(0L, started - published)
            fresh[when {
                age < LocalDates.DAY_MS -> 0
                age < 7 * LocalDates.DAY_MS -> 1
                age < 30 * LocalDates.DAY_MS -> 2
                else -> 3
            }]++
        }
        val inRange = sittings.filter { it.start.epochDay in fromDay..toDay }
        val lengths = MutableList(SITTING_EDGES_MIN.size + 1) { 0 }
        inRange.forEach { s ->
            val minutes = s.listenedMs / 60_000
            lengths[SITTING_EDGES_MIN.indexOfFirst { minutes < it }.let { if (it < 0) SITTING_EDGES_MIN.size else it }]++
        }
        val buckets = buckets(fromDay, toDay)
        val speeds = buckets.map { b ->
            val l = stats.listens.filter { it.start.epochDay in b.fromDay..b.toDay }
            val listened = l.sumOf { it.listenedMs }
            if (listened > 0) l.sumOf { it.audioMs }.toFloat() / listened else null
        }
        val report = stats.report(fromDay, toDay)
        return Habits(
            freshness = fresh,
            sittingLengths = lengths,
            medianSittingMs = median(inRange.map { it.listenedMs }),
            longestSitting = inRange.maxByOrNull { it.listenedMs },
            speedOverTime = speeds,
            buckets = buckets,
            medianUpNextWaitMs = median(upNextWaits(fromMs, toMs)),
            finished = report.totals.episodesFinished,
            abandoned = report.totals.episodesAbandoned,
        )
    }

    /** For each episode added to Up Next in [fromMs, toMs), how long until it was first played. */
    internal fun upNextWaits(fromMs: Long, toMs: Long): List<Long> {
        val out = mutableListOf<Long>()
        stats.events.groupBy { it.episodeId }.values.forEach { es ->
            var addedAt: Long? = null
            for (e in es) {
                when (e.type) {
                    PlaybackEventType.ADDED_TO_UP_NEXT -> if (addedAt == null && e.atMillis in fromMs until toMs) addedAt = e.atMillis
                    PlaybackEventType.REMOVED_FROM_UP_NEXT -> addedAt = null
                    PlaybackEventType.PLAY -> addedAt?.let { out += e.atMillis - it; addedAt = null }
                    else -> {}
                }
            }
        }
        return out
    }

    /** The latest landmarks, all time: hours and episodes passed, records, and where it all started. */
    val milestones: List<Milestone> by lazy {
        val out = mutableListOf<Milestone>()
        var total = 0L
        var lastHours: Milestone? = null
        for (l in stats.listens) {
            val before = total
            total += l.listenedMs
            val passed = HOUR_MARKS.lastOrNull { before < it * HOUR_MS && total >= it * HOUR_MS }
            if (passed != null) {
                val at = l.startedAt + (passed * HOUR_MS - before)
                lastHours = Milestone(MilestoneKind.HOURS, passed, at, LocalDates.epochDay(at, zone), l.episodeId)
            }
        }
        lastHours?.let { out += it }
        val finished = stats.histories.values.mapNotNull { h -> h.finishedAt?.takeIf { h.outcome == EpisodeOutcome.FINISHED }?.let { it to h.episodeId } }
            .sortedBy { it.first }
        FINISHED_MARKS.lastOrNull { finished.size >= it }?.let { mark ->
            val (at, id) = finished[(mark - 1).toInt()]
            out += Milestone(MilestoneKind.FINISHED, mark, at, LocalDates.epochDay(at, zone), id)
        }
        sittings.maxByOrNull { it.listenedMs }?.let { s ->
            out += Milestone(MilestoneKind.LONGEST_SITTING, s.listenedMs, s.startedAt, s.start.epochDay, s.episodeIds.firstOrNull(), s.episodeIds.size)
        }
        stats.allDays.maxByOrNull { it.value }?.let { (day, ms) ->
            val episodes = stats.listens.filter { it.start.epochDay == day }.map { it.episodeId }.distinct().size
            out += Milestone(MilestoneKind.BIGGEST_DAY, ms, LocalDates.startOfDayMillis(day, zone), day, episodes = episodes)
        }
        stats.streaks().let { s ->
            val end = s.longestEndDay
            if (end != null && s.longest > 1) out += Milestone(MilestoneKind.LONGEST_STREAK, s.longest.toLong(), LocalDates.startOfDayMillis(end, zone), end)
        }
        stats.listens.firstOrNull()?.let { l ->
            out += Milestone(MilestoneKind.FIRST_LISTEN, 0, l.startedAt, l.start.epochDay, l.episodeId)
        }
        out
    }

    private fun buildSittings(): List<Sitting> {
        val out = mutableListOf<Sitting>()
        var cur: MutableList<Listen>? = null
        fun flush() {
            val c = cur ?: return
            out += Sitting(
                startedAt = c.first().startedAt,
                endedAt = c.maxOf { it.startedAt + it.listenedMs },
                start = c.first().start,
                listenedMs = c.sumOf { it.listenedMs },
                episodeIds = c.map { it.episodeId }.distinct(),
            )
        }
        for (l in stats.listens.sortedBy { it.startedAt }) {
            val c = cur
            if (c != null && l.startedAt - c.maxOf { it.startedAt + it.listenedMs } <= JOIN_GAP_MS) c += l
            else { flush(); cur = mutableListOf(l) }
        }
        flush()
        return out
    }

    companion object {
        const val JOIN_GAP_MS = 2 * 60_000L
        private const val HOUR_MS = 3_600_000L
        /** Upper edges, in minutes, of the sitting-length bins; the last bin is everything longer. */
        val SITTING_EDGES_MIN = listOf(5L, 15L, 30L, 45L, 60L, 120L)
        val SITTING_LABELS = listOf("<5m", "5–15", "15–30", "30–45", "45–60", "1–2h", "2h+")
        val FRESHNESS_LABELS = listOf("Same day", "This week", "This month", "Older")
        val HOUR_MARKS = listOf(10L, 25L, 50L, 100L, 250L, 500L, 750L, 1000L, 1500L, 2000L, 3000L, 4000L, 5000L, 7500L, 10000L)
        val FINISHED_MARKS = listOf(10L, 25L, 50L, 100L, 250L, 500L, 750L, 1000L, 1500L, 2000L, 3000L, 5000L)

        fun median(values: List<Long>): Long? {
            if (values.isEmpty()) return null
            val s = values.sorted()
            return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }
    }
}
