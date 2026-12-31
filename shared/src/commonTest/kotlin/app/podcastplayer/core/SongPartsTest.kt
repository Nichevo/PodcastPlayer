package app.podcastplayer.core

import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.PartsDsp
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongPart
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SongPartsTest {
    /** Each part steady at a level of its own, the right side half as loud. */
    private fun parts(frames: Int, level: (SongPart) -> Float) = FloatArray(frames * 8) { i -> level(SongPart.entries[i % 8 / 2]) * if (i % 2 == 0) 1f else 0.5f }
    private val levels = mapOf(SongPart.DRUMS to 0.1f, SongPart.BASS to 0.02f, SongPart.REST to 0.03f, SongPart.VOCALS to 0.2f)

    @Test
    fun partsAddUpAndCanBeTurnedOff() {
        val out = FloatArray(200)
        PartsDsp(44_100).process(parts(100, levels::getValue), out, 100)
        assertEquals(0.35f, out[0], 1e-4f); assertEquals(0.175f, out[199], 1e-4f)
        PartsDsp(44_100).also { it.mix = PartsMix(vocals = 0f, drums = 1.5f) }.process(parts(100, levels::getValue), out, 100)
        assertEquals(0.2f, out[0], 1e-4f)
    }

    @Test
    fun aSliderMakesNoClickAndNothingGoesOverTheTop() {
        val dsp = PartsDsp(44_100)
        val out = FloatArray(8_820)
        dsp.process(parts(100, levels::getValue), out, 100)
        dsp.mix = PartsMix(vocals = 0f)
        dsp.process(parts(4_410, levels::getValue), out, 4_410)
        assertTrue((2 until out.size step 2).maxOf { abs(out[it] - out[it - 2]) } < 0.001f)
        assertEquals(0.15f, out[8_818], 1e-4f)
        dsp.mix = PartsMix(1.5f, 1.5f, 1.5f, 1.5f)
        dsp.process(parts(4_410) { 0.5f }, out, 4_410)
        assertTrue(out.all { abs(it) <= 0.981f })
        // Both sides are held alike.
        assertEquals(out[8_818] / 2, out[8_819], 1e-4f)
    }

    @Test
    fun presetsAndNumbers() {
        assertTrue(PartsMix(at = 5).asMade); assertFalse(PartsMix(bass = 0.95f).asMade)
        assertTrue(PartsMix(vocals = 0f, at = 9).same(PartsMix.PRESETS.first { it.first == "No vocals" }.second))
        assertEquals(1.5f, PartsMix().with(SongPart.REST, 7f)[SongPart.REST])
    }

    @Test
    fun theNewerMixCountsAndGoesAlongWithTheSong() {
        val here = SharedMusic(mixes = mapOf("a" to PartsMix(vocals = 0f, at = 5), "b" to PartsMix(drums = 0f, at = 5)))
        val there = SharedMusic(mixes = mapOf("a" to PartsMix(at = 9), "b" to PartsMix(at = 2), "c" to PartsMix(bass = 0f, at = 1)), parts = mapOf("song:a" to BookWish(true, 3)))
        val both = here.with(there)
        assertTrue(both.mix("a").asMade); assertEquals(0f, both.mix("b").drums); assertEquals(0f, both.mix("c").bass); assertEquals(both, there.with(here))
        val moved = SongMoves.shared(both, mapOf("b" to "n", "a" to "m"))
        assertEquals(0f, moved.mix("n").drums); assertTrue(moved.mix("b").asMade); assertEquals(setOf("song:m"), moved.parts.keys)
    }

    @Test
    fun partsGoToThePhoneOnlyWithTheSong() {
        val songs = listOf("a", "b", "c").associateWith { Song(it, "T$it", "X", durationMs = 1_000) }
        val list = Playlist("l", "Mine", listOf("a", "b"), null, 1)
        fun on(vararg k: String) = k.associateWith { BookWish(true, 5) }
        val s = SharedMusic(listOf(list), wishes = on(MusicFiles.listKey("l")), parts = on(MusicFiles.listKey("l"), MusicFiles.songKey("c")))
        assertEquals(setOf("a", "b"), s.partsOnPhone(songs, emptyMap(), 10))
        assertEquals(setOf("a"), s.copy(parts = s.parts + (MusicFiles.songKey("b") to BookWish(false, 6))).partsOnPhone(songs, emptyMap(), 10))
        assertEquals(emptySet(), SharedMusic(listOf(list), wishes = on(MusicFiles.listKey("l"))).partsOnPhone(songs, emptyMap(), 10))
    }
}
