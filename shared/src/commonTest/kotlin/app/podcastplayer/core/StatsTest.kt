package app.podcastplayer.core

import app.podcastplayer.core.export.EpisodePage
import app.podcastplayer.core.export.ExportBuilder
import app.podcastplayer.core.export.ExportFile
import app.podcastplayer.core.export.ExportInput
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.export.ExportPages
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.export.LibraryExport
import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType as T
import app.podcastplayer.core.playback.SessionBuilder
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.Recaps
import app.podcastplayer.core.stats.StatsCsv
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatsTest {
    private val min = 60_000L
    private val hour = 60 * min

    // 2026-03-02 is a Monday.
    private val monday = LocalDates.epochDay(CivilDate(2026, 3, 2))
    private fun at(day: Long, h: Int, m: Int = 0) = day * LocalDates.DAY_MS + h * hour + m * min

    private val infos = mapOf(
        1L to EpisodeInfo(1, 10, "Example Weekly", "Episode one", durationMs = 60 * min, guid = "g1", feedUrl = "https://example.com/a.xml"),
        2L to EpisodeInfo(2, 10, "Example Weekly", "Episode two", durationMs = 90 * min),
        3L to EpisodeInfo(3, 20, "Sample Talk", "Long chat", durationMs = 120 * min, favourite = true),
        4L to EpisodeInfo(4, 20, "Sample Talk", "Skipped one", durationMs = 30 * min),
    )

    private fun ev(id: Long, type: T, t: Long, pos: Long, to: Long? = null, speed: Float = 2f, out: AudioOutput = AudioOutput.BLUETOOTH) =
        PlaybackEvent(id, type, t, pos, to, speed, out)

    private fun sampleEvents(): List<PlaybackEvent> = listOf(
        // Monday 08:00: episode 1 at 2x for 30 minutes = the whole hour of audio, then completed.
        ev(1, T.PLAY, at(monday, 8), 0),
        ev(1, T.COMPLETED, at(monday, 8, 30), 60 * min),
        // Tuesday 18:00: episode 3, 20 minutes at 2x (40 min audio), a rewind and an ad skip.
        ev(3, T.PLAY, at(monday + 1, 18), 0, out = AudioOutput.CAR),
        ev(3, T.SKIP_BACK, at(monday + 1, 18, 10), 20 * min, 19 * min + 30_000, out = AudioOutput.CAR),
        ev(3, T.SKIP_AD, at(monday + 1, 18, 15), 29 * min + 30_000, 31 * min + 30_000, out = AudioOutput.CAR),
        ev(3, T.PAUSE, at(monday + 1, 18, 20), 41 * min + 30_000, out = AudioOutput.CAR),
        ev(3, T.CLIP_SAVED, at(monday + 1, 18, 21), 40 * min, out = AudioOutput.CAR),
        // Wednesday: episode 4 removed from Up Next without being played.
        ev(4, T.ADDED_TO_UP_NEXT, at(monday + 2, 7), 0),
        ev(4, T.REMOVED_FROM_UP_NEXT, at(monday + 2, 7, 5), 0),
        // Wednesday: episode 2, 10 minutes at 1.5x, then marked played part-way.
        ev(2, T.PLAY, at(monday + 2, 12), 0, speed = 1.5f, out = AudioOutput.PHONE_SPEAKER),
        ev(2, T.PAUSE, at(monday + 2, 12, 10), 15 * min, speed = 1.5f, out = AudioOutput.PHONE_SPEAKER),
        ev(2, T.MARKED_PLAYED, at(monday + 2, 12, 11), 15 * min),
    )

    private fun stats(now: Long = at(monday + 2, 20)) = ListeningStats(sampleEvents(), infos, ZoneOffsets.UTC, now)

    @Test fun civilDatesRoundTrip() {
        for (d in listOf(CivilDate(1970, 1, 1), CivilDate(2000, 2, 29), CivilDate(2026, 12, 31), CivilDate(1969, 12, 31))) {
            assertEquals(d, LocalDates.civil(LocalDates.epochDay(d)))
        }
        assertEquals(1, LocalDates.dayOfWeek(monday))
        assertEquals(4, LocalDates.dayOfWeek(0)) // 1970-01-01 was a Thursday
        val s = LocalDates.stamp(at(monday, 23, 30), ZoneOffsets.fixed(hour))
        assertEquals(monday + 1, s.epochDay)
        assertEquals(30, s.minuteOfDay)
    }

    @Test fun totalsCountTimeSpentAndAudio() {
        val r = stats().report(monday, monday + 2)
        // 30 + 20 + 10 minutes spent; 60 + 40 (the rewind and ad skip split the session) + 15 of audio.
        assertEquals(60 * min, r.totals.listenedMs, "listened")
        assertEquals(115 * min, r.totals.audioMs)
        assertEquals(r.totals.audioMs - r.totals.listenedMs, r.totals.savedBySpeedMs)
        assertEquals(1, r.totals.adsSkipped)
        assertEquals(2 * min, r.totals.adsSkippedMs)
        assertEquals(1, r.totals.clipsSaved)
        assertEquals(3, r.totals.daysListened)
        assertEquals(3, r.days.size)
    }

    @Test fun outcomes() {
        val h = stats().histories
        assertEquals(EpisodeOutcome.FINISHED, h.getValue(1).outcome)
        assertEquals(EpisodeOutcome.IN_PROGRESS, h.getValue(3).outcome)
        assertEquals(EpisodeOutcome.ABANDONED, h.getValue(2).outcome, "marked played after 15 of 90 minutes")
        assertEquals(EpisodeOutcome.DISMISSED, h.getValue(4).outcome)
        // A month later, the half-heard episode counts as dropped.
        val later = stats(now = at(monday + 40, 9)).histories
        assertEquals(EpisodeOutcome.ABANDONED, later.getValue(3).outcome)
        assertEquals(1, h.getValue(3).skipBacks)
        assertEquals(1, h.getValue(3).clips)
    }

    @Test fun breakdownsAndPodcasts() {
        val r = stats().report(monday, monday + 2)
        assertEquals(30 * min, r.byHour[8])
        assertEquals(20 * min, r.byOutput[AudioOutput.CAR])
        assertEquals(50 * min, r.bySpeed[2f])
        assertEquals(10 * min, r.bySpeed[1.5f])
        assertEquals(listOf("Example Weekly", "Sample Talk"), r.podcasts.map { it.title })
        val talk = r.podcasts.first { it.title == "Sample Talk" }
        assertEquals(1, talk.dismissed)
        assertEquals(1, talk.adsSkipped)
        assertEquals(3L, r.standouts.first().episodeId, "favourite with a clip and a rewind")
        assertEquals(listOf(1L), r.finished.map { it.episodeId })
        assertEquals(listOf(4L), r.dismissed.map { it.episodeId })
    }

    @Test fun streaks() {
        val s = stats().streaks()
        assertEquals(3, s.current)
        assertEquals(3, s.longest)
        // Nothing today yet still keeps yesterday's streak going; a gap breaks it.
        assertEquals(3, stats(now = at(monday + 3, 9)).streaks().current)
        assertEquals(0, stats(now = at(monday + 5, 9)).streaks().current)
    }

    @Test fun switchingEpisodesStartsANewSession() {
        val events = listOf(
            ev(1, T.PLAY, at(monday, 8), 0, speed = 1f),
            // The user picks another episode while playing: no pause for the first.
            ev(2, T.PLAY, at(monday, 8, 10), 0, speed = 1f),
            ev(2, T.PAUSE, at(monday, 8, 20), 10 * min, speed = 1f),
        )
        val sessions = SessionBuilder.build(events)
        assertEquals(2, sessions.size)
        assertEquals(10 * min, sessions[0].endPositionMs, "estimated from time, not the next episode's position")
        // A log that stops abruptly is capped rather than counted as days of listening.
        val abrupt = SessionBuilder.build(listOf(ev(1, T.PLAY, at(monday, 8), 0, speed = 1f), ev(2, T.PLAY, at(monday + 2, 8), 0, speed = 1f)))
        assertEquals(SessionBuilder.MAX_ESTIMATE_MS, abrupt[0].endPositionMs)
    }

    @Test fun recapAndCsv() {
        val st = stats()
        val recap = Recaps.of(st, 2026)
        assertEquals(60 * min, recap.totals.listenedMs)
        assertEquals(60 * min, recap.months[2]) // March
        assertEquals(3, recap.busiestMonth)
        val md = Recaps.markdown(recap)
        assertTrue("# 2026 in podcasts" in md)
        assertTrue("Example Weekly" in md)
        val csv = StatsCsv.sessions(st)
        assertEquals(6, csv.trim().lines().size, csv) // header + 5 sessions (episode 3 split at the rewind and the ad skip)
        assertTrue(csv.lines()[1].startsWith("2026-03-02,08:00,Example Weekly,Episode one,0:00,"), csv.lines()[1])
        assertEquals("\"a, \"\"b\"\"\"", StatsCsv.quote("a, \"b\""))
        assertEquals("30.0", StatsCsv.minutes(30 * min))
    }

    @Test fun text() {
        assertEquals("2×", StatsText.speed(2f))
        assertEquals("1.5×", StatsText.speed(1.5f))
        assertEquals("1.25×", StatsText.speed(1.25f))
        assertEquals("1h 05m", StatsText.duration(65 * min))
        assertEquals("12.5 h", StatsText.hours(12 * hour + 30 * min))
    }

    @Test fun showNotesToMarkdown() {
        val html = "<p>Hello &amp; <b>welcome</b>.<br>Second line</p><ul><li>One <a href=\"https://example.com/x\">link</a></li><li>Two</li></ul>"
        assertEquals("Hello & **welcome**.\nSecond line\n\n- One [link](https://example.com/x)\n- Two", HtmlText.toMarkdown(html))
        assertEquals("Just text", HtmlText.toMarkdown("Just text"))
        assertEquals("See https://example.com", HtmlText.toMarkdown("See <a href='https://example.com'>https://example.com</a>"))
    }

    @Test fun episodePage() {
        val st = stats()
        val page = EpisodePage(
            info = infos.getValue(3),
            link = "https://example.com/ep3",
            showNotesHtml = "<p>Notes here</p>",
            transcript = listOf(TranscriptSegment(0, 4000, "Hi there.", "Host"), TranscriptSegment(4000, 8000, "Welcome.", "Host")),
            transcriptSource = "on-device",
            history = st.histories.getValue(3),
        )
        val md = ExportPages.episode(page, ZoneOffsets.UTC)
        assertTrue(md.startsWith("# Long chat\n\n**Sample Talk** · 2h · ★ Favourite"), md)
        assertTrue("In progress, got to 41:30 (34%)" in md, md)
        assertTrue("## Show notes\n\nNotes here" in md)
        assertTrue("**[0:00]** Host: Hi there.\n\n**[0:04]** Welcome." in md, md)
        val taken = mutableSetOf<String>()
        val p1 = ExportPages.episodePath(infos.getValue(1).copy(title = "Why? A/B: test"), ZoneOffsets.UTC, taken)
        val p2 = ExportPages.episodePath(infos.getValue(1).copy(title = "Why? A/B: test"), ZoneOffsets.UTC, taken)
        assertEquals("episodes/Example Weekly/Why A B test.md", p1)
        assertEquals("episodes/Example Weekly/Why A B test (2).md", p2)
        assertEquals("Example%20Weekly/a%28b%29.md", ExportPages.linkPath("Example Weekly/a(b).md"))
    }

    @Test fun manifestOnlyWritesChanges() {
        fun hashes(files: Map<String, String>) = files.mapValues { ExportManifest.hash(it.value) }
        val first = hashes(mapOf("a.md" to "one", "b.md" to "two"))
        val m0 = ExportManifest()
        assertEquals(first, first.filter { (path, h) -> m0.changed(path, h) })
        val m1 = m0.after(first)
        val second = hashes(mapOf("a.md" to "one", "c.md" to "three"))
        assertEquals(setOf("c.md"), second.filter { (path, h) -> m1.changed(path, h) }.keys)
        assertEquals(listOf("b.md"), m1.gone(second.keys))
        assertEquals(second, m1.after(second, m1.gone(second.keys)).files)
        assertEquals(m1, ExportManifest.parse(m1.toJson()))
        assertTrue(ExportManifest.hash("one") != ExportManifest.hash("two"))
    }

    @Test fun exportLoadsAPageOnlyWhenItIsWritten() {
        val now = at(monday + 2, 20)
        val loaded = mutableListOf<Long>()
        val files = ExportBuilder.files(
            ExportInput(
                stats = stats(now), events = sampleEvents(), infos = infos,
                pages = listOf(1L, 2L).map { EpisodePage(infos.getValue(it)) },
                complete = { p -> loaded += p.info.id; p.copy(transcript = listOf(TranscriptSegment(0, 1000, "Words of ${p.info.id}"))) },
                clips = emptyList(), opml = "",
                library = LibraryExport(exportedAtMillis = now, podcasts = emptyList(), episodes = emptyList()),
                zone = ZoneOffsets.UTC, nowMillis = now, appVersion = "1",
            )
        )
        val pages = files.keys.filter { it.startsWith("episodes/") && it != "episodes/index.md" }
        assertEquals(listOf("episodes/Example Weekly/Episode one.md", "episodes/Example Weekly/Episode two.md"), pages)
        val index = files.getValue("episodes/index.md").now()
        assertTrue("(Example%20Weekly/Episode%20one.md)" in index, index)
        assertTrue(loaded.isEmpty())
        assertTrue("Words of 2" in files.getValue(pages.last()).now())
        assertEquals(listOf(2L), loaded)
    }

    /** The text of a file that doesn't really wait for anything. */
    private fun ExportFile.now(): String {
        var out: Result<String>? = null
        suspend { text() }.startCoroutine(Continuation(EmptyCoroutineContext) { out = it })
        return out!!.getOrThrow()
    }

    @Test fun queueingOrStarringAnotherEpisodeDoesNotEndTheSession() {
        val events = listOf(
            ev(1, T.PLAY, at(monday, 8), 0),
            // Added by hand or by a feed refresh while episode 1 keeps playing.
            ev(2, T.ADDED_TO_UP_NEXT, at(monday, 8, 5), 0, speed = 1f),
            ev(3, T.FAVOURITED, at(monday, 8, 6), 0, speed = 1f),
            ev(4, T.EXPIRED, at(monday, 8, 7), 0, speed = 1f),
            ev(1, T.PAUSE, at(monday, 8, 20), 40 * min),
        )
        val s = SessionBuilder.build(events).single()
        assertEquals(20 * min, s.wallClockMs)
        assertEquals(40 * min, s.endPositionMs)
        assertEquals(20 * min, ListeningStats(events, infos, ZoneOffsets.UTC, at(monday, 20)).report(monday, monday).totals.listenedMs)
    }

    @Test fun anotherEpisodesPlayerEventStillEndsTheSession() {
        val sessions = SessionBuilder.build(listOf(
            ev(1, T.PLAY, at(monday, 8), 0),
            ev(2, T.SPEED_CHANGE, at(monday, 8, 10), 0),
            ev(2, T.PLAY, at(monday, 8, 10), 0),
            ev(2, T.PAUSE, at(monday, 8, 15), 10 * min),
        ))
        assertEquals(listOf(1L to 10 * min, 2L to 5 * min), sessions.map { it.episodeId to it.wallClockMs })
    }

    @Test fun automaticallySkippedAdsAreNotCountedAsHeard() {
        val sessions = SessionBuilder.build(listOf(
            ev(1, T.PLAY, at(monday, 8), 0),
            ev(1, T.AD_AUTO_SKIPPED, at(monday, 8, 5), 10 * min, 12 * min),
            ev(1, T.PAUSE, at(monday, 8, 10), 22 * min),
        ))
        assertEquals(listOf(0L to 10 * min, 12 * min to 22 * min), sessions.map { it.startPositionMs to it.endPositionMs })
    }
}
