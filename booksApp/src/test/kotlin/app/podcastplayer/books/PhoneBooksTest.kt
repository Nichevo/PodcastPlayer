package app.podcastplayer.books

import app.podcastplayer.books.data.PhoneBooks
import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.reader.PdfLine
import app.podcastplayer.core.reader.ReadingFile
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneBooksTest {
    private val dir = kotlin.io.path.createTempDirectory("phone").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val box = HashMap<String, String>()
    @Volatile private var book = ByteArray(500_000) { (it * 7).toByte() }
    private val pc = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val path = ex.requestURI.path
            val ok = BookAuth.allowed("s", path, ex.requestHeaders.getFirst(BookAuth.TIME), null, ex.requestHeaders.getFirst(BookAuth.SIGN), System.currentTimeMillis())
            if (!ok) ex.sendResponseHeaders(403, -1) else if (path == "/ebook/$A") { ex.sendResponseHeaders(200, book.size.toLong()); ex.responseBody.write(book) } else ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        start()
    }

    @AfterTest fun end() { scope.cancel(); pc.stop(0); dir.deleteRecursively() }

    private fun phone() = PhoneBooks(dir, scope)
    private fun PhoneBooks.sync() = sync({ box[it] }, { p, t -> box[p] = t })
    private fun says(f: ReadingFile) { box[ReadingFile.PC] = f.toJson() }
    private fun mine() = ReadingFile.parse(box[ReadingFile.PHONE])!!
    private fun until(ok: () -> Boolean) { repeat(250) { if (ok()) return; Thread.sleep(20) }; throw AssertionError("too long") }
    private val server = BookServerInfo(listOf("127.0.0.1"), pc.address.port, "s")

    @Test fun askedForOnThePhone() {
        val p = phone()
        p.get(A); p.sync()
        assertEquals(setOf(A), mine().want)
        assertTrue("Waiting for the PC" in p.coming.value.getValue(A).waits!!)
        says(ReadingFile(server = server)); p.sync()
        until { A in p.have.value && p.coming.value.isEmpty() }
        assertContentEquals(book, p.file(A).readBytes())
        p.sync(); assertEquals(setOf<String>() to setOf(A), mine().want to mine().have)
        assertEquals(setOf(A), phone().have.value)
    }

    /** The PC's address can come just as the phone has given up looking for it: then it looks again. */
    @Test fun thePcTurnsUpAsTheLookingEnds() = repeat(100) { round ->
        box.clear()
        val p = PhoneBooks(java.io.File(dir, "$round").apply { mkdirs() }, scope)
        p.get(A)
        says(ReadingFile(server = server)); p.sync()
        until { A in p.have.value }
    }

    @Test fun aPdfStaysAPdf() {
        book = "%PDF-1.7 and so on".toByteArray()
        val p = phone()
        says(ReadingFile(server = server, send = mapOf(A to 10), contents = mapOf(A to listOf(PdfLine("One", 3))))); p.sync()
        until { A in p.have.value }
        assertEquals("pdf", p.file(A).extension)
        assertEquals(setOf(A), phone().have.value)
        assertEquals("One", p.store.other.value.contents.getValue(A).single().title)
        p.remove(A); assertEquals(emptySet(), phone().have.value)
    }

    @Test fun sentFromThePc() {
        val p = phone()
        says(ReadingFile(server = server, send = mapOf(A to 10))); p.sync()
        until { A in p.have.value }
        p.sync(); assertEquals(mapOf(A to 10L), mine().done)
        // Taken off again: only a new sending brings it back.
        p.remove(A); p.sync(); Thread.sleep(200)
        assertEquals(emptySet(), p.have.value)
        says(ReadingFile(server = server, send = mapOf(A to 20))); p.sync()
        until { A in p.have.value }
    }

    @Test fun takenOffOnThePc() {
        val p = phone()
        p.get(A); says(ReadingFile(server = server)); p.sync()
        until { A in p.have.value }
        // An old wish to take it off doesn't count for a file fetched since.
        says(ReadingFile(server = server, take = mapOf(A to 1000))); p.sync()
        assertEquals(setOf(A), p.have.value)
        says(ReadingFile(server = server, take = mapOf(A to System.currentTimeMillis() + 2000))); p.sync()
        assertEquals(emptySet(), mine().have)
        assertTrue(!p.file(A).exists() && p.coming.value.isEmpty())
    }

    @Test fun saysWhyItWaits() {
        val p = phone()
        says(ReadingFile(server = server.copy(port = 1), send = mapOf(A to 10, B to 10))); p.sync()
        until { p.coming.value.values.count { it.waits?.startsWith("Can't reach the PC") == true } == 2 }
        says(ReadingFile(server = server, send = mapOf(A to 10, B to 10))); p.sync()
        until { A in p.have.value && p.coming.value[B]?.waits?.startsWith("The PC can't find") == true }
        p.remove(B); assertTrue(p.coming.value.isEmpty())
        p.sync(); assertEquals(setOf(A, B), mine().done.keys)
    }

    private companion object { const val A = "00000000000000aa"; const val B = "00000000000000bb" }
}
