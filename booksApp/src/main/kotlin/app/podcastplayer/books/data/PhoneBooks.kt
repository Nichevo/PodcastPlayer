package app.podcastplayer.books.data

import android.util.Log
import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.reader.BookFile
import app.podcastplayer.core.reader.ReadingFile
import app.podcastplayer.core.reader.ReadingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A book on its way from the PC: how far, or why it waits. */
data class Coming(val fraction: Float = 0f, val waits: String? = null)

/** The book files on this phone, where you are in them, and the ones that come from the PC. */
class PhoneBooks(private val dir: File, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis, private val onChange: () -> Unit = {}) {
    val store = ReadingStore(File(dir, "reading.json"), ReadingFile.PHONE, ReadingFile.PC)
    private val files = File(dir, "ebooks").also { it.mkdirs() }

    private val _have = MutableStateFlow(files.list().orEmpty().filter { it.endsWith(".epub") || it.endsWith(".pdf") }.map { it.substringBeforeLast('.') }.toSet())
    val have: StateFlow<Set<String>> = _have
    private val _coming = MutableStateFlow<Map<String, Coming>>(emptyMap())
    /** What's coming or was asked for. */
    val coming: StateFlow<Map<String, Coming>> = _coming

    init { _coming.value = wanted().associateWith { Coming(waits = WAITS) } }

    fun file(id: String): File = File(files, "$id.pdf").takeIf { it.exists() } ?: File(files, "$id.epub")

    /** What you asked for, and what was sent from the PC. */
    private fun wanted(): Set<String> = store.saved.value.reading.let { r -> r.want + store.other.value.send.filter { (id, at) -> (r.done[id] ?: 0) < at }.keys } - _have.value

    fun get(id: String) {
        store.edit { it.copy(want = it.want + id) }
        _coming.update { it + (id to Coming(waits = if (store.other.value.server == null) WAITS else null)) }
        save()
        fetch()
        onChange()
    }

    /** Doesn't wait for it any more, or takes it off the phone. Where you are in it stays. */
    fun remove(id: String) {
        file(id).delete(); File(files, "$id.part").delete()
        _have.update { it - id }
        over(id)
        onChange()
    }

    private fun over(id: String) {
        store.edit { it.copy(want = it.want - id, have = _have.value, done = store.other.value.send[id]?.let { at -> it.done + (id to at) } ?: it.done) }
        _coming.update { it - id }
        save()
    }

    fun save() { runCatching { store.save() }.onFailure { Log.w("Books", "save", it) } }

    internal fun sync(read: (String) -> String?, write: (String, String) -> Unit) {
        store.sync(read, { path, bytes -> write(path, bytes.decodeToString()) }) {
            val sent = store.other.value.send
            // Taken off on the PC, and not fetched again since.
            store.other.value.take.filter { (id, at) -> id in _have.value && file(id).lastModified() < at }.keys.forEach { id -> file(id).delete(); _have.update { it - id } }
            store.edit { it.copy(have = _have.value, done = it.done.filterKeys { id -> id in sent } + sent.filterKeys { id -> id in _have.value }) }
        }
        if (wanted().isNotEmpty()) again()
    }

    private val turn = Mutex()
    /** Counts the calls of [fetch]: one that comes while a round is ending gets a round of its own. */
    private val asked = AtomicInteger()

    /** Gets what's missing, one after another. */
    fun fetch() {
        asked.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            var got = false
            do {
                if (!turn.tryLock()) break
                val seen = asked.get()
                try {
                    while (true) {
                        val id = wanted().firstOrNull { _coming.value[it]?.waits.let { w -> w == null || w == WAITS } } ?: break
                        val server = store.other.value.server
                        if (server == null) { _coming.update { c -> c + wanted().associateWith { Coming(waits = WAITS) } }; break }
                        _coming.update { it + (id to Coming()) }
                        try { if (load(id, server)) { _have.update { it + id }; over(id); got = true } } catch (e: IOException) {
                            Log.w("Books", "fetch", e)
                            _coming.update { if (id in it) it + (id to Coming(waits = (e as? Waits)?.message ?: "The connection to the PC was lost.")) else it }
                        }
                    }
                } finally { turn.unlock() }
            } while (asked.get() != seen)
            // The PC wants to know what's here.
            if (got) onChange()
        }
    }

    /** Tries everything again that got stuck. */
    fun again() { _coming.update { c -> c.mapValues { (_, v) -> if (v.waits != null) Coming(waits = WAITS) else v } }; fetch() }

    private class Waits(message: String) : IOException(message)

    /** False if it isn't wanted any more. */
    private fun load(id: String, server: BookServerInfo): Boolean {
        val base = server.addresses.firstOrNull { a -> runCatching { probe.newCall(Request.Builder().url("http://$a:${server.port}/").build()).execute().use { it.code == 403 } }.getOrDefault(false) }
            ?: throw Waits("Can't reach the PC. Both need to be on the same Wi-Fi, with PodcastPlayer running on the PC.")
        val path = "/ebook/$id"
        val time = now().toString()
        val part = File(files, "$id.part")
        client.newCall(Request.Builder().url("http://$base:${server.port}$path").header(BookAuth.TIME, time).header(BookAuth.SIGN, BookAuth.sign(server.secret, path, time, null)).build()).execute().use { r ->
            when (r.code) { 200 -> {}; 403 -> throw Waits("The PC refused. Check that the clocks of the phone and the PC are right."); 404 -> throw Waits("The PC can't find the file of this book now."); else -> throw IOException("HTTP ${r.code}") }
            val size = r.body.contentLength()
            var at = 0L
            var told = 0L
            FileOutputStream(part).use { out ->
                r.body.byteStream().use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (id !in wanted()) return false
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); at += n
                        if (now() - told > 200) { told = now(); _coming.update { it + (id to Coming(if (size > 0) at.toFloat() / size else 0f)) } }
                    }
                }
            }
            if (size >= 0 && at != size) throw IOException("It ended early")
        }
        if (!part.renameTo(File(files, if (BookFile.isPdf(part)) "$id.pdf" else "$id.epub"))) throw Waits("Couldn't save the book on the phone.")
        return true
    }

    companion object {
        private const val WAITS = "Waiting for the PC. PodcastPlayer has to be running there."
        private val client: OkHttpClient by lazy { Http.client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }
        private val probe: OkHttpClient by lazy { client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build() }

        /** If a book is on the phone, on its way, or could come: see [LibraryShelf]. */
        fun where(b: LibraryBook, have: Set<String>, coming: Set<String>): String? = b.readable?.id.let { id -> when { b.ebooks.any { it.id in have } -> LibraryShelf.THERE; id == null -> null; id in coming -> LibraryShelf.COMING; else -> LibraryShelf.READY } }
    }
}
