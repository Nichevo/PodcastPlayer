package app.podcastplayer.core

import app.podcastplayer.core.music.LrcLib
import app.podcastplayer.core.music.Lrc
import app.podcastplayer.core.music.LyricLine
import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.LyricsFrom
import app.podcastplayer.core.music.LyricsTags
import app.podcastplayer.core.music.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsTest {
    @Test
    fun linesWithTimes() {
        val l = Lrc.parse("\uFEFF[ar:Mara Quill]\r\n[offset:+500]\r\n[00:12.30]The platform light\r\n[00:16.5] And <00:17.00>every <00:18.00>bag\r\n[00:20.00]\r\n[00:20.50]\r\n[01:02.123][00:30:10]Take your time\r\nno time here\r\n[100:00.00]")
        assertEquals(
            listOf(LyricLine("The platform light", 11_800), LyricLine("And every bag", 16_000), LyricLine("", 19_500), LyricLine("Take your time", 29_600), LyricLine("Take your time", 61_623), LyricLine("", 5_999_500)), l,
        )
        assertEquals(-1, Lrc.at(l, 11_799))
        assertEquals(0, Lrc.at(l, 11_800))
        assertEquals(3, Lrc.at(l, 40_000))
    }

    @Test
    fun plainLines() {
        val l = Lyrics.of("\n[Chorus]\nOne\n\n\nTwo\n\n", LyricsFrom.FILE)!!
        assertEquals(listOf("[Chorus]", "One", "", "Two"), l.lines.map { it.text })
        assertFalse(l.timed)
        assertEquals(-1, Lrc.at(l.lines, 5_000))
        assertNull(Lyrics.of(" \n ", LyricsFrom.PASTED))
        assertNull(Lyrics.of("[00:01.00]\n[00:02.00] ", LyricsFrom.PASTED))
        assertEquals(l, Lyrics.parse(l.toJson()))
    }

    @Test
    fun fromTags() {
        assertEquals("[00:01.00]a", LyricsTags.of(mapOf("title" to "x", "lyrics-eng" to "a", "syncedlyrics" to "[00:01.00]a")))
        assertEquals("a", LyricsTags.of(mapOf("lyrics-xxx" to "a", "lyricist" to "b")))
        assertNull(LyricsTags.of(mapOf("lyricist" to "b", "lyrics" to " ")))
    }

    @Test
    fun asking() {
        val s = Song("1", "Café & Co", "Ines Adair", "Kitchen", durationMs = 200_900)
        assertEquals("/api/get?track_name=Caf%C3%A9%20%26%20Co&artist_name=Ines%20Adair&album_name=Kitchen&duration=200", LrcLib.exact(s))
        assertEquals("/api/search?track_name=a%2Bb", LrcLib.search("a+b", ""))
        assertEquals("Slow Train", LrcLib.bare("Slow Train (2011 Remaster)"))
        assertEquals("Slow Train", LrcLib.bare("Slow Train - Remastered 2011"))
        assertEquals("Slow Train (Going North)", LrcLib.bare("Slow Train (Going North)"))
    }

    @Test
    fun theRightOne() {
        val s = Song("1", "Slow Train (Remastered)", "The Low Tides", durationMs = 200_000)
        fun hit(id: Long, title: String = "Slow Train", artist: String = "The Low Tides", sec: Double = 200.0, plain: String? = "a", synced: String? = null) = LrcLib.Hit(id, title, artist, null, sec, false, plain, synced)
        assertEquals(3, LrcLib.pick(s, listOf(hit(1), hit(2, sec = 260.0, synced = "[00:01.00]a"), hit(3, artist = "the low tides feat. Tom", sec = 202.0, synced = "[00:01.00]a"), hit(4, title = "Fast Train", synced = "[00:01.00]a")))?.id)
        assertNull(LrcLib.pick(s, listOf(hit(1, artist = "Low"), hit(2, plain = null))))
        val read = LrcLib.list("""[{"id":7,"trackName":"Slow Train","artistName":"The Low Tides","albumName":"x","duration":201,"instrumental":false,"plainLyrics":"a","syncedLyrics":null,"new":1}]""")
        assertEquals(7, LrcLib.pick(s, read)?.id)
        assertTrue(LrcLib.list("<html>").isEmpty())
    }
}
