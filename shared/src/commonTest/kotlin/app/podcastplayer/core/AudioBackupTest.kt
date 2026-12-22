package app.podcastplayer.core

import app.podcastplayer.core.export.AudioBackup
import app.podcastplayer.core.export.AudioCandidate
import app.podcastplayer.core.export.AudioManifest
import app.podcastplayer.core.export.AudioReason
import app.podcastplayer.core.export.AudioRecord
import app.podcastplayer.core.export.DropboxAuth
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioBackupTest {
    private val day = 1_772_841_600_000L // 2026-03-07 00:00 UTC
    private val zone = ZoneOffsets.UTC
    private fun c(id: Long, vararg why: AudioReason, title: String = "Ep $id") = AudioCandidate(
        EpisodeInfo(id = id, podcastId = 1, podcastTitle = "Show", title = title, publishedAt = day),
        why.toSet(), "mp3",
    )

    @Test
    fun newEpisodesAreUploadedInOrderWithTranscriptStyleNames() {
        val plan = AudioBackup.plan(listOf(c(2, AudioReason.UP_NEXT), c(1, AudioReason.STARRED)), AudioManifest(), zone, day)
        assertEquals(listOf("audio/Show/2026-03-07 Ep 2.mp3", "audio/Show/2026-03-07 Ep 1.mp3"), plan.upload.map { it.first })
        assertTrue(plan.delete.isEmpty())
    }

    @Test
    fun alreadySentEpisodesAreNotSentAgainAndNamesDontClash() {
        val manifest = AudioManifest(mapOf("audio/Show/2026-03-07 Same.mp3" to AudioRecord(1, 10)))
        val plan = AudioBackup.plan(listOf(c(1, AudioReason.UP_NEXT, title = "Same"), c(2, AudioReason.CLIPPED, title = "Same")), manifest, zone, day)
        assertEquals(listOf("audio/Show/2026-03-07 Same (2).mp3"), plan.upload.map { it.first })
    }

    @Test
    fun upNextOnlyAudioGoesAWeekAfterLeaving() {
        val path = "audio/Show/x.mp3"
        val start = AudioManifest(mapOf(path to AudioRecord(1, 10)))
        val first = AudioBackup.plan(emptyList(), start, zone, day)
        assertTrue(first.delete.isEmpty())
        assertEquals(day, first.manifest.files.getValue(path).unwantedSince)
        val sixDays = AudioBackup.plan(emptyList(), first.manifest, zone, day + 6 * 86_400_000L)
        assertTrue(sixDays.delete.isEmpty())
        val week = AudioBackup.plan(emptyList(), sixDays.manifest, zone, day + AudioBackup.GRACE_MS)
        assertEquals(listOf(path), week.delete)
        assertTrue(path !in week.manifest.files)
    }

    @Test
    fun backInUpNextClearsTheTimerAndStarredStaysForGood() {
        val a = "audio/Show/a.mp3"
        val b = "audio/Show/b.mp3"
        val m = AudioManifest(mapOf(a to AudioRecord(1, 10, unwantedSince = day), b to AudioRecord(2, 10)))
        // 1 is back in Up Next; 2 was starred.
        val p = AudioBackup.plan(listOf(c(1, AudioReason.UP_NEXT), c(2, AudioReason.STARRED)), m, zone, day + 1)
        assertEquals(null, p.manifest.files.getValue(a).unwantedSince)
        assertTrue(p.manifest.files.getValue(b).keep)
        // Unstarred later: still kept.
        val later = AudioBackup.plan(emptyList(), p.manifest, zone, day + 30 * 86_400_000L)
        assertTrue(b in later.manifest.files)
        assertTrue(b !in later.delete)
    }

    @Test
    fun extensionsComeFromFileUrlOrMime() {
        assertEquals("m4a", AudioBackup.extension("/data/ep-12.m4a", null, null))
        assertEquals("mp3", AudioBackup.extension(null, "https://cdn.example.com/a/b.MP3?x=1", null))
        assertEquals("m4a", AudioBackup.extension(null, "https://cdn.example.com/redirect/abc", "audio/x-m4a"))
        assertEquals("mp3", AudioBackup.extension(null, "https://cdn.example.com/abc", null))
    }

    @Test
    fun manifestRoundTrips() {
        val m = AudioManifest(mapOf("audio/S/é.mp3" to AudioRecord(3, 1234, 5, keep = true)))
        assertEquals(m, AudioManifest.parse(m.toJson()))
        assertEquals(AudioManifest(), AudioManifest.parse("not json"))
        assertEquals(1234, m.totalBytes)
    }

    @Test
    fun uploadSessionArgsAreAsciiJson() {
        assertEquals("""{"cursor":{"session_id":"abc","offset":8388608},"close":false}""", DropboxAuth.sessionAppendArg("abc", 8_388_608))
        val finish = DropboxAuth.sessionFinishArg("abc", 10, "/audio/Café.mp3")
        assertTrue(finish.startsWith("""{"cursor":{"session_id":"abc","offset":10},"commit":{"path":"/audio/Caf\u00e9.mp3","mode":"overwrite""""), finish)
        assertTrue(finish.all { it.code < 128 })
    }

    @Test
    fun aNewDownloadIsSentAgainOverTheOldCopy() {
        val path = "audio/Show/2026-03-07 Ep 1.mp3"
        val m = AudioManifest(mapOf(path to AudioRecord(1, 1000)))
        fun plan(fileBytes: Long?) = AudioBackup.plan(listOf(c(1, AudioReason.UP_NEXT).copy(fileBytes = fileBytes)), m, zone, day).upload.map { it.first }
        assertEquals(emptyList(), plan(1000))
        // Not downloaded now: what was sent is as good as anything.
        assertEquals(emptyList(), plan(null))
        // Another size means another copy, with other ads.
        assertEquals(listOf(path), plan(1200))
    }
}
