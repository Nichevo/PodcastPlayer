package app.podcastplayer.pc.player

import app.podcastplayer.core.music.Playlist
import app.podcastplayer.pc.AppFiles
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What's known about your music stays when a drive drops out, or a file of the app's own is damaged. */
class MusicKeptTest {
    private val folder get() = File(AppFiles.dir, "kept-music")
    private val names = listOf("music.json", "music-files.json", "music-bpm.json")

    private fun clean() {
        names.forEach { File(AppFiles.dir, it).delete() }
        AppFiles.dir.listFiles().orEmpty().filter { ".broken-" in it.name || it.name == "update-backups" }.forEach { it.deleteRecursively() }
        folder.deleteRecursively()
    }

    @BeforeTest
    fun before() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        clean()
        folder.mkdirs()
        Prefs.change { it.copy(musicFolders = listOf(folder.path)) }
    }

    @AfterTest
    fun after() {
        clean()
        Prefs.change { it.copy(musicFolders = emptyList()) }
    }

    private fun known(vararg titles: String) = File(AppFiles.dir, "music-files.json").writeText(titles.joinToString(",", """{"files":[""", "]}") { t ->
        """{"folder":"${folder.path.replace("\\", "\\\\")}","path":"$t.mp3","bytes":1,"modifiedAt":1,"durationMs":200000,"tags":{"title":"$t","artist":"Orla Finch"},"addedAt":1}"""
    })

    private fun Music.scan() = CountDownLatch(1).let { done -> rescan { done.countDown() }; assertTrue(done.await(60, TimeUnit.SECONDS)) }
    private fun Music.titles() = data.value.songs.map { it.title }.toSet()

    @Test
    fun starsAreKept() {
        known("One", "Two")
        val m = Music()
        val id = m.data.value.songs.first { it.title == "Two" }.id
        m.star(mapOf(id to 3))
        val again = Music().data.value
        assertEquals(mapOf(id to 3), again.given)
        assertEquals(listOf("Two"), again.songs(again.playlist(Playlist.STARRED)!!).map { it.title })
    }

    @Test
    fun anEmptyFolderIsADriveThatIsOff() {
        known("One", "Two")
        val m = Music()
        m.scan()
        assertEquals(setOf("One", "Two"), m.titles())
        assertEquals(listOf(folder.path), m.data.value.missing)
        // With something else in it the folder is there, and the songs really are gone.
        File(folder, "notes.txt").writeText("x")
        m.scan()
        assertEquals(emptySet(), m.titles())
    }

    @Test
    fun aFileThatCantBeReadKeepsWhatWasKnown() {
        known("One", "Two")
        // It's another size now, and no program can make anything of it.
        File(folder, "One.mp3").writeText("not a song")
        val m = Music()
        m.scan()
        assertEquals(setOf("One"), m.titles())
    }

    @Test
    fun aDamagedFileIsKeptAndTheCopyFromBeforeTheUpdateIsUsed() {
        val first = Music()
        val id = first.newPlaylist("Running")
        val good = File(AppFiles.dir, "music.json")
        good.copyTo(File(AppFiles.dir, "update-backups/before-1.0.9/music.json"))
        good.writeText("\u0000\u0000\u0000")
        val m = Music()
        assertEquals("Running", m.data.value.playlist(id)?.name)
        assertEquals(1, AppFiles.dir.listFiles().orEmpty().count { it.name.startsWith("music.json.broken-") })
    }

    @Test
    fun aFolderThatCantBeLookedInKeepsItsOwn() {
        val inside = File(folder, "a/b.mp3")
        val known = listOf(inside, File(folder, "c/d.mp3"), File(folder, "a/e.mp3"))
        assertEquals(listOf(inside), BookScan.keep(known, listOf(File(folder, "a")), setOf(File(folder, "a/e.mp3").path)) { it })
        assertEquals(emptyList(), BookScan.keep(known, emptyList(), emptySet()) { it })
    }
}
