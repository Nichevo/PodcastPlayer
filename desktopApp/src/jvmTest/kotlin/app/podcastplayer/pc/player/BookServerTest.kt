package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.pc.AppFiles
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BookServerTest {
    init { AppFiles.dir }

    @Test fun ebooksOnlyForThePhone() {
        val file = File.createTempFile("book", ".epub").also { it.deleteOnExit(); it.writeBytes(ByteArray(300_000) { i -> i.toByte() }) }
        val id = "00000000000000ab"
        val server = BookServer(Books(), 47912)
        try {
            assertNull(server.info())
            server.ebooks = { if (it == id) file else null }
            server.ebooksWanted = { true }
            val info = assertNotNull(server.info())
            fun get(path: String, secret: String = info.secret): HttpURLConnection = (URI("http://127.0.0.1:${info.port}$path").toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                val t = System.currentTimeMillis().toString(); setRequestProperty(BookAuth.TIME, t); setRequestProperty(BookAuth.SIGN, BookAuth.sign(secret, path, t, null))
            }
            assertContentEquals(file.readBytes(), get("/ebook/$id").inputStream.readBytes())
            assertEquals(403, get("/ebook/$id", "guess").responseCode)
            assertEquals(404, get("/ebook/00000000000000cd").responseCode)
            assertEquals(404, get("/ebook/../config.json").responseCode)
        } finally { server.stop() }
    }
}
