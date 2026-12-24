package app.podcastplayer.core

import app.podcastplayer.core.feed.TranscriptLink
import app.podcastplayer.core.transcript.TranscriptFormat
import app.podcastplayer.core.transcript.TranscriptParsers
import app.podcastplayer.core.transcript.TranscriptSearch
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.core.transcript.WhisperModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranscriptTest {
    @Test fun vtt() {
        val vtt = """
            WEBVTT

            NOTE made-up sample

            1
            00:00:00.000 --> 00:00:02.500 align:start
            <v Alex>Welcome to the show.</v>

            2
            00:00:02.500 --> 00:00:05.000
            <v Sam>Thanks for having me,

            3
            00:00:05.000 --> 00:00:07.000
            <v Sam>it's great to be here.
        """.trimIndent()
        val s = TranscriptParsers.parse(vtt, TranscriptFormat.VTT)
        assertEquals(2, s.size)
        assertEquals(TranscriptSegment(0, 2500, "Welcome to the show.", "Alex"), s[0])
        assertEquals("Thanks for having me, it's great to be here.", s[1].text)
        assertEquals(2500L, s[1].startMs)
        assertEquals(7000L, s[1].endMs)
        assertEquals("Sam", s[1].speaker)
    }

    @Test fun srtWithSpeakerPrefix() {
        val srt = "1\r\n00:00:01,000 --> 00:00:03,000\r\nJo: Hello &amp; welcome.\r\n\r\n2\r\n00:01:00,250 --> 00:01:02,000\r\nJo: A second line.\r\n"
        val s = TranscriptParsers.parse(srt, TranscriptFormat.SRT)
        assertEquals(2, s.size) // the long pause splits the lines
        assertEquals("Hello & welcome.", s[0].text)
        assertEquals("Jo", s[0].speaker)
        assertEquals(60_250L, s[1].startMs)
        val odd = TranscriptParsers.parse("1\n00:00:01,000 --> 00:00:03,000\nIt&#8217;s caf&#xe9;&nbsp;time &amp;amp; more.\n", TranscriptFormat.SRT)
        assertEquals("It’s café time &amp; more.", odd.single().text)
    }

    @Test fun jsonWordsMergeIntoSentences() {
        val json = """{"version":"1.0.0","segments":[
            {"speaker":"Host","startTime":0.0,"endTime":0.4,"body":"Today"},
            {"speaker":"Host","startTime":0.4,"endTime":0.8,"body":"we"},
            {"speaker":"Host","startTime":0.8,"endTime":1.2,"body":"talk"},
            {"speaker":"Host","startTime":1.2,"endTime":1.5,"body":"bees."},
            {"speaker":"Guest","startTime":1.6,"endTime":2.0,"body":"Hi"},
            {"speaker":"Guest","startTime":2.0,"endTime":2.2,"body":"!"}
        ]}"""
        val s = TranscriptParsers.parse(json, TranscriptFormat.JSON)
        assertEquals(listOf("Today we talk bees.", "Hi!"), s.map { it.text })
        assertEquals(listOf("Host", "Guest"), s.map { it.speaker })
        assertEquals(1500L, s[0].endMs)
    }

    @Test fun htmlTimedAndUntimed() {
        val html = """<html><body>
            <cite>Alex:</cite><time>0:00</time><p>First thing.</p>
            <cite>Sam:</cite><time>1:05</time><p>Second <b>thing</b>.</p>
            </body></html>"""
        val s = TranscriptParsers.parse(html, TranscriptFormat.HTML)
        assertEquals(2, s.size)
        assertEquals(65_000L, s[1].startMs)
        assertEquals("Second thing .", s[1].text)
        assertEquals("Sam", s[1].speaker)

        val plain = TranscriptParsers.parse("<p>One.</p><p>Two.</p>", TranscriptFormat.HTML)
        assertTrue(plain.none { it.timed })
    }

    @Test fun bestLinkPrefersTimed() {
        val links = listOf(
            TranscriptLink("https://example.com/t.html", "text/html"),
            TranscriptLink("https://example.com/t.srt", "application/srt"),
            TranscriptLink("https://example.com/t.json", "application/json"),
            TranscriptLink("https://example.com/t.pdf", "application/pdf"),
        )
        assertEquals("https://example.com/t.json", TranscriptParsers.bestLink(links)?.url)
        assertNull(TranscriptParsers.bestLink(listOf(TranscriptLink("https://example.com/x.pdf", "application/pdf"))))
    }

    @Test fun indexAtAndTextBetween() {
        val s = listOf(
            TranscriptSegment(0, 4000, "a"),
            TranscriptSegment(4000, 9000, "b"),
            TranscriptSegment(9000, 12000, "c"),
        )
        assertEquals(0, Transcripts.indexAt(s, 100))
        assertEquals(1, Transcripts.indexAt(s, 4000))
        assertEquals(2, Transcripts.indexAt(s, 11_000))
        assertEquals(-1, Transcripts.indexAt(s, 60_000))
        assertEquals("b c", Transcripts.textBetween(s, 5000, 10_000))
    }

    @Test fun ftsQuery() {
        assertEquals("\"climate\" \"chang\"*", TranscriptSearch.ftsQuery("Climate chang"))
        assertEquals("\"climate\" \"change\"", TranscriptSearch.ftsQuery("climate change "))
        assertEquals("\"sea level\" \"rise\"*", TranscriptSearch.ftsQuery("\"Sea level\" rise"))
        assertEquals("\"don't\"*", TranscriptSearch.ftsQuery("don't"))
        assertNull(TranscriptSearch.ftsQuery("  *** "))
        // Operators typed by the user are just words.
        assertEquals("\"cats\" \"or\" \"dogs\"*", TranscriptSearch.ftsQuery("cats OR dogs"))
        assertEquals(listOf(4..7), TranscriptSearch.highlights("The bees buzz", "bee"))
    }

    @Test fun whisperOutput() {
        val raw = "0\t2500\t Hello there.\n2500\t4000\t[MUSIC]\n4000\t6000\t(laughs)\n6000\t8000\tGeneral talk.\nbad line"
        val s = WhisperModels.parseOutput(raw, offsetMs = 600_000)
        assertEquals(listOf("Hello there.", "General talk."), s.map { it.text })
        assertEquals(600_000L, s[0].startMs)
        assertEquals(608_000L, s[1].endMs)
        assertEquals(3, WhisperModels.chunks(25 * 60_000L).size)
    }
}
