package app.podcastplayer.core

import app.podcastplayer.core.music.GenreFamily
import app.podcastplayer.core.music.Genres
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongBuilder
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.music.Speed
import app.podcastplayer.core.sync.SyncFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Small genres in big groups, and filters on speed. */
class GenresTest {
    private fun song(id: String, vararg genres: String, bpm: Double? = null) = Song(id, id, "Orla Finch", genres = genres.toList(), bpm = bpm)
    private val some = listOf(song("a", "Rock"), song("b", "Hard Rock"), song("c", "Pop", "Rock"), song("d", "Pop"), song("e"), song("f", "Klassiek"), song("g", "Zydeco Zap"), song("h", "Rock"))
    private fun SongRule.ids() = apply(some, emptyMap(), 0).joinToString("") { it.id }

    @Test
    fun severalInOneAreSplit() {
        fun s(t: String) = Genres.split(t)
        assertEquals(listOf("Pop", "Rock"), s("Pop, Rock"))
        assertEquals(listOf("Alternative", "Rock", "Indie Rock", "Rock pop"), s("Alternative / Rock / Indie Rock/Rock pop"))
        assertEquals(listOf("Folk", "World", "Country"), s("Folk, World, & Country"))
        assertEquals(listOf("Singer-Songwriter"), s("Singer/Songwriter"))
        assertEquals(listOf("Country & Folk"), s("Country & Folk"))
        assertEquals(listOf("Pop Rock"), s("Pop Rock; pop-rock;"))
        assertEquals(listOf("Pop", "Rock"), SongBuilder.build("a.mp3", mapOf("genre" to "Pop, Rock", "tbpm" to "81.05"), 1000, 1, 0).also { assertEquals(81.05, it.bpm) }.genres)
    }

    @Test
    fun eachHasItsGroup() {
        val want = mapOf(
            GenreFamily.ROCK to "Rock,Alternative,Alternative Rock,Hard Rock,New Wave,Folk rock,Country rock,Progressive Rock,Indie,Pop Rock,Classic Rock,Krautrock,Rock & Roll,Alternative & Punk,Post-Punk",
            GenreFamily.POP to "Pop,Rock pop,Indie Pop,Synthpop,K-Pop,Dance Pop", GenreFamily.COUNTRY to "Country,Country & Folk,Folk,Singer-Songwriter,Indie Folk,Americana",
            GenreFamily.JAZZ to "Jazz,Blues,fusion,Vocal Jazz,Acid Jazz", GenreFamily.SOUL to "R&B,Funk,Soul,Disco,Rhythm and Blues", GenreFamily.HIPHOP to "Hip-Hop,Hip Hop,Rap,Trap",
            GenreFamily.ELECTRONIC to "Electronica,House,Drum & Bass,Trip-Hop,Dubstep,Dance", GenreFamily.CLASSICAL to "Klassiek,Classical,Opera,Piano", GenreFamily.SCREEN to "Films,Games,Soundtrack,Musical",
            GenreFamily.METAL to "Metal,Heavy Metal,Metalcore", GenreFamily.WORLD to "Reggae,Latin,World Music", GenreFamily.CHILDREN to "Children's Music", GenreFamily.CHRISTMAS to "Christmas Pop", GenreFamily.OTHER to "Other,Misc",
        )
        for ((f, names) in want) for (n in names.split(',')) assertEquals(f, Genres.family(n), n)
    }

    @Test
    fun groupsAddUp() {
        val g = Genres.groups(some)
        assertEquals(listOf("Rock" to 4, "Pop" to 2, "Klassiek" to 1, "Zydeco Zap" to 1, "No genre" to 1), g.map { it.label to it.songs.size })
        assertEquals(listOf("Rock" to 3, "Hard Rock" to 1), g[0].genres.map { it.name to it.songs.size })
        assertEquals("Just \"Rock\"", Genres.label("Rock", GenreFamily.ROCK))
    }

    @Test
    fun filtersInLayers() {
        val rock = GenreFamily.ROCK.key
        assertEquals("abch", SongRule().toggle(SongFacet.GENRE, rock).ids())
        assertEquals("Rock", SongRule().toggle(SongFacet.GENRE, rock).label)
        // One of its genres instead of the whole, and the whole again instead of that.
        val hard = SongRule().toggle(SongFacet.GENRE, rock).toggle(SongFacet.GENRE, "hard rock")
        assertEquals("b", hard.ids())
        assertEquals(setOf(rock), hard.toggle(SongFacet.GENRE, rock).picked[SongFacet.GENRE])
        assertEquals("bef", hard.toggle(SongFacet.GENRE, SongRule.NONE).toggle(SongFacet.GENRE, GenreFamily.CLASSICAL.key).ids())
        assertFalse(hard.toggle(SongFacet.GENRE, "hard rock").filtering)
        val o = SongRule().options(some, emptyMap(), 0).getValue(SongFacet.GENRE)
        assertEquals(listOf("Rock 4", "> Just \"Rock\" 3", "> Hard Rock 1", "Pop 2", "Klassiek 1", "Zydeco Zap 1", "No genre 1"), o.map { (if (it.under != null) "> " else "") + it.label + " " + it.count })
        // Saved before genres were split.
        assertEquals("abcdh", SongRule(picked = mapOf(SongFacet.GENRE to setOf("pop, rock", "hard rock"))).ids())
        assertEquals("abcdh", SongRule(picked = mapOf(SongFacet.GENRE to setOf("pop, rock"))).toggle(SongFacet.GENRE, "hard rock").ids())
    }

    @Test
    fun speeds() {
        val all = listOf(song("a", bpm = 70.0), song("b", bpm = 119.6), song("c"), song("d", bpm = 170.0))
        fun SongRule.ids() = apply(all, emptyMap(), 0).joinToString("") { it.id }
        assertEquals("abdc", SongRule(sort = SongSort.BPM).ids())
        assertEquals("dbac", SongRule(sort = SongSort.BPM, down = true).ids())
        assertEquals("b", SongRule().toggle(SongFacet.SPEED, Speed.FAST.name).ids())
        assertEquals("ad", SongRule().toggle(SongFacet.SPEED, Speed.SLOW.name).toggle(SongFacet.SPEED, Speed.FASTEST.name).ids())
        assertEquals(listOf("Slow (under 90)" to 1, "Fast (120 to 149)" to 1, "Very fast (150 and up)" to 1, "Not measured" to 1), SongRule().options(all, emptyMap(), 0).getValue(SongFacet.SPEED).map { it.label to it.count })
    }

    @Test
    fun anOlderAppCanReadThem() {
        val rule = SongRule("x", mapOf(SongFacet.GENRE to setOf("~rock"), SongFacet.SPEED to setOf("FAST")), SongSort.BPM, true, 50)
        val p = Playlist("p", "Running", rule = rule)
        val text = SyncFiles.json.encodeToString(Playlist.serializer(), p)
        assertEquals(p, SyncFiles.json.decodeFromString(Playlist.serializer(), text))
        // The names it doesn't know aren't where it would trip over them.
        assertTrue("\"picked\":{\"GENRE\":[\"~rock\"]}" in text && "\"sort\":\"TITLE\"" in text, text)
        val old = """{"id":"p","name":"P","rule":{"words":"","picked":{"GENRE":["folk"]},"sort":"PLAYS","down":true,"limit":5}}"""
        assertEquals(SongRule("", mapOf(SongFacet.GENRE to setOf("folk")), SongSort.PLAYS, true, 5), SyncFiles.json.decodeFromString(Playlist.serializer(), old).rule)
    }
}
