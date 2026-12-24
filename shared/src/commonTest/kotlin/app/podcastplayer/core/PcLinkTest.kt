package app.podcastplayer.core

import app.podcastplayer.core.pc.GpuPause
import app.podcastplayer.core.pc.GpuState
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcImport
import app.podcastplayer.core.pc.PcJob
import app.podcastplayer.core.pc.PcMatch
import app.podcastplayer.core.pc.PcQueue
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.pc.PcSegment
import app.podcastplayer.core.pc.PcStatus
import app.podcastplayer.core.pc.PcWanted
import app.podcastplayer.core.pc.WhisperOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcLinkTest {
    private fun job(key: String) = PcJob(key = key, feedUrl = "https://example.com/feed", guid = key, audioUrl = "https://example.com/$key.mp3")

    @Test
    fun keysAreStableAndRecognised() {
        val k = PcFiles.key("https://example.com/feed", "ep-1")
        assertEquals(k, PcFiles.key("https://example.com/feed", "ep-1"))
        assertEquals(16, k.length)
        assertEquals(k, PcFiles.keyOf(PcFiles.result(k)))
        assertNull(PcFiles.keyOf("pc/results/notes.txt"))
    }

    @Test
    fun wantedRoundTrips() {
        val w = PcWanted(writtenAt = 5, jobs = listOf(job("a"), job("b").copy(backupPath = "audio/Show/x.mp3", phoneBytes = 123)))
        val back = PcWanted.parse(w.toJson())!!
        assertEquals(w, back)
        assertTrue(w.sameJobs(back.copy(writtenAt = 9)))
        assertNull(PcWanted.parse("not json"))
    }

    @Test
    fun resultMatchesOnlySameSizedFile() {
        val r = PcResult(key = "a", feedUrl = "f", guid = "g", audioBytes = 1000, model = "m", createdAt = 1, segments = listOf(PcSegment(0, 1000, "Hi")))
        assertEquals(PcMatch.EXACT, PcImport.match(r, 1000))
        assertEquals(PcMatch.OTHER_COPY, PcImport.match(r, 1001))
        assertEquals(PcMatch.WAIT, PcImport.match(r, null))
        assertEquals(r, PcResult.parse(r.toJson()))
    }

    @Test
    fun queueSkipsDoneAndRecentFailures() {
        val w = PcWanted(jobs = listOf(job("a"), job("b"), job("c"), job("a")))
        val now = 10 * PcQueue.RETRY_MS
        val pending = PcQueue.pending(w, done = setOf("b"), failedAt = mapOf("c" to now - 1), now = now)
        assertEquals(listOf("a"), pending.map { it.key })
        assertEquals(listOf("a", "c"), PcQueue.pending(w, setOf("b"), mapOf("c" to now - PcQueue.RETRY_MS), now).map { it.key })
    }

    @Test
    fun statusOnlineAndTakingWork() {
        val s = PcStatus(ts = 1_000_000)
        assertTrue(s.takingWork(1_000_000 + 60_000))
        assertFalse(s.online(1_000_000 + PcStatus.ONLINE_MS + 1))
        assertFalse(s.copy(paused = true).takingWork(1_000_000))
        // A PC clock a minute ahead of the phone's; far ahead means nothing.
        assertTrue(s.online(1_000_000 - 60_000))
        assertFalse(s.online(1_000_000 - 60 * 60_000))
        assertEquals(s, PcStatus.parse(s.toJson()))
    }

    @Test
    fun pauseFileDefaultsAndFields() {
        val empty = GpuPause.parse("", 42)
        assertEquals(GpuPause.DEFAULT_BY, empty.by)
        assertTrue(empty.now && empty.unload && empty.active(Long.MAX_VALUE - 1))
        assertEquals(42, empty.sinceMs)

        val broken = GpuPause.parse("{ nope", 1)
        assertEquals(GpuPause(sinceMs = 1), broken)

        val p = GpuPause.parse("\uFEFF{ \"by\": \"Forge\", \"reason\": \"Video render\", \"now\": false, \"unload\": false, \"until\": \"2026-12-18T18:30:00Z\" }", 7)
        assertEquals("Forge", p.by)
        assertEquals("Video render", p.reason)
        assertFalse(p.now)
        assertFalse(p.unload)
        assertEquals(1_797_618_600_000, p.untilMs)
        assertTrue(p.active(1_797_618_599_999))
        assertFalse(p.active(1_797_618_600_000))
    }

    @Test
    fun pauseUntilAcceptsSecondsAndMillis() {
        assertEquals(1_797_618_600_000, GpuPause.parse("{\"until\": 1797618600}", 0).untilMs)
        assertEquals(1_797_618_600_000, GpuPause.parse("{\"until\": 1797618600000}", 0).untilMs)
        assertEquals(1_797_618_600_000, GpuPause.parse("{\"until\": \"1797618600\"}", 0).untilMs)
        assertEquals("x".repeat(GpuPause.MAX_BY), GpuPause.parse("{\"by\": \"${"x".repeat(60)}\"}", 0).by)
    }

    @Test
    fun stateReportsExpiredPause() {
        val pause = GpuPause(by = "Forge", untilMs = 1_000, sinceMs = 500)
        val active = GpuState.of("1.0", 9, busySince = null, engine = "whisper", model = "m", pause = pause, now = 900)
        assertTrue(active.paused)
        assertEquals("Forge", active.pausedBy)
        assertFalse(active.busy)
        assertNull(active.engine)
        val expired = GpuState.of("1.0", 9, busySince = 950, engine = "whisper", model = "m", pause = pause, now = 2_000)
        assertFalse(expired.paused)
        assertTrue(expired.pauseFileExpired)
        assertTrue(expired.busy)
        assertEquals("whisper", expired.engine)
        assertEquals("1970-01-01T00:00:02Z", expired.ts)
    }

    @Test
    fun whisperServerAndCliOutput() {
        val server = """{"text":"Hi there","segments":[{"id":0,"start":0.0,"end":2.5,"text":" Hi there."},{"start":2.5,"end":4.0,"text":" [MUSIC]"}]}"""
        assertEquals(listOf(PcSegment(60_000, 62_500, "Hi there.")), WhisperOutput.parse(server, 60_000))
        val cli = """{"transcription":[{"offsets":{"from":0,"to":1500},"text":" One."},{"offsets":{"from":1500,"to":3000},"text":" Two."}]}"""
        assertEquals(listOf(PcSegment(10, 1510, "One."), PcSegment(1510, 3010, "Two.")), WhisperOutput.parse(cli, 10))
        assertEquals(emptyList(), WhisperOutput.parse("oops", 0))
    }

    @Test
    fun finishedEpisodesAreRedoneOnlyForThePhonesOwnCopy() {
        val plain = job("a").copy(phoneBytes = 500)
        val offered = plain.copy(backupPath = "audio/Show/a.mp3")
        assertFalse(PcQueue.redo(plain, fromBackup = false, usedBytes = 400))
        assertTrue(PcQueue.redo(offered, fromBackup = false, usedBytes = 400))
        assertFalse(PcQueue.redo(offered, fromBackup = true, usedBytes = 500))
        // The phone downloaded another copy since.
        assertTrue(PcQueue.redo(offered, fromBackup = true, usedBytes = 400))
        assertFalse(PcQueue.redo(offered, fromBackup = true, usedBytes = null))
        assertFalse(PcQueue.redo(offered.copy(phoneBytes = null), fromBackup = true, usedBytes = 400))
    }
}
