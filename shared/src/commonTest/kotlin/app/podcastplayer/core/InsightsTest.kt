package app.podcastplayer.core

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType as T
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningInsights
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.MilestoneKind
import app.podcastplayer.core.stats.PeriodKind
import app.podcastplayer.core.stats.Periods
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InsightsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private fun day(y: Int, m: Int, d: Int) = LocalDates.epochDay(CivilDate(y, m, d))
    private fun at(day: Long, h: Int, m: Int = 0) = day * LocalDates.DAY_MS + h * hour + m * min

    private fun ev(id: Long, type: T, t: Long, pos: Long, speed: Float = 2f, out: AudioOutput = AudioOutput.CAR) =
        PlaybackEvent(id, type, t, pos, null, speed, out)

    /** One stretch of listening: play at [start] for [minutes] of wall time at 2x. */
    private fun listen(id: Long, start: Long, minutes: Int, out: AudioOutput = AudioOutput.CAR) = listOf(
        ev(id, T.PLAY, start, 0, out = out),
        ev(id, T.PAUSE, start + minutes * min, 2 * minutes * min, out = out),
    )

    @Test
    fun periodsStepAndCompareLikeForLike() {
        val today = day(2026, 12, 15) // a Tuesday
        val month = Periods.of(PeriodKind.MONTH, 0, today)
        assertEquals(day(2026, 12, 1), month.fromDay)
        assertEquals(today, month.toDay)
        assertEquals("December 2026", month.label)
        val prev = Periods.previous(month, today)!!
        assertEquals(day(2026, 11, 1), prev.fromDay)
        assertEquals(day(2026, 11, 15), prev.toDay) // same 15 days, not the whole of November

        val jan = Periods.of(PeriodKind.MONTH, -11, today)
        assertEquals("January 2026", jan.label)
        assertEquals(day(2026, 1, 31), jan.toDay)
        assertEquals("December 2025", Periods.of(PeriodKind.MONTH, -12, today).label)

        val week = Periods.of(PeriodKind.WEEK, 0, today)
        assertEquals(day(2026, 12, 14), week.fromDay)
        assertEquals("This week", week.label)
        assertEquals("Last week", Periods.of(PeriodKind.WEEK, -1, today).label)
        assertEquals("30 Nov–6 Dec 2026", Periods.of(PeriodKind.WEEK, -2, today).label)

        val year = Periods.of(PeriodKind.YEAR, -1, today)
        assertEquals(day(2025, 12, 31), year.toDay)
        assertNull(Periods.previous(Periods.of(PeriodKind.ALL, 0, today), today))
    }

    private val infos = mapOf(
        1L to EpisodeInfo(1, 10, "Alpha Show", "A1", durationMs = 120 * min, publishedAt = at(day(2026, 1, 1), 0)),
        2L to EpisodeInfo(2, 20, "Beta Show", "B1", durationMs = 120 * min, publishedAt = at(day(2026, 6, 1), 0)),
        3L to EpisodeInfo(3, 20, "Beta Show", "B2", durationMs = 120 * min, publishedAt = at(day(2026, 6, 20), 0)),
    )

    @Test
    fun trendsSeeAShowTakingOver() {
        val today = day(2026, 6, 30)
        // March to May: Alpha every day for an hour. June: Beta most days, Alpha once.
        val events = buildList {
            for (d in day(2026, 3, 1)..day(2026, 5, 31)) addAll(listen(1, at(d, 8), 60))
            for (d in day(2026, 6, 1)..today) addAll(listen(if (d == day(2026, 6, 10)) 1 else 2, at(d, 8), 60))
        }
        val insights = ListeningInsights(ListeningStats(events, infos, ZoneOffsets.UTC, at(today, 23)))
        val t = insights.trends(today)
        assertEquals("Beta Show", t.rising.single().title)
        assertEquals(1, t.rising.single().recentRank)
        assertNull(t.rising.single().earlierRank)
        assertEquals("Alpha Show", t.fading.single().title)
        assertEquals(6, t.fading.single().history.size)

        val share = insights.shareOverTime(day(2026, 3, 1), today)
        assertEquals(listOf("Mar", "Apr", "May", "Jun"), share.buckets.map { it.label })
        assertEquals(listOf("Alpha Show", "Beta Show"), share.series.map { it.title })
        assertEquals(1f, share.shares[0][0])
        assertTrue(share.shares[3][1] > 0.9f)

        val months = insights.monthsEnding(today, 12)
        assertEquals(12, months.size)
        assertEquals(31 * hour, months.first { it.month == 3 }.listenedMs)
        assertEquals(0L, months.first().listenedMs)
    }

    @Test
    fun rhythmFindsTheBusyMorningWindow() {
        val mon = day(2026, 3, 2)
        val events = buildList {
            for (w in 0 until 4) for (d in 0 until 5) addAll(listen(1, at(mon + w * 7 + d, 7, 10), 90))
            addAll(listen(2, at(mon + 5, 20), 30, AudioOutput.PHONE_SPEAKER))
        }
        val insights = ListeningInsights(ListeningStats(events, infos, ZoneOffsets.UTC, at(mon + 27, 23)))
        val r = insights.rhythm(mon, mon + 27)
        assertEquals(7, r.peakHour)
        assertEquals(7, r.peakWindowStart)
        assertEquals(listOf(0, 1, 2, 3, 4), r.peakWindowDays)
        assertEquals(AudioOutput.CAR, r.peakWindowOutput)
        assertTrue(r.weekdayPerDayMs > r.weekendPerDayMs)
        assertEquals(90 * min, r.weekdayMedianSittingMs)
        assertEquals(20 * 90 * min, r.grid.take(5).sumOf { it.sum() })
    }

    @Test
    fun habitsAndMilestones() {
        val d = day(2026, 6, 20)
        val events = buildList {
            // Episode 3 published on the 20th, queued at 07:00 and started at 08:00 the same day.
            add(ev(3, T.ADDED_TO_UP_NEXT, at(d, 7), 0))
            // Two episodes back to back (one minute apart): one sitting of 70 minutes.
            addAll(listen(3, at(d, 8), 40))
            addAll(listen(2, at(d, 8, 41), 30))
            add(ev(2, T.COMPLETED, at(d, 9, 11), 120 * min))
            // Episode 1 (published in January) the next day: 20 minutes.
            addAll(listen(1, at(d + 1, 18), 20))
        }
        val insights = ListeningInsights(ListeningStats(events, infos, ZoneOffsets.UTC, at(d + 1, 23)))
        assertEquals(2, insights.sittings.size)
        assertEquals(70 * min, insights.sittings[0].listenedMs)
        assertEquals(listOf(3L, 2L), insights.sittings[0].episodeIds)

        val h = insights.habits(d, d + 1)
        assertEquals(listOf(1, 0, 1, 1), h.freshness)
        assertEquals(listOf(0, 0, 1, 0, 0, 1, 0), h.sittingLengths)
        assertEquals(hour, h.medianUpNextWaitMs)
        assertEquals(1, h.finished)
        assertNotNull(h.speedOverTime.first())

        val m = insights.milestones
        assertEquals(70 * min, m.first { it.kind == MilestoneKind.LONGEST_SITTING }.value)
        assertEquals(2, m.first { it.kind == MilestoneKind.LONGEST_SITTING }.episodes)
        assertEquals(d, m.first { it.kind == MilestoneKind.BIGGEST_DAY }.epochDay)
        assertEquals(d, m.first { it.kind == MilestoneKind.FIRST_LISTEN }.epochDay)
        assertTrue(m.none { it.kind == MilestoneKind.HOURS })
    }
}
