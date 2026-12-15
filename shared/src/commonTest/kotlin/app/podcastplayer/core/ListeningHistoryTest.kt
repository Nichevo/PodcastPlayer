package app.podcastplayer.core

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType as T
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.HistoryFilter
import app.podcastplayer.core.stats.ListeningHistory
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningHistoryTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val day = LocalDates.epochDay(CivilDate(2026, 3, 2))
    private fun at(d: Long, h: Int, m: Int = 0) = d * LocalDates.DAY_MS + h * hour + m * min

    private val infos = mapOf(
        1L to EpisodeInfo(1, 10, "Example Weekly", "The chip story", durationMs = 60 * min),
        2L to EpisodeInfo(2, 20, "Sample Talk", "A long siege", durationMs = 60 * min, favourite = true),
    )

    private fun ev(id: Long, type: T, t: Long, pos: Long, to: Long? = null, out: AudioOutput = AudioOutput.CAR) =
        PlaybackEvent(id, type, t, pos, to, 2f, out)

    private val events = listOf(
        // Day 1, 08:00: episode 1, with a skip that splits the session in two; one sitting.
        ev(1, T.PLAY, at(day, 8), 0),
        ev(1, T.SKIP_FORWARD, at(day, 8, 5), 10 * min, 11 * min),
        ev(1, T.PAUSE, at(day, 8, 10), 21 * min),
        // Day 1, 12:40: episode 1 again through earbuds, to the end.
        ev(1, T.PLAY, at(day, 12, 40), 21 * min, out = AudioOutput.BLUETOOTH),
        ev(1, T.COMPLETED, at(day, 13, 0), 60 * min, out = AudioOutput.BLUETOOTH),
        // Day 2, 18:00: episode 2 part-way.
        ev(2, T.PLAY, at(day + 1, 18), 0),
        ev(2, T.PAUSE, at(day + 1, 18, 15), 30 * min),
    )

    private val stats = ListeningStats(events, infos, ZoneOffsets.UTC, at(day + 1, 20))

    @Test fun joinsSplitSessionsIntoSittings() {
        val s = ListeningHistory.sittings(stats)
        assertEquals(3, s.size)
        val first = s[0]
        assertEquals(at(day, 8), first.startedAt)
        assertEquals(at(day, 8, 10), first.endedAt)
        assertEquals(0L, first.fromMs)
        assertEquals(21 * min, first.toMs)
        assertEquals(10 * min, first.listenedMs)
        assertEquals(listOf(AudioOutput.CAR), first.outputs)
    }

    @Test fun groupsByDayNewestFirst() {
        val days = ListeningHistory.days(stats)
        assertEquals(listOf(day + 1, day), days.map { it.epochDay })
        val d1 = days[1]
        assertEquals(1, d1.entries.size)
        val e = d1.entries.single()
        assertEquals(2, e.sittings.size)
        assertEquals(at(day, 13), e.finishedAt)
        assertEquals(listOf(8 * 60 to 8 * 60 + 10, 12 * 60 + 40 to 12 * 60 + 59), d1.spans)
        // 39 minutes of audio at 2x after the morning's 10 minutes.
        assertEquals(10 * min + 39 * min / 2, d1.listenedMs)
        assertNull(days[0].entries.single().finishedAt)
    }

    @Test fun filtersAndSearch() {
        assertEquals(listOf(day), ListeningHistory.days(stats, HistoryFilter.FINISHED).map { it.epochDay })
        assertEquals(listOf(day + 1), ListeningHistory.days(stats, HistoryFilter.PART_WAY).map { it.epochDay })
        assertEquals(listOf(day + 1), ListeningHistory.days(stats, HistoryFilter.FAVOURITES).map { it.epochDay })
        assertEquals(listOf(day), ListeningHistory.days(stats, query = "chip").map { it.epochDay })
        assertEquals(listOf(day + 1), ListeningHistory.days(stats, query = "sample").map { it.epochDay })
    }

    @Test fun clockText() {
        assertEquals("12:05 am", ListeningHistory.clock(5))
        assertEquals("7:35 am", ListeningHistory.clock(7 * 60 + 35))
        assertEquals("12:58 pm", ListeningHistory.clock(12 * 60 + 58))
        assertEquals("6:10 pm", ListeningHistory.clock(18 * 60 + 10))
    }
}
