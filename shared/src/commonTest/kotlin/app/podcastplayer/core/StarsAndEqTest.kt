package app.podcastplayer.core

import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.music.EqDsp
import app.podcastplayer.core.music.EqPreset
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.sync.SyncFiles
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarsAndEqTest {
    private val songs = listOf("a", "b", "c").map { Song(it, it) }.associateBy { it.id }
    private fun SharedMusic.list() = playlists.first { it.id == Playlist.STARRED }.songs(songs, withStars(mapOf("b" to SongPlays(4, 9))), 100).map { it.id }

    @Test fun aStarFillsThePlaylistOnBothDevices() {
        val pc = SharedMusic().star(listOf("a", "b").associateWith { 5 }, 10)
        val phone = SharedMusic().star(listOf("c").associateWith { 5 }, 20).with(pc)
        assertEquals(listOf("a", "b", "c"), phone.list())
        assertEquals(1, phone.playlists.size)
        // The newest word on a song counts, from either side.
        val off = phone.star(listOf("a").associateWith { 0 }, 30)
        assertEquals(listOf("b", "c"), pc.with(off).list())
        assertEquals(listOf("b", "c"), off.with(pc).list())
        assertEquals(4, off.withStars(mapOf("b" to SongPlays(4, 9)))["b"]?.count)
    }

    @Test fun aRemovedPlaylistStaysAway() {
        val gone = SharedMusic(gone = mapOf(Playlist.STARRED to 5L)).star(listOf("a").associateWith { 5 }, 10)
        assertEquals(emptyList(), gone.playlists)
        assertEquals(setOf("a"), gone.starred)
    }

    @Test fun anOlderAppDoesntSpoilThePlaylist() {
        val pc = SharedMusic().star(listOf("a").associateWith { 5 }, 10)
        // It passes over the filter it doesn't know, and sends the playlist back without it.
        val old = pc.copy(playlists = pc.playlists.map { it.copy(rule = SongRule()) }, stars = emptyMap())
        assertEquals(listOf("a"), pc.with(old).list())
        assertEquals(listOf("a"), old.with(pc).list())
        val text = SyncFiles.json.encodeToString(Playlist.serializer(), pc.playlists[0])
        assertTrue("\"alsoPicked\":{\"STARRED\":[\"YES\"]}" in text, text)
        assertEquals(pc.playlists[0], SyncFiles.json.decodeFromString(Playlist.serializer(), text))
    }

    @Test fun aStarGoesAlongWithNewTags() =
        assertEquals(mapOf("z" to BookWish(true, 10, 5)), SongMoves.shared(SharedMusic().star(listOf("a").associateWith { 5 }, 10), mapOf("a" to "z")).stars)

    @Test fun songsCanBePickedAndSortedByTheirStars() {
        val s = SharedMusic(stars = mapOf("a" to BookWish(true, 1))).star(mapOf("b" to 2, "c" to 4), 10)
        // One star from before there were five is all of them.
        assertEquals(mapOf("a" to 5, "b" to 2, "c" to 4), s.given)
        val plays = s.withStars(emptyMap())
        fun ids(r: SongRule) = r.apply(songs.values.toList(), plays, 100).joinToString("") { it.id }
        assertEquals("abc", ids(SongRule().toggle(SongFacet.STARRED, SongRule.STARRED)))
        val best = SongRule(sort = SongSort.STARS, down = true).toggle(SongFacet.STARRED, "4").toggle(SongFacet.STARRED, "5")
        assertEquals("ac", ids(best))
        assertEquals("5 stars or 4 stars", best.label)
        assertEquals(best, SyncFiles.json.decodeFromString(SongRule.serializer(), SyncFiles.json.encodeToString(SongRule.serializer(), best)))
        assertEquals(listOf("Any stars" to 3, "★★★★★" to 1, "★★★★" to 1, "★★" to 1), best.options(songs.values.toList(), plays, 100).getValue(SongFacet.STARRED).map { it.label to it.count })
        // Any stars, or some numbers of them: ticking one takes the other off.
        assertEquals(setOf("5"), SongRule().toggle(SongFacet.STARRED, SongRule.STARRED).toggle(SongFacet.STARRED, "5").picked[SongFacet.STARRED])
        assertEquals(setOf(SongRule.STARRED), best.toggle(SongFacet.STARRED, SongRule.STARRED).picked[SongFacet.STARRED])
        // An older app sends them back without the numbers.
        val old = s.copy(stars = s.stars.mapValues { it.value.copy(stars = 0) })
        assertEquals(s.given, old.with(s).given)
        assertEquals(s.given, s.with(old).given)
    }

    /** How much louder a tone comes out, in dB. */
    private fun change(eq: MusicEq, hz: Int, level: Float = 0.1f): Double {
        val dsp = EqDsp(44_100, 2).also { it.eq = eq }
        val s = FloatArray(88_200) { (level * sin(2 * PI * hz * (it / 2) / 44_100)).toFloat() }
        dsp.process(s)
        return 20 * log10(s.drop(44_100).maxOf(::abs) / level.toDouble())
    }

    @Test fun eachBandDoesWhatItSays() {
        val up = MusicEq().with(3, 6f)
        assertEquals(EqPreset.MINE, up.preset)
        // Three of the six go to making room, for the whole song.
        assertEquals(3.0, change(up, 1_000), 0.2)
        assertEquals(-3.0, change(up, 60), 0.3)
        assertEquals(-6.0, change(MusicEq().with(0, -6f), 60), 0.2)
        assertEquals(0.0, change(MusicEq().with(0, -6f), 6_000), 0.1)
        // A slider starts from the preset that was on.
        assertEquals(listOf(6f, 4f, 0f, -1f, 0f, 2f, 5f), MusicEq(true, EqPreset.BASS).with(6, 5f).bands)
        assertEquals(listOf("60", "150", "400", "1k", "2.4k", "6k", "15k"), MusicEq.BANDS.indices.map(MusicEq::name))
    }

    @Test fun nothingGoesOverTheTop() {
        val dsp = EqDsp(48_000, 2).also { it.eq = MusicEq().with(0, 12f) }
        val s = FloatArray(96_000) { (0.9 * sin(2 * PI * 60 * (it / 2) / 48_000)).toFloat() }
        dsp.process(s)
        assertTrue(s.all { abs(it) <= 0.99f })
        assertTrue(s.drop(48_000).max() > 0.9f)
    }

    @Test fun offLeavesTheSoundAlone() {
        val s = FloatArray(1_000) { (it % 7) / 10f }
        val dsp = EqDsp(44_100, 2).also { it.eq = MusicEq(on = false, preset = EqPreset.BASS) }
        dsp.process(s)
        assertFalse(dsp.busy)
        assertContentEquals(FloatArray(1_000) { (it % 7) / 10f }, s)
    }

    @Test fun switchingMakesNoClick() {
        val dsp = EqDsp(44_100, 1)
        val s = FloatArray(44_100) { (0.3 * sin(2 * PI * 200 * it / 44_100)).toFloat() }
        val half = s.copyOfRange(22_050, 44_100)
        val first = s.copyOfRange(0, 22_050)
        dsp.process(first)
        dsp.eq = MusicEq(true, EqPreset.BASS)
        dsp.process(half)
        val all = first + half
        assertTrue((1 until all.size).maxOf { abs(all[it] - all[it - 1]) } < 0.02f)
        assertTrue(dsp.busy)
        dsp.eq = MusicEq()
        dsp.process(FloatArray(8_000))
        assertFalse(dsp.busy)
    }
}
