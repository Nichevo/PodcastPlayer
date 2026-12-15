package app.podcastplayer.core.stats

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.LocalStamp
import kotlin.math.max
import kotlin.math.min

/**
 * One sitting with an episode: back-to-back sessions (split by speed changes, seeks or skips)
 * joined up, so the history shows "8:02–8:16, 0:00 → 28:20" rather than a dozen fragments.
 */
data class HistorySitting(
    val episodeId: Long,
    val startedAt: Long,
    val endedAt: Long,
    val start: LocalStamp,
    val end: LocalStamp,
    /** Time spent listening. */
    val listenedMs: Long,
    /** Audio covered. */
    val audioMs: Long,
    /** Episode position when the sitting began. */
    val fromMs: Long,
    /** Episode position when it ended. */
    val toMs: Long,
    /** Outputs used, most time first. */
    val outputs: List<AudioOutput>,
    /** Output device names, most time first. */
    val devices: List<String>,
) {
    /** Average speed, weighted by time. */
    val speed: Float get() = if (listenedMs > 0) audioMs.toFloat() / listenedMs else 1f
}

/** An episode's listening on one day. */
data class HistoryEntry(
    val history: EpisodeHistory,
    /** Sittings that started this day, oldest first. */
    val sittings: List<HistorySitting>,
    /** When it was finished, if that happened this day. */
    val finishedAt: Long?,
) {
    val episodeId: Long get() = history.episodeId
    val listenedMs: Long get() = sittings.sumOf { it.listenedMs }
    val audioMs: Long get() = sittings.sumOf { it.audioMs }
    val lastAt: Long get() = sittings.maxOf { it.endedAt }
}

/** A local day of listening. */
data class HistoryDay(
    val epochDay: Long,
    /** All listening this day (not narrowed by the filter). */
    val listenedMs: Long,
    val audioMs: Long,
    /** Every sitting this day as minutes of the day (start, end), for a 24-hour strip. Not filtered. */
    val spans: List<Pair<Int, Int>>,
    /** Episodes, most recently heard first. */
    val entries: List<HistoryEntry>,
)

enum class HistoryFilter(val label: String) {
    ALL("All"), FINISHED("Finished"), PART_WAY("Part-way"), FAVOURITES("★");

    fun matches(h: EpisodeHistory): Boolean = when (this) {
        ALL -> true
        FINISHED -> h.outcome == EpisodeOutcome.FINISHED
        PART_WAY -> h.outcome == EpisodeOutcome.IN_PROGRESS || h.outcome == EpisodeOutcome.ABANDONED
        FAVOURITES -> h.info?.favourite == true
    }
}

/** The listening log as a day-by-day diary: what was played, when, for how long, and which part. */
object ListeningHistory {
    /** Sessions of the same episode this close together count as one sitting. */
    const val JOIN_GAP_MS = 2 * 60 * 1000L

    /** Joins back-to-back listens of the same episode. Result is oldest first. */
    fun sittings(stats: ListeningStats): List<HistorySitting> {
        val out = mutableListOf<HistorySitting>()
        var group = mutableListOf<Listen>()
        fun flush() {
            if (group.isNotEmpty()) out += sitting(group, stats)
            group = mutableListOf()
        }
        for (l in stats.listens.sortedBy { it.startedAt }) {
            val last = group.lastOrNull()
            if (last != null && (last.episodeId != l.episodeId || l.startedAt - end(last) > JOIN_GAP_MS)) flush()
            group += l
        }
        flush()
        return out
    }

    fun days(stats: ListeningStats, filter: HistoryFilter = HistoryFilter.ALL, query: String = ""): List<HistoryDay> {
        val q = query.trim()
        return sittings(stats).groupBy { it.start.epochDay }.entries
            .sortedByDescending { it.key }
            .mapNotNull { (day, all) ->
                val entries = all.groupBy { it.episodeId }.mapNotNull { (id, s) ->
                    val h = stats.histories[id] ?: return@mapNotNull null
                    if (!filter.matches(h)) return@mapNotNull null
                    if (q.isNotEmpty() && !h.title.contains(q, ignoreCase = true) && !h.podcastTitle.contains(q, ignoreCase = true)) {
                        return@mapNotNull null
                    }
                    HistoryEntry(h, s.sortedBy { it.startedAt }, h.finishedAt?.takeIf { LocalDates.epochDay(it, stats.zone) == day })
                }.sortedByDescending { it.lastAt }
                if (entries.isEmpty() && (filter != HistoryFilter.ALL || q.isNotEmpty())) return@mapNotNull null
                HistoryDay(
                    epochDay = day,
                    listenedMs = all.sumOf { it.listenedMs },
                    audioMs = all.sumOf { it.audioMs },
                    spans = all.map { s -> s.start.minuteOfDay to if (s.end.epochDay > day) 24 * 60 else max(s.end.minuteOfDay, s.start.minuteOfDay + 1) },
                    entries = entries,
                )
            }
    }

    private fun end(l: Listen) = l.startedAt + l.listenedMs

    private fun sitting(group: List<Listen>, stats: ListeningStats): HistorySitting {
        val first = group.first()
        val endedAt = group.maxOf { end(it) }
        fun <K> ranked(key: (Listen) -> K?): List<K> =
            group.groupBy(key).filterKeys { it != null }.mapValues { (_, l) -> l.sumOf { it.listenedMs } }
                .entries.sortedByDescending { it.value }.mapNotNull { it.key }
        return HistorySitting(
            episodeId = first.episodeId,
            startedAt = first.startedAt,
            endedAt = endedAt,
            start = first.start,
            end = LocalDates.stamp(endedAt, stats.zone),
            listenedMs = group.sumOf { it.listenedMs },
            audioMs = group.sumOf { it.audioMs },
            fromMs = first.fromMs,
            toMs = group.last().toMs,
            outputs = ranked { it.output }.filter { it != AudioOutput.UNKNOWN },
            devices = ranked { it.device },
        )
    }

    /** "7:05 am" style local time from a minute of the day. */
    fun clock(minuteOfDay: Int): String {
        val m = min(max(minuteOfDay, 0), 24 * 60 - 1)
        val h = m / 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$h12:${(m % 60).toString().padStart(2, '0')} ${if (h < 12) "am" else "pm"}"
    }
}
