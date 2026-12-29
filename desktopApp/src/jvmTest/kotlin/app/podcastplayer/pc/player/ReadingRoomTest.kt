package app.podcastplayer.pc.player

import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReadingFile
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReadingRoomTest {
    init { AppFiles.dir }
    /** The app's folder outlives a run: a book of its own each time. */
    private val name = "Lantern Weather ${System.nanoTime()}"

    @Test fun sendingAndReading() {
        val dir = kotlin.io.path.createTempDirectory("room").toFile()
        ZipOutputStream(File(dir, "a.epub").outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""")
            put("b.opf", """<package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>$name</dc:title><dc:creator>Ida Croft</dc:creator></metadata></package>""")
        }
        File(dir, "Low Water.pdf").writeText("%PDF")
        Prefs.change { it.copy(bookFolders = listOf(dir.path)) }
        val books = Books(); val server = BookServer(books, 47932); val shelves = Shelves(books, { """{"docs":[]}""" })
        val scope = CoroutineScope(Dispatchers.Default)
        val room = ReadingRoom(shelves, server) {}
        val box = HashMap<String, String>()
        fun sync() = room.sync({ box[it] }, { p, b -> box[p] = b.decodeToString() })
        fun mine() = ReadingFile.parse(box[ReadingFile.PC])!!
        fun book(t: String) = shelves.data.value.books.first { it.title == t }
        fun until(ok: () -> Boolean) { repeat(200) { if (ok()) return; Thread.sleep(25) }; throw AssertionError(shelves.data.value.books.map { it.title to it.status }.toString()) }
        try {
            shelves.start(scope); shelves.scan()
            until { listOf(name, "Low Water").all { t -> shelves.data.value.books.any { it.title == t } } }
            val b = book(name); val id = b.ebooks.single().id
            val pdf = book("Low Water").readable!!.id
            // Nothing to send: the PC opens no door.
            sync(); assertNull(server.info())

            room.send(listOf(b)); sync()
            val at = mine().send.getValue(id)
            assertNotNull(mine().server); assertNotNull(server.ebooks(id)); assertNull(server.ebooks("nothing"))
            // The phone has it: off the list, and the PC stays reachable for the next one.
            box[ReadingFile.PHONE] = ReadingFile(have = setOf(id), done = mapOf(id to at)).toJson()
            sync(); assertEquals(emptyMap(), mine().send); assertNotNull(mine().server)
            fun where() = room.onPhone(b, room.store.saved.value.reading, room.store.other.value, books.data.value)
            assertEquals(LibraryShelf.THERE, where())
            // Off the phone again, until the phone says it's gone.
            room.unsend(listOf(b)); sync()
            assertEquals(setOf(id), mine().take.keys); assertEquals(LibraryShelf.READY, where())
            box[ReadingFile.PHONE] = ReadingFile().toJson()
            sync(); assertEquals(emptyMap(), mine().take)

            // The phone gets a PDF's contents too, even when there are none.
            room.send(listOf(book("Low Water"))); sync(); assertEquals(setOf(pdf), mine().contents.keys)
            room.unsend(listOf(book("Low Water"))); sync(); assertEquals(emptyMap(), mine().contents)

            room.started(id); until { book(name).status == ReadStatus.READING }
            room.store.keep(id, BookReading("", "", Place(3), .5, 100, "phone"), ReadingPace())
            assertEquals(.5, room.far(b, room.store.saved.value.reading)!!.far)
            room.finished(id, 5); until { book(name).let { it.status == ReadStatus.READ && it.stars == 5 } }
        } finally { scope.cancel(); server.stop(); dir.deleteRecursively() }
    }
}
