package app.podcastplayer.core

import app.podcastplayer.core.transcript.CopyLine
import app.podcastplayer.core.transcript.TranscriptCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranscriptCopyTest {
    private val talk = listOf(
        CopyLine(0, " Welcome back.", "Maya Torres"),
        CopyLine(4_000, "Today we talk streets. ", "Maya Torres"),
        CopyLine(8_000, "  ", "Priya Nair"),
        CopyLine(9_000, "Glad to be here.", "Priya Nair"),
        CopyLine(65_000, "Buy this mattress.", "Ad"),
        CopyLine(70_000, "Hm.", null),
    )

    @Test fun oneParagraphPerSpeakerWithTheirName() {
        assertEquals(
            "City Talk\nExample Show\n\nMaya Torres: Welcome back. Today we talk streets.\n\nPriya Nair: Glad to be here.\n\nAd: Buy this mattress.\n\nHm.",
            TranscriptCopy.text(talk, listOf("City Talk", "", "Example Show")),
        )
    }

    @Test fun timesGoInFrontOfEachParagraph() {
        assertEquals(
            "[0:00] Maya Torres: Welcome back. Today we talk streets.\n\n[0:09] Priya Nair: Glad to be here.\n\n[1:05] Ad: Buy this mattress.\n\n[1:10] Hm.",
            TranscriptCopy.text(talk, times = true),
        )
    }

    @Test fun longTalkBreaksAtASentenceEnd() {
        val lines = List(40) { CopyLine(it * 1000L, if (it % 2 == 0) "These are the first few words" else "and this is where it ends.") }
        val paragraphs = TranscriptCopy.text(lines).split("\n\n")
        assertTrue(paragraphs.size > 1)
        assertTrue(paragraphs.all { it.endsWith("ends.") })
        assertEquals(lines.joinToString(" ") { it.text }, paragraphs.joinToString(" "))
    }

    @Test fun nothingToCopy() = assertEquals("", TranscriptCopy.text(emptyList()))
}
