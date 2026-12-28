package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookBuilder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What ffprobe says about a file, and which files are looked at. All books are made up. */
class BookScanTest {
    private val json = """
        {"streams":[{"codec_type":"audio","duration":"60.5","tags":{"language":"eng"}},{"codec_type":"video"}],
         "chapters":[{"start_time":"0.000000","tags":{"title":"Opening"}},{"start_time":"30.250000"}],
         "format":{"duration":"60.500000","tags":{"title":"Tale (Unabridged)","ARTIST":"Ann Lee","composer":"Bo Ray","SERIES":"Tales","PART":"2"}}}
    """.trimIndent()

    @Test
    fun readsTagsAndChapters() {
        val f = assertNotNull(BookScan.read(json, "Tale/tale.m4b", 100, 5))
        assertEquals(60_500, f.durationMs)
        assertEquals(listOf("Opening" to 0L, "Chapter 2" to 30_250L), f.chapters.map { it.title to it.startMs })
        val b = BookBuilder.build(listOf(f))
        assertEquals(listOf("Tale", "Ann Lee", "Bo Ray", "Tales, book 2"), listOf(b.title, b.author, b.narrator, b.seriesLabel))
    }

    @Test
    fun noSoundIsNoBook() {
        assertNull(BookScan.read("""{"streams":[{"codec_type":"video"}],"format":{"duration":"3"}}""", "x.mp3", 1, 1))
        assertNull(BookScan.read("not json", "x.mp3", 1, 1))
    }

    @Test
    fun findsBooksInFoldersAndCountsLockedOnes() {
        val dir = Files.createTempDirectory("books").toFile()
        try {
            listOf("A/one.m4b", "B/CD 1/01.mp3", "B/notes.pdf", "c.aax", "d.aaxc", ".hidden/x.mp3").forEach { dir.resolve(it).apply { parentFile.mkdirs(); writeText("x") } }
            val found = BookScan.files(dir)
            assertEquals(setOf("one.m4b", "01.mp3"), found.audio.map { it.name }.toSet())
            assertEquals(2, found.locked)
        } finally {
            dir.deleteRecursively()
        }
    }
}
