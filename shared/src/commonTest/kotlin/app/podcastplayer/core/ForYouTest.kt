package app.podcastplayer.core

import app.podcastplayer.core.music.ForYou
import app.podcastplayer.core.music.ListenBrainz
import app.podcastplayer.core.music.Mix
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.NewSongs
import app.podcastplayer.core.music.Popularity
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.sync.SyncFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForYouTest {
    private val day = 86_400_000L
    private val now = 1_000 * day
    private fun song(id: String, artist: String, genre: String = "Folk", bpm: Double? = 100.0, listeners: Int? = null) =
        Song(id, "Title $id", artist, genres = listOf(genre), bpm = bpm, year = 2010, durationMs = 200_000, listeners = listeners)

    private val folk = (1..40).map { song("f$it", "Folk ${it / 4}") }
    private val metal = (1..40).map { song("m$it", "Metal ${it / 4}", "Heavy Metal", 180.0) }
    private fun forYou(songs: List<Song>, plays: Map<String, SongPlays>, never: Set<String> = emptySet(), d: Long = 1) = ForYou(songs, plays, never, now, d)

    @Test
    fun popularityIsASteadyScale() {
        assertNull(Popularity.of(null))
        assertNull(Popularity.of(0))
        assertEquals(1, Popularity.of(1))
        assertEquals(100, Popularity.of(900_000))
        assertTrue(Popularity.of(41_200)!! in 77..80)
        assertEquals("41,200 people on ListenBrainz played it. It is this artist's most played song.", Popularity.said(song("a", "b", listeners = 41_200).copy(rank = 1)))
        assertNull(Popularity.said(song("a", "b")))
    }

    @Test
    fun songsSortAndFilterByIt() {
        val all = listOf(song("none", "x"), song("small", "x", listeners = 50), song("big", "x", listeners = 90_000))
        assertEquals(listOf("big", "small", "none"), SongRule().sortBy(SongSort.POPULARITY).apply(all, emptyMap(), now).map { it.id })
        assertEquals(listOf("small", "big", "none"), SongRule(sort = SongSort.POPULARITY).apply(all, emptyMap(), now).map { it.id })
        val rule = SongRule(sort = SongSort.POPULARITY).toggle(SongFacet.KNOWN, "LESS")
        assertEquals(listOf("small"), rule.apply(all, emptyMap(), now).map { it.id })
        assertEquals("Lesser known", rule.label)
        assertEquals(listOf("WELL", "LESS", "-"), rule.options(all, emptyMap(), now).getValue(SongFacet.KNOWN).map { it.key })
        val text = SyncFiles.json.encodeToString(SongRule.serializer(), rule)
        assertEquals(rule, SyncFiles.json.decodeFromString(SongRule.serializer(), text))
        // An older app reads only these two.
        assertTrue("\"picked\":{}" in text && "\"sort\":\"TITLE\"" in text)
    }

    @Test
    fun readsTheAnswers() {
        assertNull(ListenBrainz.artists("""{"error":"busy"}""", "Genesis"))
        val a = ListenBrainz.artists("""{"artists":[{"id":"1","name":"Genesis P."},{"id":"2","name":"The Genesis"},{"id":"3","name":"Other","aliases":[{"name":"Genesis"}]}]}""", "Genesis")
        assertEquals(listOf("2", "3"), a!!.map { it.id })
        val s = ListenBrainz.songs("""[{"recording_name":"Blue (2011 Remaster)","total_user_count":9},{"recording_name":"Blue","total_user_count":40},{"recording_name":"Red","total_user_count":70},{"recording_name":"None","total_user_count":null}]""")
        assertEquals(listOf("Red" to 70, "Blue" to 40), s!!.map { it.title to it.listeners })
        assertNull(ListenBrainz.songs("oops"))
        assertEquals(listOf("Near"), ListenBrainz.similar("""{"me":[{"similar_artist_name":"Me"}],"n":[{"similar_artist_name":"Near"}],"e":[]}""", "me")!!.map { it.name })
        assertEquals(listOf("Tom & Ann", "Tom"), ListenBrainz.names("Tom & Ann feat. Bo"))
        assertTrue("%5C%22" in ListenBrainz.findArtists(listOf("a\"b")))
    }

    @Test
    fun moreLikeTheStarsStaysCloseToThem() {
        val plays = mapOf("f1" to SongPlays(stars = 5), "f9" to SongPlays(stars = 5), "f20" to SongPlays(stars = 1), "f21" to SongPlays(3, now - day))
        val mix = forYou(folk + metal, plays, setOf("f30"))
        val list = mix.likeStars()
        assertTrue(list.size >= 15 && list.take(15).all { it.id.startsWith("f") }, "$list")
        assertTrue(list.none { it.id in setOf("f1", "f9", "f20", "f21", "f30") })
        assertTrue(list.groupBy { it.artist }.values.all { it.size <= 2 })
        assertEquals(list, forYou(folk + metal, plays, setOf("f30")).likeStars())
        assertNotEquals(list, forYou(folk + metal, plays, setOf("f30"), 2).likeStars())
        assertTrue(forYou(folk, emptyMap()).mixes().isEmpty())
    }

    @Test
    fun notHeardAndGems() {
        val some = (1..12).associate { "f${it * 3}" to SongPlays(8, if (it % 2 == 0) now - 100 * day else now - 5 * day) }
        assertEquals(6, forYou(folk, some).notHeard().size)
        val known = folk.mapIndexed { i, s -> s.copy(listeners = if (i % 2 == 0) 200 else 100_000) }
        val gems = forYou(known, some).mixes().first { it.kind == Mix.Kind.GEMS }.songs
        assertTrue(gems.all { it.listeners == 200 && it.id !in some })
        // The phone only plays what it has.
        assertTrue(forYou(known, some).gems(known.take(6)).all { it in known.take(6) })
    }

    @Test
    fun moreLikeOneSongStartsWithIt() {
        val list = forYou(folk + metal, emptyMap()).moreLike(metal[3])
        assertEquals("m4", list.first().id)
        assertTrue(list.size == 30 && list.all { it.id.startsWith("m") })
    }

    @Test
    fun suggestsWhatIsNotThere() {
        val mine = listOf(Song("a", "Slow Train (2009 Remaster)", "Mara"), Song("b", "Other", "Tides feat. Mara"))
        val plays = mapOf("a" to SongPlays(stars = 5), "b" to SongPlays(6, now))
        val liked = ForYou(mine, plays, emptySet(), now, 1).likedArtists()
        assertEquals(listOf("mara", "tides"), liked.map { it.key })
        fun h(t: String) = ListenBrainz.Heard(t, 500)
        fun pick(shared: SharedMusic) = NewSongs.pick(liked, mine, { if (it == "mara") listOf(h("Slow Train"), h("Lamp"), h("Lamp - Live")) else listOf(h("Sea")) }, { if (it == "tides") listOf("Quiet" to listOf(h("Second"))) else emptyList() }, shared.wants, 1)
        val got = pick(SharedMusic()).associate { it.title to it.why }
        assertEquals(mapOf("Lamp" to "You gave Slow Train 5 stars", "Sea" to "You have 1 song by Tides, not this one", "Second" to "Fans of Tides play this a lot"), got)

        val lamp = NewSong("Lamp", "Mara")
        val said = SharedMusic().want(lamp, true, 5)
        assertFalse(pick(said).any { it.title == "Lamp" })
        assertEquals(listOf("Mara - Lamp"), NewSongs.wanted(said.wants, mine).map { it.second.said })
        assertTrue(NewSongs.wanted(said.wants, mine + Song("c", "Lamp", "Mara")).isEmpty())
        // The newer word counts, on either device, and songs that move leave it alone.
        val back = said.with(SharedMusic().want(lamp, null, 6))
        assertNull(back.wants.getValue(lamp.key).want)
        assertEquals(back, back.with(said))
        assertEquals(said.wants, SongMoves.shared(said, mapOf("a" to "z")).wants)
    }

    @Test
    fun takesTheRightSongFromApple() {
        val s = NewSong("Lamp", "Mara")
        val json = """{"results":[{"trackName":"Lamp","artistName":"Someone","previewUrl":"https://x/1.m4a"},{"trackName":"Lamp (Remastered)","artistName":"Mara & Tom","previewUrl":"https://x/2.m4a","artworkUrl100":"https://x/2.jpg","trackViewUrl":"https://x/2"}]}"""
        assertEquals("https://x/2.m4a", NewSongs.apple(json, s).preview)
        assertEquals(s, NewSongs.apple("""{"results":[]}""", s))
    }
}
