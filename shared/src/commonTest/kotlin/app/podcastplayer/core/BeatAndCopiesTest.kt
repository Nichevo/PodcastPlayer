package app.podcastplayer.core

import app.podcastplayer.core.music.Beat
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongCopies
import app.podcastplayer.core.music.SongCopy
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.sync.SyncFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BeatAndCopiesTest {
    @Test fun aWalkTakesHalfAndDoubleSpeedToo() {
        val songs = listOf("a" to 119.6, "b" to 58.0, "c" to 140.0, "d" to null, "e" to 111.0, "f" to 230.0).map { (id, b) -> Song(id, id, bpm = b) }
        fun ids(b: Beat) = SongRule(picked = mapOf(SongFacet.SPEED to setOf(b.key)), sort = SongSort.BPM).apply(songs, emptyMap(), 0).joinToString("") { it.id }
        // In the order of the speed they're walked at: 111, 115, 116, 120.
        assertEquals("efba", ids(Beat(110, 130)))
        assertEquals("ea", ids(Beat(110, 130, doubles = false)))
        val rule = SongRule().toggle(SongFacet.SPEED, Beat(110, 130).key)
        assertEquals("110 to 130 BPM", rule.label)
        assertEquals(Beat(110, 130), rule.beat)
        assertEquals(rule, SyncFiles.json.decodeFromString(SongRule.serializer(), SyncFiles.json.encodeToString(SongRule.serializer(), rule)))
        assertEquals("110 to 130 BPM" to 4, rule.options(songs, emptyMap(), 0).getValue(SongFacet.SPEED).first().let { it.label to it.count })
        assertNull(Beat.of("FAST"))
    }

    private fun copy(id: String, title: String, album: String = "", kbps: Int = 320, ext: String = "mp3", sec: Int = 200, artist: String = "The Low Tides", year: Int? = null) =
        SongCopy(Song(id, title, artist = artist, album = album, durationMs = sec * 1000L, bytes = sec * 125L * kbps, year = year), ext)

    @Test fun findsCopiesAndPutsTheBestFirst() {
        val all = listOf(
            copy("best", "Paper Lanterns", "Greatest Hits", 320), copy("small", "Paper Lanterns (Remastered 2011)", "", 131, artist = "Low Tides"), copy("flac", "paper lanterns", "Harbour Songs", 900, "flac", sec = 202),
            copy("album", "Blue Enamel", "Harbour Songs", 320, year = 2004), copy("hits", "Blue Enamel (Album Version)", "Greatest Hits", 320), copy("aac", "Blue Enamel - 2009 Remaster", "Harbour Songs", 256, "m4a"),
            // Other recordings.
            copy("live", "Paper Lanterns (Live)"), copy("at", "Paper Lanterns", "Live at the Pier"), copy("mix", "Paper Lanterns (Night Remix)"), copy("long", "Paper Lanterns", sec = 260), copy("cover", "Paper Lanterns", artist = "Ines Adair"),
            copy("x", "Untitled", artist = ""), copy("y", "Untitled", artist = ""),
        )
        val found = SongCopies.find(all)
        assertEquals(listOf(listOf("aac", "album", "hits"), listOf("flac", "best", "small")), found.map { t -> t.copies.map { it.song.id } })
        assertEquals(listOf("Lossless FLAC", "MP3 320", "MP3 128"), found[1].copies.map { it.label })
        assertEquals(1, SongCopies.find(all, listOf(setOf("best", "small", "flac"))).size)
        assertEquals(2, SongCopies.find(all, listOf(setOf("best", "small"))).size)
    }

    @Test fun hiddenCopiesFollowTheFiles() {
        val h = mapOf("b" to "a", "c" to "a")
        assertEquals(SongCopies.Settled(h, emptyMap()), SongCopies.settle(h, emptyMap(), setOf("a", "b", "c")))
        // The kept one's tags were changed, and one of the hidden ones'.
        assertEquals(SongCopies.Settled(mapOf("b2" to "a2", "c" to "a2"), mapOf("a" to "a2", "b" to "a2")), SongCopies.settle(h, mapOf("a" to "a2", "b" to "b2"), setOf("a2", "b2", "c")))
        // The kept one was deleted: the next takes its place, with its plays.
        assertEquals(SongCopies.Settled(mapOf("c" to "b"), mapOf("a" to "b")), SongCopies.settle(h, emptyMap(), setOf("b", "c")))
        assertEquals(SongCopies.Settled(emptyMap(), emptyMap()), SongCopies.settle(h, emptyMap(), setOf("a")))
    }
}
