package app.podcastplayer.core.stats

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.ListeningSession
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.playback.SessionBuilder
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.LocalStamp
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the stats need to know about an episode. Episodes of removed podcasts may be missing. */
data class EpisodeInfo(
    val id: Long,
    val podcastId: Long?,
    val podcastTitle: String,
    val title: String,
    val durationMs: Long? = null,
    val publishedAt: Long = 0,
    val played: Boolean = false,
    val favourite: Boolean = false,
    val guid: String = "",
    val feedUrl: String = "",
)

/** How an episode turned out, judged from its whole history. */
enum class EpisodeOutcome {
    /** Played to the end (or marked played after hearing nearly all of it). */
    FINISHED,
    /** Started and listened to recently. */
    IN_PROGRESS,
    /** Started, then dropped: marked played or removed part-way, or not touched for [ListeningStats.ABANDON_AFTER_DAYS]. */
    ABANDONED,
    /** Never really started, then removed from Up Next, expired, or marked played. */
    DISMISSED,
    /** Only queued or added so far. */
    UNTOUCHED,
}

/** One listening session with the time actually spent and the audio covered. */
data class Listen(
    val episodeId: Long,
    val startedAt: Long,
    val start: LocalStamp,
    /** Time spent listening. */
    val listenedMs: Long,
    /** Audio covered; more than [listenedMs] when sped up or skipping silence. */
    val audioMs: Long,
    val fromMs: Long,
    val toMs: Long,
    val speed: Float,
    val output: AudioOutput,
    /** The output device's name, when it was recorded. */
    val device: String? = null,
) {
    val savedMs: Long get() = max(0, audioMs - listenedMs)
}

/** Everything known about one episode, all time. */
data class EpisodeHistory(
    val episodeId: Long,
    val info: EpisodeInfo?,
    val listenedMs: Long,
    val audioMs: Long,
    val furthestMs: Long,
    val firstListenedAt: Long?,
    val lastListenedAt: Long?,
    val finishedAt: Long?,
    /** When it was removed, expired or marked played, whichever came last. */
    val droppedAt: Long?,
    val outcome: EpisodeOutcome,
    val skipBacks: Int,
    val transcriptSeeks: Int,
    val clips: Int,
    val adsSkipped: Int,
    val sessions: Int,
) {
    val title: String get() = info?.title ?: "Removed episode"
    val podcastTitle: String get() = info?.podcastTitle ?: "Removed podcast"

    /** How far through it got, 0..1, when the length is known. */
    val fractionHeard: Float? get() = info?.durationMs?.takeIf { it > 0 }?.let { (furthestMs.toFloat() / it).coerceIn(0f, 1f) }

    /** A rough "this caught my attention" score: favourites, clips, going back to re-hear, transcript use. */
    val interest: Int get() = (if (info?.favourite == true) 5 else 0) + clips * 3 + skipBacks + transcriptSeeks * 2
}

data class Totals(
    val listenedMs: Long = 0,
    val audioMs: Long = 0,
    /** Audio skipped over by ad skipping. */
    val adsSkippedMs: Long = 0,
    val adsSkipped: Int = 0,
    /** Audio skipped by intro and outro trims. */
    val trimmedMs: Long = 0,
    /** Audio jumped over with skip forward or forward seeks. */
    val skippedForwardMs: Long = 0,
    val sessions: Int = 0,
    val episodesStarted: Int = 0,
    val episodesFinished: Int = 0,
    val episodesAbandoned: Int = 0,
    val episodesDismissed: Int = 0,
    val clipsSaved: Int = 0,
    val favourited: Int = 0,
    val daysListened: Int = 0,
) {
    /** Time saved by speed and skip silence. */
    val savedBySpeedMs: Long get() = max(0, audioMs - listenedMs)

    /** Average speed, weighted by time spent. */
    val averageSpeed: Float get() = if (listenedMs > 0) audioMs.toFloat() / listenedMs else 1f
}

data class DayTotal(val epochDay: Long, val listenedMs: Long, val audioMs: Long)

data class PodcastStats(
    val podcastId: Long?,
    val title: String,
    val listenedMs: Long,
    val audioMs: Long,
    val episodesHeard: Int,
    val finished: Int,
    val abandoned: Int,
    val dismissed: Int,
    val adsSkipped: Int,
) {
    val averageSpeed: Float get() = if (listenedMs > 0) audioMs.toFloat() / listenedMs else 1f
}

/** Listening through one output device (a particular Bluetooth device, wired headphones, the speaker). */
data class DeviceStats(
    val output: AudioOutput,
    /** The device's own name; null for listening logged before device names were recorded. */
    val device: String?,
    val listenedMs: Long,
    val audioMs: Long,
    val sessions: Int,
    val episodes: Int,
    val days: Int,
    val lastUsedAt: Long,
) {
    val averageSpeed: Float get() = if (listenedMs > 0) audioMs.toFloat() / listenedMs else 1f
}

data class Streaks(
    /** Days in a row up to today (or yesterday, if nothing yet today). */
    val current: Int,
    val longest: Int,
    val longestEndDay: Long?,
)

/** An episode's activity within the report's range, with its all-time history. */
data class EpisodeInRange(val history: EpisodeHistory, val listenedMs: Long, val audioMs: Long)

data class StatsReport(
    val fromDay: Long,
    val toDay: Long,
    val totals: Totals,
    /** One entry per day from [fromDay] to [toDay], zeros included. */
    val days: List<DayTotal>,
    /** Time spent by local hour of day, 0..23. */
    val byHour: List<Long>,
    /** Time spent by day of week, Monday first. */
    val byWeekday: List<Long>,
    val byOutput: Map<AudioOutput, Long>,
    /** Time spent through each output device, most used first. */
    val byDevice: List<DeviceStats>,
    /** Time spent at each speed (rounded to 0.05). */
    val bySpeed: Map<Float, Long>,
    val podcasts: List<PodcastStats>,
    /** Episodes heard in the range, most listened first. */
    val episodes: List<EpisodeInRange>,
    val finished: List<EpisodeHistory>,
    val abandoned: List<EpisodeHistory>,
    val dismissed: List<EpisodeHistory>,
    /** Episodes that held attention most: favourites, clips, re-listens, transcript use. */
    val standouts: List<EpisodeHistory>,
    val streaks: Streaks,
) {
    val isEmpty: Boolean get() = totals.listenedMs == 0L && totals.episodesDismissed == 0
}

/** All the listening history, ready to be cut into reports for any date range. */
class ListeningStats(
    events: List<PlaybackEvent>,
    episodes: Map<Long, EpisodeInfo>,
    val zone: ZoneOffsets,
    val nowMillis: Long,
) {
    internal val events = events.sortedBy { it.atMillis }

    val listens: List<Listen> = SessionBuilder.build(this.events).mapNotNull { toListen(it) }

    val histories: Map<Long, EpisodeHistory> = buildHistories(episodes)

    /** Time spent per local day, all time. */
    val allDays: Map<Long, Long> = listens.groupBy { it.start.epochDay }.mapValues { (_, l) -> l.sumOf { it.listenedMs } }

    val today: Long get() = LocalDates.epochDay(nowMillis, zone)

    val firstDay: Long? get() = listOfNotNull(listens.firstOrNull()?.start?.epochDay, events.firstOrNull()?.let { LocalDates.epochDay(it.atMillis, zone) }).minOrNull()

    private fun toListen(s: ListeningSession): Listen? {
        val wall = s.wallClockMs
        if (wall <= 0) return null
        val speed = if (s.speed > 0f) s.speed else 1f
        // Audio covered, bounded by what is possible in the time (skip silence can add up to about half again).
        val audio = (s.endPositionMs - s.startPositionMs).coerceIn(0, (wall * speed * 1.5f).toLong())
        val listened = min(wall, (audio / speed).toLong())
        if (listened <= 0) return null
        return Listen(
            episodeId = s.episodeId,
            startedAt = s.startedAtMillis,
            start = LocalDates.stamp(s.startedAtMillis, zone),
            listenedMs = listened,
            audioMs = audio,
            fromMs = s.startPositionMs,
            toMs = s.startPositionMs + audio,
            speed = speed,
            output = s.output,
            device = s.device?.takeIf { it.isNotBlank() },
        )
    }

    private fun buildHistories(infos: Map<Long, EpisodeInfo>): Map<Long, EpisodeHistory> {
        val listensBy = listens.groupBy { it.episodeId }
        val eventsBy = events.groupBy { it.episodeId }
        val ids = listensBy.keys + eventsBy.keys
        return ids.associateWith { id ->
            val ls = listensBy[id].orEmpty()
            val es = eventsBy[id].orEmpty()
            val info = infos[id]
            val audio = ls.sumOf { it.audioMs }
            val furthest = max(ls.maxOfOrNull { it.toMs } ?: 0, es.filter { it.type == PlaybackEventType.COMPLETED }.maxOfOrNull { it.positionMs } ?: 0)
            val duration = info?.durationMs?.takeIf { it > 0 }
            var markedPlayed: Long? = null
            var completedAt: Long? = null
            var droppedAt: Long? = null
            for (e in es) {
                when (e.type) {
                    PlaybackEventType.COMPLETED -> completedAt = e.atMillis
                    PlaybackEventType.MARKED_PLAYED -> { markedPlayed = e.atMillis; droppedAt = e.atMillis }
                    PlaybackEventType.MARKED_UNPLAYED -> { markedPlayed = null; completedAt = null }
                    PlaybackEventType.REMOVED_FROM_UP_NEXT, PlaybackEventType.EXPIRED -> droppedAt = e.atMillis
                    // Starting it again after removing it means it wasn't dropped.
                    PlaybackEventType.PLAY -> droppedAt = null
                    else -> {}
                }
            }
            val nearlyAll = duration != null && furthest >= duration * FINISHED_FRACTION
            val heard = audio >= STARTED_MS
            val lastListen = ls.maxOfOrNull { it.startedAt + it.listenedMs }
            val finishedAt = completedAt ?: markedPlayed?.takeIf { nearlyAll } ?: if (nearlyAll) lastListen else null
            val outcome = when {
                finishedAt != null -> EpisodeOutcome.FINISHED
                !heard && droppedAt != null -> EpisodeOutcome.DISMISSED
                !heard -> EpisodeOutcome.UNTOUCHED
                droppedAt != null -> EpisodeOutcome.ABANDONED
                lastListen != null && nowMillis - lastListen > ABANDON_AFTER_DAYS * LocalDates.DAY_MS -> EpisodeOutcome.ABANDONED
                else -> EpisodeOutcome.IN_PROGRESS
            }
            EpisodeHistory(
                episodeId = id,
                info = info,
                listenedMs = ls.sumOf { it.listenedMs },
                audioMs = audio,
                furthestMs = furthest,
                firstListenedAt = ls.minOfOrNull { it.startedAt },
                lastListenedAt = lastListen,
                finishedAt = finishedAt,
                droppedAt = when (outcome) {
                    EpisodeOutcome.ABANDONED -> droppedAt ?: lastListen
                    EpisodeOutcome.DISMISSED -> droppedAt
                    else -> null
                },
                outcome = outcome,
                skipBacks = es.count { it.type == PlaybackEventType.SKIP_BACK },
                transcriptSeeks = es.count { it.type == PlaybackEventType.TRANSCRIPT_SEEK },
                clips = es.count { it.type == PlaybackEventType.CLIP_SAVED },
                adsSkipped = adSkips(es),
                sessions = ls.size,
            )
        }
    }

    /** A report for local days [fromDay, toDay] inclusive. Null bounds mean all time / today. */
    fun report(fromDay: Long? = null, toDay: Long? = null): StatsReport {
        val to = toDay ?: today
        val from = fromDay ?: firstDay ?: to
        val fromMs = LocalDates.startOfDayMillis(from, zone)
        val toMs = LocalDates.startOfDayMillis(to + 1, zone)
        fun inRange(t: Long?) = t != null && t >= fromMs && t < toMs

        val ls = listens.filter { it.start.epochDay in from..to }
        val es = events.filter { inRange(it.atMillis) }
        val byEpisode = ls.groupBy { it.episodeId }

        val finished = histories.values.filter { it.outcome == EpisodeOutcome.FINISHED && inRange(it.finishedAt) }
            .sortedByDescending { it.finishedAt }
        val abandoned = histories.values.filter { it.outcome == EpisodeOutcome.ABANDONED && inRange(it.droppedAt) }
            .sortedByDescending { it.droppedAt }
        val dismissed = histories.values.filter { it.outcome == EpisodeOutcome.DISMISSED && inRange(it.droppedAt) }
            .sortedByDescending { it.droppedAt }

        val dayMap = ls.groupBy { it.start.epochDay }
        val days = (from..to).map { d ->
            val l = dayMap[d].orEmpty()
            DayTotal(d, l.sumOf { it.listenedMs }, l.sumOf { it.audioMs })
        }

        val totals = Totals(
            listenedMs = ls.sumOf { it.listenedMs },
            audioMs = ls.sumOf { it.audioMs },
            adsSkippedMs = es.filter { it.type in adTypes }.sumOf { jump(it) } -
                es.filter { it.type == PlaybackEventType.AD_SKIP_UNDONE }.sumOf { (it.positionMs - (it.toPositionMs ?: it.positionMs)).coerceAtLeast(0) },
            adsSkipped = adSkips(es),
            trimmedMs = es.filter { it.type == PlaybackEventType.SKIP_INTRO || it.type == PlaybackEventType.SKIP_OUTRO }.sumOf { jump(it) },
            skippedForwardMs = es.filter { it.type == PlaybackEventType.SKIP_FORWARD || it.type == PlaybackEventType.SEEK }.sumOf { jump(it) },
            sessions = ls.size,
            episodesStarted = histories.values.count { inRange(it.firstListenedAt) && it.audioMs >= STARTED_MS },
            episodesFinished = finished.size,
            episodesAbandoned = abandoned.size,
            episodesDismissed = dismissed.size,
            clipsSaved = es.count { it.type == PlaybackEventType.CLIP_SAVED },
            favourited = es.count { it.type == PlaybackEventType.FAVOURITED } - es.count { it.type == PlaybackEventType.UNFAVOURITED },
            daysListened = days.count { it.listenedMs >= MIN_DAY_MS },
        )

        val byHour = MutableList(24) { 0L }
        val byWeekday = MutableList(7) { 0L }
        val byOutput = mutableMapOf<AudioOutput, Long>()
        val bySpeed = mutableMapOf<Float, Long>()
        for (l in ls) {
            byHour[l.start.hour] += l.listenedMs
            byWeekday[l.start.dayOfWeek - 1] += l.listenedMs
            byOutput[l.output] = (byOutput[l.output] ?: 0) + l.listenedMs
            val s = (l.speed * 20).roundToInt() / 20f
            bySpeed[s] = (bySpeed[s] ?: 0) + l.listenedMs
        }

        val byDevice = ls.groupBy { it.output to it.device }.map { (key, l) ->
            DeviceStats(
                output = key.first,
                device = key.second,
                listenedMs = l.sumOf { it.listenedMs },
                audioMs = l.sumOf { it.audioMs },
                sessions = l.size,
                episodes = l.map { it.episodeId }.distinct().size,
                days = l.map { it.start.epochDay }.distinct().size,
                lastUsedAt = l.maxOf { it.startedAt + it.listenedMs },
            )
        }.sortedByDescending { it.listenedMs }

        val episodesInRange = byEpisode.map { (id, l) ->
            EpisodeInRange(histories.getValue(id), l.sumOf { it.listenedMs }, l.sumOf { it.audioMs })
        }.sortedByDescending { it.listenedMs }

        val adsByEpisode = es.groupBy { it.episodeId }.mapValues { (_, e) -> adSkips(e) }
        val podcastKeys = (episodesInRange.map { it.history } + finished + abandoned + dismissed).distinctBy { it.episodeId }
        val podcasts = podcastKeys.groupBy { it.info?.podcastId to it.podcastTitle }.map { (key, hs) ->
            val ids = hs.map { it.episodeId }.toSet()
            val heard = episodesInRange.filter { it.history.episodeId in ids }
            PodcastStats(
                podcastId = key.first,
                title = key.second,
                listenedMs = heard.sumOf { it.listenedMs },
                audioMs = heard.sumOf { it.audioMs },
                episodesHeard = heard.size,
                finished = finished.count { it.episodeId in ids },
                abandoned = abandoned.count { it.episodeId in ids },
                dismissed = dismissed.count { it.episodeId in ids },
                adsSkipped = ids.sumOf { adsByEpisode[it] ?: 0 },
            )
        }.sortedWith(compareByDescending<PodcastStats> { it.listenedMs }.thenByDescending { it.finished })

        val standouts = episodesInRange.map { it.history }.filter { it.interest > 0 }
            .sortedWith(compareByDescending<EpisodeHistory> { it.interest }.thenByDescending { it.listenedMs })
            .take(STANDOUTS)

        return StatsReport(
            fromDay = from,
            toDay = to,
            totals = totals,
            days = days,
            byHour = byHour,
            byWeekday = byWeekday,
            byOutput = byOutput,
            byDevice = byDevice,
            bySpeed = bySpeed.toSortedMap(),
            podcasts = podcasts,
            episodes = episodesInRange,
            finished = finished,
            abandoned = abandoned,
            dismissed = dismissed,
            standouts = standouts,
            streaks = streaks(),
        )
    }

    /** Last [n] days including today. */
    fun lastDays(n: Int): StatsReport = report(today - (n - 1), today)

    fun year(year: Int): StatsReport {
        val start = LocalDates.epochDay(app.podcastplayer.core.util.CivilDate(year, 1, 1))
        val end = LocalDates.epochDay(app.podcastplayer.core.util.CivilDate(year, 12, 31))
        return report(start, min(end, max(start, today)))
    }

    /** Years with any listening, newest first. */
    val years: List<Int> get() = allDays.keys.map { LocalDates.civil(it).year }.distinct().sortedDescending()

    fun streaks(): Streaks {
        val active = allDays.filterValues { it >= MIN_DAY_MS }.keys.sorted()
        var longest = 0
        var longestEnd: Long? = null
        var run = 0
        var prev: Long? = null
        for (d in active) {
            run = if (prev != null && d == prev + 1) run + 1 else 1
            if (run > longest) { longest = run; longestEnd = d }
            prev = d
        }
        val set = active.toSet()
        var current = 0
        var d = if (today in set) today else today - 1
        while (d in set) { current++; d-- }
        return Streaks(current, longest, longestEnd)
    }

    private fun jump(e: PlaybackEvent): Long = ((e.toPositionMs ?: e.positionMs) - e.positionMs).coerceAtLeast(0)

    private fun adSkips(es: List<PlaybackEvent>): Int =
        (es.count { it.type in adTypes } - es.count { it.type == PlaybackEventType.AD_SKIP_UNDONE }).coerceAtLeast(0)

    companion object {
        /** Listening below this doesn't count as starting an episode. */
        const val STARTED_MS = 60_000L
        /** A day counts towards a streak with at least this much listening. */
        const val MIN_DAY_MS = 60_000L
        const val FINISHED_FRACTION = 0.95
        const val ABANDON_AFTER_DAYS = 21
        const val STANDOUTS = 10
        private val adTypes = setOf(PlaybackEventType.SKIP_AD, PlaybackEventType.AD_AUTO_SKIPPED)
    }
}
