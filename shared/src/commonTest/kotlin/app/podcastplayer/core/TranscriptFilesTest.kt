package app.podcastplayer.core

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.export.TranscriptFiles
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranscriptFilesTest {
    private val day = 1_772_841_600_000L // 2026-03-07 00:00 UTC
    private fun info(id: Long, title: String, podcast: String = "Example Show") =
        EpisodeInfo(id = id, podcastId = 1, podcastTitle = podcast, title = title, durationMs = 3_720_000, publishedAt = day + 3_600_000)

    @Test
    fun pathsAreReadableAndUnique() {
        val taken = mutableSetOf<String>()
        val a = TranscriptFiles.path(info(1, "Part 1: The start?"), ZoneOffsets.UTC, taken)
        val b = TranscriptFiles.path(info(2, "Part 1: The start?"), ZoneOffsets.UTC, taken)
        assertEquals("transcripts/Example Show/2026-03-07 Part 1 The start.txt", a)
        assertEquals("transcripts/Example Show/2026-03-07 Part 1 The start (2).txt", b)
    }

    @Test
    fun textHasHeaderTimesAndSpeakerChangesOnly() {
        val text = TranscriptFiles.text(
            info = info(1, "Hello"),
            segments = listOf(
                TranscriptSegment(0, 4_000, " Welcome back. ", "Host"),
                TranscriptSegment(4_000, 8_000, "Today we talk.", "Host"),
                TranscriptSegment(3_725_000, 3_730_000, "Thanks!", "Guest"),
                TranscriptSegment(3_730_000, 3_731_000, "   "),
            ),
            source = TranscriptSource.ON_DEVICE,
            detail = "base.en",
            zone = ZoneOffsets.UTC,
            link = "https://example.com/ep",
        )
        val lines = text.lines()
        assertEquals("Hello", lines[0])
        assertTrue(lines[1].startsWith("Example Show · "))
        assertTrue(lines[1].endsWith("1h 2m"))
        assertEquals("Transcript: made on the phone (base.en), expect some mistakes", lines[2])
        assertEquals("Episode: https://example.com/ep", lines[3])
        assertEquals("", lines[4])
        assertEquals("[0:00] Host: Welcome back.", lines[5])
        assertEquals("[0:04] Today we talk.", lines[6])
        assertEquals("[1:02:05] Guest: Thanks!", lines[7])
        assertEquals("", lines[8])
        assertEquals(9, lines.size)
    }

    @Test
    fun untimedTranscriptsHaveNoStamps() {
        val text = TranscriptFiles.text(
            info(1, "Plain"),
            listOf(TranscriptSegment(TranscriptSegment.UNTIMED, TranscriptSegment.UNTIMED, "Just words.")),
            TranscriptSource.FEED, "txt", ZoneOffsets.UTC,
        )
        assertTrue(text.contains("Transcript: from the publisher\n"))
        assertTrue(text.trimEnd().endsWith("\nJust words."))
    }

    @Test
    fun indexListsKeptFilesButNotItself() {
        val index = TranscriptFiles.index(
            listOf(
                "transcripts/B Show/2026-01-02 Two.txt",
                "transcripts/a show/2026-01-01 One (old).txt",
                "transcripts/B Show/2026-01-02 Two.txt",
                TranscriptFiles.INDEX,
                "stats/summary.md",
            )
        )
        assertTrue(index.contains("2 transcripts"))
        assertTrue(index.indexOf("## a show") < index.indexOf("## B Show"))
        assertTrue(index.contains("- [2026-01-01 One (old)](a%20show/2026-01-01%20One%20%28old%29.txt)"))
        assertFalse(index.contains("summary"))
    }

    @Test
    fun keptFilesAreNeverPlannedForDeletionByTheExporterRule() {
        val manifest = ExportManifest(mapOf("transcripts/S/x.txt" to "1", TranscriptFiles.INDEX to "2", "episodes/old.md" to "3"))
        val toDelete = manifest.plan(emptyMap()).delete.filterNot { TranscriptFiles.isKept(it) }
        assertEquals(listOf("episodes/old.md", TranscriptFiles.INDEX), toDelete)
    }
}
