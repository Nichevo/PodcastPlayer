package app.podcastplayer.books

import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.*
import app.podcastplayer.core.export.ExportManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LibraryStoreTest {
    private val dir = kotlin.io.path.createTempDirectory("books").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val files = HashMap<String, ByteArray>()
    private var reads = ArrayList<String>()
    private var off = false
    private val box = LibraryStore.Box(
        { reads += it; if (off) throw IOException("off"); files[it]?.decodeToString() },
        { p, f: File -> reads += p; files[p]?.let { f.writeBytes(it); true } ?: false },
        { p, t -> if (off) throw IOException("off"); files[p] = t.toByteArray() },
    )

    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    private fun store() = LibraryStore(dir, scope)
    private fun LibraryStore.until(ok: (PhoneShelf) -> Boolean): PhoneShelf { repeat(200) { shelf.value?.takeIf(ok)?.let { return it }; Thread.sleep(20) }; throw AssertionError("${shelf.value}") }
    private fun book(title: String, author: String, stars: Int = 0) = BookLibrary.key(title, author).let { PhoneBook(it, setOf(it), title, author, forms = setOf(BookForm.EPUB), stars = stars, picture = "found-5") }
    private val salt = book("The Salt Road", "Mara Ellison")

    private fun pc(vararg b: PhoneBook, done: Set<String> = emptySet(), covers: String? = null) {
        val text = LibraryPc(b.toList()).toJson()
        files[LibrarySyncFiles.LIBRARY] = text.toByteArray()
        files[LibrarySyncFiles.PC] = LibraryPcHead(ExportManifest.hash(text), covers?.let { mapOf(5 to it) }.orEmpty(), done, 1).toJson().toByteArray()
    }
    private fun phone() = LibraryPhone.parse(files[LibrarySyncFiles.PHONE]?.decodeToString())!!.changes

    @Test fun aChangeStaysUntilThePcHasIt() {
        val s = store()
        s.sync(box)
        // The PC only starts sending once this file is there.
        assertEquals(emptyList(), phone())
        pc(salt)
        s.sync(box)
        val about = About(s.until { it.books.size == 1 }.books[0])
        off = true
        s.setStars(about, 4)
        assertEquals(4, s.until { it.books[0].stars == 4 }.books[0].stars)
        assertFailsWith<IOException> { s.sync(box) }
        off = false
        // Closed and opened again: still there, and sent now.
        val again = store()
        assertEquals(4, again.until { it.books.isNotEmpty() }.books[0].stars)
        again.sync(box)
        val id = phone().single().id
        // The PC wrote something else meanwhile, without the change.
        pc(salt, book("Nine Winters", "J. K. Arden"))
        again.sync(box)
        assertEquals(4, again.until { it.books.size == 2 }.books[0].stars)
        pc(salt.copy(stars = 4), done = setOf(id))
        again.sync(box)
        assertEquals(4, again.until { it.books.size == 1 }.books[0].stars)
        assertEquals(emptyList(), phone())
    }

    @Test fun onlyWhatsNewIsFetched() {
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for (n in listOf("found-5.jpg", "../bad.jpg", "note.txt")) { z.putNextEntry(ZipEntry(n)); z.write(1); z.closeEntry() } } }.toByteArray()
        files[LibrarySyncFiles.covers(5)] = zip
        pc(salt, covers = "one")
        val s = store()
        s.sync(box)
        assertNotNull(s.picture("found-5"))
        assertNull(s.picture("found-6"))
        assertEquals(false, File(dir, "bad.jpg").exists())
        reads.clear()
        s.sync(box)
        assertEquals(listOf(LibrarySyncFiles.PC), reads)
        pc(salt, covers = "two")
        reads.clear()
        store().sync(box)
        // Nothing but the covers changed. After a start the library is read from the phone first, or fetched again.
        assertEquals(true, LibrarySyncFiles.covers(5) in reads)
    }
}
