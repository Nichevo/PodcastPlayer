package app.podcastplayer.pc.player

import app.podcastplayer.pc.AppFiles
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A Spotify list becomes a playlist, and is still known after a restart. */
class SpotifyListTest {
    private val names = listOf("music.json", "music-files.json", "music-bpm.json")

    @BeforeTest
    fun clean() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        names.forEach { File(AppFiles.dir, it).delete() }
    }

    @AfterTest
    fun after() {
        names.forEach { File(AppFiles.dir, it).delete() }
        Prefs.change { it.copy(musicFolders = emptyList()) }
    }

    /** The app started with these songs in its folder. */
    private fun music(vararg titles: String): Music {
        Prefs.change { it.copy(musicFolders = listOf("/music")) }
        File(AppFiles.dir, "music-files.json").writeText(titles.joinToString(",", """{"files":[""", "]}") { t ->
            """{"folder":"/music","path":"$t.mp3","bytes":1,"modifiedAt":1,"durationMs":200000,"tags":{"title":"$t","artist":"Orla Finch"},"addedAt":1}"""
        })
        return Music()
    }

    private fun csv(vararg titles: String) = File(AppFiles.dir, "Road_trip.csv").apply {
        writeText("Track URI,Track Name,Album Name,Artist Name(s),Duration (ms),Tempo\n" + titles.joinToString("\n") { "spotify:track:$it,$it,Harbour,Orla Finch,200000,81.05" })
    }

    private fun Music.titles(id: String) = data.value.let { d -> d.songs(d.playlist(id)!!).map { it.title } }

    @Test
    fun importedAndKept() {
        val m = music("One", "Three", "Mine")
        assertNull(m.importList(File(AppFiles.dir, "x.csv").apply { writeText("Title,Author\nA,B") }))
        val got = m.importList(csv("One", "Two", "Three"))!!
        assertEquals("Road trip" to (2 to 1), m.data.value.playlist(got.id)!!.name to (got.found to got.missing))
        assertEquals(listOf("One", "Three"), m.titles(got.id))
        assertEquals(81.05, m.data.value.songs.first { it.title == "One" }.bpm)
        assertNull(m.data.value.songs.first { it.title == "Mine" }.bpm)
        m.changePlaylist(got.id) { p -> p.with(m.data.value.songs.filter { it.title == "Mine" }.map { it.id }) }
        // After a restart, with the speed the list gave.
        val later = music("One", "Three", "Mine", "Four")
        assertEquals(listOf("Two"), later.data.value.missing(got.id).map { it.title })
        assertEquals(81.05, later.data.value.songs.first { it.title == "One" }.bpm)
        // The list exported again: the same playlist, without what left it and with what's new. Your own song stays.
        val again = later.importList(csv("Four", "Two", "Three"))!!
        assertEquals(got.id, again.id)
        assertEquals(setOf("Four", "Three", "Mine"), later.titles(got.id).toSet())
        later.hideMissing(got.id, setOf("spotify:track:Two"), true)
        assertEquals(emptyList(), later.data.value.missing(got.id))
        later.hideMissing(got.id, setOf("spotify:track:Two"), false)
        later.haveIt(got.id, "spotify:track:Two", later.data.value.songs.first { it.title == "One" }.id)
        assertEquals(listOf("Four", "One", "Three", "Mine"), later.titles(got.id))
        // Removed and taken back, it's still that list.
        val p = later.data.value.playlist(got.id)!!
        later.removePlaylist(got.id)
        later.putBack(p, 0, later.data.value.between)
        assertEquals(3, later.data.value.imports.getValue(got.id).songs.size)
    }
}
