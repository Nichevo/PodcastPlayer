package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookFiles
import app.podcastplayer.core.books.BookServerInfo
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/** How far a book is on its way to the phone. */
data class Sending(val fraction: Float, val at: Long)

/**
 * Hands books to the phone over the home network. It only starts once a book is to be sent (that's
 * when Windows asks about its firewall), and only answers for books that were chosen, to requests
 * signed with the secret the phone gets through Dropbox.
 */
class BookServer(private val books: Books, private val firstPort: Int = 47812) {
    private var server: HttpServer? = null
    private val _sending = MutableStateFlow<Map<String, Sending>>(emptyMap())
    val sending: StateFlow<Map<String, Sending>> = _sending
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** Starts it if a book is to be sent, and says where it is; null while there's no need. */
    @Synchronized
    fun info(): BookServerInfo? {
        if (server == null && books.sendingWanted) start()
        val s = server ?: return null
        return BookServerInfo(addresses(), s.address.port, books.secret)
    }

    private fun start() {
        // The same port each time if it's free, so that the firewall's rule keeps fitting.
        for (port in listOf(firstPort, firstPort + 1, firstPort + 2, 0)) {
            val s = runCatching { HttpServer.create(InetSocketAddress(port), 0) }.getOrNull() ?: continue
            s.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "book-server").apply { isDaemon = true } }
            s.createContext("/") { ex ->
                try { handle(ex) } catch (_: Exception) { /* The phone went out of reach; it asks for the rest later. */ } finally { ex.close() }
            }
            s.start()
            server = s
            _error.value = null
            return
        }
        _error.value = "Couldn't open a port for the phone"
    }

    @Synchronized
    fun stop() { server?.stop(0); server = null }

    /** This PC's addresses at home, the likeliest first. */
    private fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { n -> if (VIRTUAL.containsMatchIn("${n.name} ${n.displayName}")) 1 else 0 }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
            .map { it.hostAddress }.distinct().take(6).toList()
    }.getOrDefault(emptyList())

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.rawPath
        val range = ex.requestHeaders.getFirst("Range")
        val head = ex.requestHeaders
        if (ex.requestMethod != "GET" || !BookAuth.allowed(books.secret, path, head.getFirst(BookAuth.TIME), range, head.getFirst(BookAuth.SIGN), System.currentTimeMillis())) {
            return ex.sendResponseHeaders(403, -1)
        }
        val m = PATH.matchEntire(path) ?: return ex.sendResponseHeaders(404, -1)
        val id = m.groupValues[1]
        val index = m.groupValues[2].toInt()
        val book = books.book(id)
        val file = books.files(id).getOrNull(index)
        if (book == null || file == null || !books.data.value.wanted(id) || !BookFiles.ID.matches(id) || !file.exists()) return ex.sendResponseHeaders(404, -1)
        val length = file.length()
        val start = range?.let { Regex("""bytes=(\d+)-""").matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        if (start >= length) {
            ex.responseHeaders.add("Content-Range", "bytes */$length")
            return ex.sendResponseHeaders(416, -1)
        }
        ex.responseHeaders.add("Content-Type", "application/octet-stream")
        if (start > 0) ex.responseHeaders.add("Content-Range", "bytes $start-${length - 1}/$length")
        ex.sendResponseHeaders(if (start > 0) 206 else 200, length - start)
        val before = book.parts.take(index).sumOf { it.bytes }
        val whole = book.bytes.coerceAtLeast(1)
        RandomAccessFile(file, "r").use { f ->
            f.seek(start)
            val buf = ByteArray(256 * 1024)
            var at = start
            var told = 0L
            while (at < length) {
                val n = f.read(buf, 0, minOf(buf.size.toLong(), length - at).toInt())
                if (n < 0) break
                ex.responseBody.write(buf, 0, n)
                at += n
                val now = System.currentTimeMillis()
                if (now - told > 500 || at == length) {
                    told = now
                    val part = ((before + at).toFloat() / whole).coerceIn(0f, 1f)
                    _sending.update { it + (id to Sending(part, now)) }
                }
            }
        }
    }

    private companion object {
        val PATH = Regex("""/book/([0-9a-f]{16})/(\d{1,4})""")
        val VIRTUAL = Regex("virtual|vethernet|vmware|hyper-v|docker|wsl|vpn|tailscale|zerotier|tap|tun", RegexOption.IGNORE_CASE)
    }
}
