package app.podcastplayer.pc

import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.pc.GpuPause
import app.podcastplayer.core.pc.PcJob
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncSnapshot
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.pc.player.LibraryData
import app.podcastplayer.pc.player.NewState
import app.podcastplayer.pc.player.NowPlaying
import app.podcastplayer.pc.player.StatsState
import app.podcastplayer.pc.player.SyncStatus
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Window Dock file, read back from disk and held against the dock's limits. All data is made up. */
class WindowDockTest {
    private val hour = 3_600_000L
    /** Wednesday 14 January 2026, 12:00 UTC. */
    private val noon = 1_768_392_000_000L
    private val dir: File = Files.createTempDirectory("dock").toFile()
    private val file = File(dir, "feeds/podcastplayer.json")

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun episode(n: Int, title: String = "Episode $n", ageHours: Long = 1) = SyncEpisode(
        key = "k$n", feedUrl = "https://example.org/feed", guid = "g$n", title = title, podcastTitle = "The Made-up Show",
        audioUrl = "https://example.org/$n.mp3?token=hidden", publishedAt = noon - ageHours * hour, durationMs = 2 * hour,
    )

    private fun busy(): DockState {
        val long = "A very long title 🎧 that goes on and on\nwell past what fits on a card 🎙️🎙️🎙️🎙️🎙️🎙️🎙️🎙️🎙️🎙️"
        val eps = (1..30).map { episode(it, if (it % 2 == 0) long else "🎧".repeat(30), ageHours = it * 2L - 1) }
        val listened = listOf(
            PlaybackEvent(1, PlaybackEventType.PLAY, noon - 2 * hour, 0),
            PlaybackEvent(1, PlaybackEventType.PAUSE, noon - hour, hour),
            PlaybackEvent(1, PlaybackEventType.PLAY, noon - 8 * 24 * hour, 0),
            PlaybackEvent(1, PlaybackEventType.PAUSE, noon - 8 * 24 * hour + hour / 2, hour / 2),
        )
        return DockState(
            now = NowPlaying(eps[0], playing = true, positionMs = hour, durationMs = 2 * hour, speed = 2f, error = "https://example.org/?token=hidden"),
            library = LibraryData(phone = SyncSnapshot(device = "phone", writtenAt = noon, defaultSpeed = 2f), episodes = eps.associateBy { it.key }, upNext = eps.map { it.key }),
            news = NewState(eps, checkedAt = noon, failed = 3),
            helper = HelperUi(
                config = HelperConfig(dropboxAppKey = "key-hidden", dropboxRefreshToken = "token-hidden"), modelInstalled = true, workingTitle = long, workingProgress = 0.42f,
                queue = eps.map { PcJob(key = it.key, feedUrl = it.feedUrl, guid = it.guid, title = it.title, podcastTitle = it.podcastTitle, audioUrl = it.audioUrl) }, problem = "token=hidden",
            ),
            sync = SyncStatus(error = "token=hidden"),
            stats = StatsState(ListeningStats(listened, mapOf(1L to EpisodeInfo(1, 1, "The Made-up Show", "Episode 1", 2 * hour)), ZoneOffsets { 0 }, noon), writtenAt = noon - hour),
            failedDownloads = setOf("k2", "k3"),
            chapter = long,
            nowMs = noon,
        )
    }

    private fun written(s: DockState, off: Set<String> = emptySet()): DockFeed {
        WindowDock(dir) { s }.update(off)
        assertTrue(file.length() < 100_000)
        assertEquals(listOf(file.name), file.parentFile.list()?.toList(), "no half-written file is left")
        val text = file.readText()
        assertFalse("hidden" in text || "https:" in text, "links and tokens stay out")
        assertFalse("null" in text)
        return WindowDock.JSON.decodeFromString(DockFeed.serializer(), text).also(::checkLimits)
    }

    private fun checkLimits(f: DockFeed) {
        assertEquals(ProcessHandle.current().pid(), f.pid)
        assertTrue(f.views.size in 1..8)
        assertEquals(f.views.size, f.views.map { it.id }.toSet().size)
        for (v in f.views) {
            assertTrue(v.name.length in 1..24)
            assertTrue(v.rows.size in 1..14, "${v.id} has ${v.rows.size} rows")
            for (r in v.rows) {
                assertTrue(r.label.length in 1..40 && '\n' !in r.label, r.label)
                assertFalse(r.label.contains(Regex("[\\uD800-\\uDBFF](?![\\uDC00-\\uDFFF])")), "half an emoji: ${r.label}")
                assertTrue((r.value ?: "x").length in 1..20, r.value)
                assertTrue(r.level in setOf(null, "ok", "warn", "bad", "up", "down"))
                assertTrue((r.share ?: 0.0) in 0.0..1.0)
            }
            v.graph?.let { assertTrue(it.values.size in 3..200) }
        }
    }

    private fun DockFeed.value(view: String, label: String) = views.first { it.id == view }.rows.first { it.label.startsWith(label) }.value

    @Test fun theFullestCardKeepsToTheLimitsAndLosesNothing() {
        val f = written(busy())
        assertEquals(listOf("glance", "listening"), f.views.map { it.id })
        val rows = f.views[0].rows
        assertEquals("30 m left", rows[0].value)
        assertEquals(0.5, rows[0].share)
        assertEquals("playing at 2.0x", rows[1].value)
        assertEquals("30 h 0 m", f.value("glance", "Up Next: 30 episodes"))
        assertEquals("12", f.value("glance", "New today"))
        assertEquals("30", f.value("glance", "Waiting for a transcript"))
        // The last row is still there: nothing was cut off at 14.
        assertEquals("4", f.value("glance", "More problems"))
    }

    @Test fun listeningAddsUpDaysAndWeeks() {
        val f = written(busy())
        assertEquals("1 h 0 m", f.value("listening", "Today"))
        assertEquals("1 h 0 m", f.value("listening", "This week"))
        assertEquals("30 m", f.value("listening", "Last week"))
        val graph = f.views[1].graph!!
        assertEquals(14, graph.values.size)
        assertEquals(1.0, graph.values.last())
        assertEquals(0.5, graph.values[5])
        assertEquals("1 Jan", graph.from)
    }

    @Test fun anEmptyAppStillHasBothViews() {
        val f = written(DockState(nowMs = noon))
        assertEquals(listOf("glance", "listening"), f.views.map { it.id })
        assertEquals("Nothing is playing", f.views[0].rows[0].label)
        assertEquals("none", f.value("glance", "Problems"))
        assertNull(f.views[1].graph)
    }

    @Test fun aPauseByAnotherProgramShows() {
        val s = busy().let { it.copy(helper = it.helper.copy(forgePause = GpuPause(by = "another program"))) }
        assertEquals("paused by another p…", written(s).value("glance", "Transcribing"))
    }

    @Test fun switchedOffViewsAreNotOffered() {
        assertEquals(listOf("listening"), written(busy(), setOf("glance")).views.map { it.id })
        WindowDock(dir) { busy() }.update(WindowDock.VIEWS.map { it.id }.toSet())
        assertFalse(file.exists())
    }

    @Test fun changesAreWrittenAtOnceAndTheRestNowAndThen() {
        var s = busy()
        val dock = WindowDock(dir) { s }
        dock.update(emptySet())
        fun writtenAgain(change: () -> Unit): Boolean { file.setLastModified(1_000); change(); dock.update(emptySet()); return file.lastModified() != 1_000L }
        assertFalse(writtenAgain { s = s.copy(nowMs = noon + 2_000) })
        assertTrue(writtenAgain { s = s.copy(now = s.now.copy(playing = false)) })
        assertTrue(writtenAgain { s = s.copy(nowMs = noon + 15_000) })
        dock.stop()
        assertFalse(file.exists())
        dock.update(emptySet())
        assertFalse(file.exists(), "nothing is written after the app closed")
    }

    @Test fun withoutWindowDockNothingIsMade() {
        val none = File(dir, "missing")
        WindowDock(none) { busy() }.update(emptySet())
        assertFalse(none.exists())
    }
}
