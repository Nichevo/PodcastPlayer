package app.podcastplayer.books

import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.data.Http
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Fetches files straight from the PC over the home network (its BookServer): books and songs. */
class PcLink private constructor(private val base: String, private val secret: String) {
    /** The PC isn't there: worth another try later. */
    class Away(message: String) : IOException(message)

    /** Trying again by itself won't help. */
    class Stuck(message: String) : IOException(message)

    /** It was cancelled while it came in. */
    class Unwanted : IOException()

    /**
     * Fetches [path] into [part], going on from what's there already. [size] is how long it must be, if that's
     * known. [progress] gets the bytes so far. [notReady] and [changed] say why the PC can't give it.
     */
    suspend fun fetch(
        path: String, part: File, size: Long?, wanted: () -> Boolean = { true },
        notReady: String = "Waiting for the PC to get this ready", changed: String = "This was changed on the PC. Waiting for its new details.",
        progress: suspend (Long) -> Unit = {},
    ) {
        if (size == null || part.length() > size) part.delete()
        val have = part.length()
        if (size != null && have == size) return
        val range = if (have > 0) "bytes=$have-" else null
        val time = System.currentTimeMillis().toString()
        val req = Request.Builder().url(base + path)
            .header(BookAuth.TIME, time)
            .header(BookAuth.SIGN, BookAuth.sign(secret, path, time, range))
            .apply { range?.let { header("Range", it) } }
            .build()
        client.newCall(req).execute().use { resp ->
            when (resp.code) {
                200, 206 -> {}
                403 -> throw Stuck("The PC refused. Check that the clocks of the phone and the PC are right.")
                404 -> throw Away(notReady)
                else -> throw IOException("HTTP ${resp.code}")
            }
            val from = if (resp.code == 206) have else 0
            val length = resp.body.contentLength()
            if (size != null && length >= 0 && from + length != size) {
                part.delete()
                throw Away(changed)
            }
            var at = from
            var told = 0L
            FileOutputStream(part, resp.code == 206).use { out ->
                resp.body.byteStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!wanted()) throw Unwanted()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        at += n
                        val now = System.currentTimeMillis()
                        if (now - told > 1000) {
                            told = now
                            progress(at)
                        }
                    }
                }
            }
            if (part.length() != (size ?: length.takeIf { it >= 0 } ?: part.length())) throw IOException("It ended early")
        }
    }

    companion object {
        private val client: OkHttpClient = Http.downloadClient.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        private val probe: OkHttpClient = client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

        const val LOST = "The connection to the PC was lost. Trying again."

        /** Finds the PC at one of the addresses it gave: it can have more than one. */
        suspend fun reach(server: BookServerInfo?): PcLink {
            if (server == null) throw Away("Waiting for the PC. PodcastPlayer has to be running there.")
            for (a in server.addresses) {
                currentCoroutineContext().ensureActive()
                val base = "http://$a:${server.port}"
                // Any answer will do; unsigned, it's "no".
                val ok = runCatching { probe.newCall(Request.Builder().url("$base/").build()).execute().use { it.code == 403 } }.getOrDefault(false)
                if (ok) return PcLink(base, server.secret)
            }
            throw Away("Can't reach the PC. Both need to be on the same Wi-Fi, with PodcastPlayer running on the PC.")
        }
    }
}
