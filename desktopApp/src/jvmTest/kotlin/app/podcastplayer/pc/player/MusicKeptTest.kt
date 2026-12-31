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
    fun removedSongsStayAwayUntilTheyArePutBack() {
        known("One", "Two", "Three")
        val m = Music()
        val two = m.data.value.songs.first { it.title == "Two" }.id
        val list = m.newPlaylist("Mine", listOf(two))
        m.star(mapOf(two to 4))
        m.remove(listOf(two))
        fun check(d: MusicData) { assertEquals(setOf("One", "Three"), d.songs.map { it.title }.toSet()); assertEquals(emptyList(), d.songs(d.playlist(list)!!)); assertEquals(setOf(two), d.removed) }
        check(m.data.value)
        // Not after a new start, nor after another look through the folders, nor when the drive was off.
        val again = Music()
        check(again.data.value)
        again.scan(); check(again.data.value)
        again.remove(listOf(two), on = false)
        assertEquals(setOf("One", "Two", "Three"), again.titles())
        assertEquals(listOf("Two"), again.data.value.let { d -> d.songs(d.playlist(list)!!) }.map { it.title })
        assertEquals(mapOf(two to 4), again.data.value.given)
        assertEquals(emptySet(), Music().data.value.removed)
    }

    @Test
    fun hiddenCopiesGoToTheOneThatIsKept() {
        fun f(name: String, album: String, bytes: Int) = """{"folder":"${folder.path.replace("\\", "\\\\")}","path":"$name.mp3","bytes":$bytes,"modifiedAt":1,"durationMs":200000,"tags":{"title":"One","artist":"Orla Finch","album":"$album"},"addedAt":1}"""
        File(AppFiles.dir, "music-files.json").writeText("""{"files":[${f("a", "Second Post", 8_000_000)},${f("b", "Best of", 3_200_000)}]}""")
        val m = Music()
        val twice = m.data.value.twice.single()
        val (good, poor) = twice.copies.map { it.song.id }
        assertEquals("Second Post", twice.copies[0].song.album)
        m.star(mapOf(poor to 4)); m.listened(poor, 200_000, play = true, between = false); m.listened(good, 200_000, play = true, between = false)
        val list = m.newPlaylist("Mine", listOf(poor))
        val undo = m.hide(mapOf(poor to good))
        fun check(d: MusicData) {
            assertEquals(listOf(good), d.songs.map { it.id }); assertEquals(mapOf(good to 4), d.given); assertEquals(2, d.plays[good]?.count)
            assertEquals(listOf(good), d.songs(d.playlist(list)!!).map { it.id }); assertEquals(emptyList(), d.twice)
        }
        check(m.data.value); check(Music().data.value); assertEquals(mapOf(poor to good), Music().moved)
        undo()
        m.data.value.let { d -> assertEquals(2, d.songs.size); assertEquals(mapOf(poor to 4), d.given); assertEquals(1, d.twice.size) }
        assertEquals(emptyMap(), m.moved)
        m.hide(mapOf(poor to good)); m.unhide(listOf(poor))
        m.data.value.let { d -> assertEquals(2, d.songs.size); assertEquals(mapOf(good to 4), d.given); assertEquals(1, d.twice.size) }
        // The kept file is deleted: the hidden one takes over.
        m.hide(mapOf(poor to good))
        File(folder, "b.mp3").writeText("x"); File(folder, "notes.txt").writeText("x")
        m.scan()
        m.data.value.let { d -> assertEquals(listOf(poor), d.songs.map { it.id }); assertEquals(mapOf(poor to 4), d.given); assertEquals(2, d.plays[poor]?.count); assertEquals(emptyMap(), d.hidden) }
        assertEquals(mapOf(good to poor), m.moved)
        m.setApart(twice.ids, true); assertEquals(listOf(twice.ids), Music().data.value.apart)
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
