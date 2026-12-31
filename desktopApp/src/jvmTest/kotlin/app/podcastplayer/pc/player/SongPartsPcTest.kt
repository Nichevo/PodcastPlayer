package app.podcastplayer.pc.player

import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.pc.AppFiles
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which songs are split, and when; with something that only pretends to split them. */
class SongPartsPcTest {
    private val folder get() = File(AppFiles.dir, "parts-music")
    private val done = ArrayList<String>()

    private fun clean() {
        listOf("music.json", "music-files.json", "music-parts.json").forEach { File(AppFiles.dir, it).delete() }
        AppFiles.musicParts.deleteRecursively()
        folder.deleteRecursively()
    }

    @BeforeTest
    fun before() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        clean()
        folder.mkdirs()
        Prefs.change { it.copy(musicFolders = listOf(folder.path), songParts = true, songPartsAll = false) }
    }

    @AfterTest
    fun after() {
        clean()
        Prefs.change { it.copy(musicFolders = emptyList(), songParts = true, songPartsAll = false) }
    }

    /** Songs by title and minutes; the first is the oldest. */
    private fun music(vararg songs: Pair<String, Int>): Music {
        songs.forEach { File(folder, "${it.first}.mp3").writeText(it.first) }
        File(AppFiles.dir, "music-files.json").writeText(songs.withIndex().joinToString(",", """{"files":[""", "]}") { (i, s) ->
            """{"folder":"${folder.path.replace("\\", "\\\\")}","path":"${s.first}.mp3","bytes":1,"modifiedAt":1,"durationMs":${s.second * 60_000},"tags":{"title":"${s.first}","artist":"Orla Finch"},"addedAt":${i + 1}}"""
        })
        return Music()
    }

    private fun Music.id(title: String) = data.value.songs.first { it.title == title }.id

    private fun parts(m: Music, free: Long = Long.MAX_VALUE, open: () -> Unit = {}) = SongParts(m, { free }) { _, _ ->
        open()
        object : Splits {
            override fun split(song: File, durationMs: Long, to: File, go: () -> Boolean, far: (Float) -> Unit): Boolean {
                if (song.nameWithoutExtension == "Broken") throw IOException("no")
                to.writeText("parts"); done += song.nameWithoutExtension; return true
            }
            override fun close() {}
        }
    }

    private fun SongParts.all() { var n = 0; while (step()) check(++n < 50) }

    @Test
    fun whatPlaysGoesFirstAndLongMixesStayWhole() {
        val m = music("Old" to 3, "Starred" to 3, "Playing" to 3, "New" to 3, "Concert" to 90, "Broken" to 3)
        m.star(mapOf(m.id("Starred") to 5))
        val p = parts(m); p.playing = { m.id("Playing") }
        m.newPlaylist("Mine", listOf(m.id("Old")))
        p.all()
        // The rest only when all music was chosen.
        assertEquals(listOf("Playing", "Starred", "Old"), done)
        Prefs.change { it.copy(songPartsAll = true) }
        p.all()
        assertEquals(listOf("Playing", "Starred", "Old", "New"), done)
        assertEquals(setOf(m.id("Broken")), p.state.value.failed)
        assertNull(p.file(m.id("Concert"))); assertNotNull(p.file(m.id("Old")))
        p.ask(listOf(m.id("Concert"))); p.all()
        assertEquals("Concert", done.last())
        // Known after a new start.
        assertEquals(5, parts(m).state.value.known.size)
    }

    @Test
    fun switchedOffItSplitsOnlyWhatIsAsked() {
        Prefs.change { it.copy(songParts = false) }
        val m = music("One" to 3, "Two" to 3, "Three" to 3)
        val p = parts(m); p.all()
        assertEquals(emptyList<String>(), done)
        p.ask(listOf(m.id("Two"))); m.sendParts(listOf(MusicFiles.songKey(m.id("Three"))), true); p.all()
        assertEquals(listOf("Two", "Three"), done)
    }

    @Test
    fun aFullDriveOrNoModelIsSaidAndNothingIsLost() {
        val m = music("One" to 3)
        Prefs.change { it.copy(songPartsAll = true) }
        val full = parts(m, free = 1_000); full.all()
        assertTrue("free" in full.state.value.problem.orEmpty())
        val off = parts(m, open = { throw IOException("No internet") }); off.all()
        assertTrue("No internet" in off.state.value.problem.orEmpty()); assertEquals(emptySet(), off.state.value.failed)
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun aSongWithNewTagsKeepsItsPartsAndItsMix() {
        val m = music("One" to 3)
        Prefs.change { it.copy(songPartsAll = true) }
        val p = parts(m); p.all()
        val id = m.id("One")
        m.mix(id, PartsMix(vocals = 0f))
        assertEquals(0f, Music().data.value.shared.mix(id).vocals)
        p.moved(mapOf(id to "00000000000000ff"))
        assertNull(p.file(id)); assertNotNull(p.file("00000000000000ff"))
        p.removeAll(); assertEquals(0, AppFiles.musicParts.list()!!.size)
    }
}
