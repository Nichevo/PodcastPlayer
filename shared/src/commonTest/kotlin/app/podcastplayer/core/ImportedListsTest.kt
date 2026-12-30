package app.podcastplayer.core

import app.podcastplayer.core.music.ImportedList
import app.podcastplayer.core.music.ListedSong
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongFinder
import app.podcastplayer.core.music.SongLists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Lists from Spotify against your own music. */
class ImportedListsTest {
    private fun song(title: String, artist: String, album: String = "", s: Int = 200, id: String = "$title/$artist/$album") = Song(id, title, artist, album, durationMs = s * 1000L)
    private fun listed(title: String, artist: String, album: String = "", s: Int = 200) = ListedSong("$artist/$title", title, artist, album, s * 1000L)
    private fun found(l: ListedSong, vararg mine: Song) = SongFinder(mine.toList()).find(l)?.id

    @Test
    fun readsExportify() {
        val csv = "\uFEFFTrack URI,Track Name,Album Name,Artist Name(s),Release Date,Duration (ms),Popularity,Explicit,Added By,Added At,Genres,Record Label,Tempo\r\n" +
            "spotify:track:1,\"The Ferry, at Night\",\"What's Inside: \"\"Songs\"\"\",\"Orla Finch;Tom Varley\",2015-11-06,250260,63,false,,2026-01-14T03:24:46Z,\"\",\"Epic\",81.05\r\n" +
            "spotify:track:2,Coins,Small,\"Tyler, The Baker\",2015,100000,1,false,,,,\r\n" +
            "spotify:track:2,Coins,Small,\"Tyler, The Baker\",2015,100000,1,false,,,,\r\n"
        val l = SongLists.parse(csv)!!
        assertEquals(listOf(ListedSong("spotify:track:1", "The Ferry, at Night", "Orla Finch, Tom Varley", "What's Inside: \"Songs\"", 250_260, 81.05), ListedSong("spotify:track:2", "Coins", "Tyler, The Baker", "Small", 100_000)), l)
        assertNull(SongLists.parse("Title,Author\nA book,Someone"))
        assertNull(SongLists.parse(""))
        assertEquals("Liked songs", SongLists.name("liked_songs (2)"))
    }

    @Test
    fun theSameSongWrittenAnotherWay() {
        val same = listOf(
            "The Ferry" to "The Ferry - 2011 Remaster", "The Ferry" to "The Ferry (Remastered 2009)", "The Ferry" to "The Ferry - Radio Edit", "The Ferry" to "The Ferry (feat. Tom Varley)",
            "The Ferry (feat. Tom Varley)" to "The Ferry", "The Ferry feat. Tom Varley" to "The Ferry", "Don't Go (Down There)" to "Don’t Go Down There", "(I Won't) Follow" to "Follow",
            "Follow" to "(I Won't) Follow", "Salt & Water" to "Salt and Water", "Señorita" to "Senorita", "Live and Let Go" to "Live And Let Go", "The Ferry (Live)" to "The Ferry - Live at the Hall",
            "The Ferry" to "The Ferry - From \"Harbour\" Soundtrack", "Tall - Short" to "Tall - Short", "The Ferry [Deluxe Edition]" to "The Ferry", "The Ferry - Remix" to "The Ferry (Night Remix)",
        )
        for ((mine, theirs) in same) assertEquals("x", found(listed(theirs, "Orla Finch", s = 260), song(mine, "Orla Finch", id = "x")), "$mine / $theirs")
        val artists = listOf("Orla Finch" to "Orla Finch, Tom Varley", "Orla Finch & Tom Varley" to "Tom Varley", "Low Tides" to "The Low Tides", "Tyler, The Baker" to "Tyler, The Baker", "Earth, Wind & Rain" to "Earth, Wind & Rain", "Orla Finch feat. Tom Varley" to "Orla Finch")
        for ((mine, theirs) in artists) assertEquals("x", found(listed("Coins", theirs), song("Coins", mine, id = "x")), "$mine / $theirs")
    }

    @Test
    fun anotherSong() {
        val not = listOf("The Ferry (Live)" to "The Ferry", "The Ferry" to "The Ferry - Acoustic", "The Ferry" to "The Ferry (Night Remix)", "Tides (Part 1)" to "Tides (Part 2)", "Tides, Pt. 1" to "Tides, Pt. 2", "The Ferry" to "Ferry Road")
        for ((mine, theirs) in not) assertNull(found(listed(theirs, "Orla Finch", s = 260), song(mine, "Orla Finch")), "$mine / $theirs")
        assertNull(found(listed("The Ferry", "Mara Quill"), song("The Ferry", "Orla Finch")), "someone else's")
        assertNull(found(listed("The Ferry", "Ann"), song("The Ferry", "Annabel")), "only whole words")
        // Nothing in the file says who it's by: the length has to agree.
        assertEquals("x", found(listed("The Ferry", "Orla Finch"), song("The Ferry", "", id = "x")))
        assertNull(found(listed("The Ferry", "Orla Finch", s = 260), song("The Ferry", "")))
    }

    @Test
    fun theBestOfSeveral() {
        val mine = arrayOf(song("The Ferry", "Orla Finch", "Best Of", 200, "best"), song("The Ferry (Live)", "Orla Finch", "Hall", 201, "live"), song("The Ferry", "Orla Finch", "Harbour", 230, "album"))
        assertEquals("album", found(listed("The Ferry", "Orla Finch", "Harbour (Deluxe Edition)", 200), *mine))
        assertEquals("best", found(listed("The Ferry", "Orla Finch", "Elsewhere", 202), *mine))
        assertEquals("live", found(listed("The Ferry - Live", "Orla Finch", "Elsewhere", 240), *mine))
    }

    @Test
    fun thePlaylistFillsInAsSongsCome() {
        val names = listOf("One", "Two", "Three", "Four")
        val all = names.map { song(it, "Orla Finch", id = it) }
        fun with(vararg n: String) = all.filter { it.id in n }.let { SongFinder(it) to it.associateBy { s -> s.id } }
        val (f1, m1) = with("Two", "Four")
        val (l1, p1) = ImportedList("mine", names.map { listed(it, "Orla Finch") }).fill(emptyList(), f1, m1)
        assertEquals(listOf("Two", "Four"), p1)
        assertEquals(listOf("One", "Three"), l1.missing(m1).map { it.title })
        // New files: each goes to its place on the list, and what was put in by hand stays.
        val (f2, m2) = with("One", "Two", "Three", "Four")
        val (l2, p2) = l1.fill(listOf("Two", "mine", "Four"), f2, m2)
        assertEquals(listOf("One", "Two", "Three", "mine", "Four"), p2)
        assertEquals(emptyList(), l2.missing(m2))
        // Taken out by hand: it isn't put back, and isn't missing.
        assertEquals(listOf("One", "Four"), l2.fill(listOf("One", "Four"), f2, m2).second)
        // A song that's gone from the folders is missing again, unless you don't want it.
        assertEquals(listOf("One"), l2.missing(m2 - "One").map { it.title })
        assertEquals(emptyList(), l2.set("Orla Finch/One") { it.copy(hidden = true) }.missing(m2 - "One"))
        // Two that the app doesn't see are the same.
        val (l3, p3) = l1.chosen("Orla Finch/Three", "mine", listOf("Two", "Four"), m1)
        assertEquals(listOf("Two", "mine", "Four"), p3)
        assertEquals(listOf("One"), l3.missing(m1 + ("mine" to song("Drei", "O. Finch", id = "mine"))).map { it.title })
        // The list exported again.
        val again = l2.renewed(listOf(listed("Two", "Orla Finch"), listed("Five", "Orla Finch")))
        assertEquals(listOf("Two" to "Two", "Five" to null), again.songs.map { it.title to it.song })
    }
}
