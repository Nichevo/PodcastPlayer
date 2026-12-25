package app.podcastplayer.pc.player

import app.podcastplayer.core.clips.ByteArrayReader
import app.podcastplayer.core.clips.Mp3Frames
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An episode on the web, to be played from its middle. A podcast's link leads through several sites that count
 * listeners before it reaches the file, and ffmpeg goes through all of them again for every jump in the file. Here they
 * are followed once, and three small pieces of the file show whether its bit rate is constant, as in most podcasts.
 * Then it's known at which byte a time begins, and the file is read from there.
 */
class WebAudio(val link: String) {
    /** The file the link led to: its own address and size, and the byte its sound begins at. */
    private class Found(val address: URI, val size: Long, val soundAt: Long, val sound: Mp3Frames.Piece?) {
        fun byteAt(ms: Long): Long? = sound?.bytesBefore(ms)?.let { soundAt + it }?.takeIf { it < size }
    }

    private var found: Found? = null
    /** The bit rate was seen to stay the same up to here. */
    private var steadyToMs = 0L

    /** Where ffmpeg can open the file: past the counting sites, if they have been followed. */
    val address: String @Synchronized get() = found?.address?.toString() ?: link

    /**
     * The file from where [atMs] begins, or null if ffmpeg has to find that place itself. [wanted] turns false once a
     * pause or another jump has made this one pointless.
     */
    @Synchronized
    fun from(atMs: Long, wanted: () -> Boolean): Rest? {
        if (!wanted()) return null
        // An address that ffmpeg is going to open has to be fresh: many of them work for a few hours only.
        found?.takeIf { it.sound?.frameBytes != null }?.let { known ->
            try {
                return open(known, atMs)
            } catch (_: Exception) {
                // Run out, most likely. The link leads to a new one.
            }
        }
        found = null
        steadyToMs = 0
        return try {
            open(look().also { found = it }, atMs)
        } catch (_: Exception) { // No connection, or something wrong with the link. ffmpeg will say what.
            found = null
            null
        }
    }

    private fun look(): Found {
        val first = ask(Net.address(link), 0, PIECE)
        val bytes = first.bytes()
        // The sound begins after the ID3 tag, which can be large, with the cover in it.
        val tag = Mp3Frames.id3Size(ByteArrayReader(bytes))
        val inside = tag + PIECE / 2 <= bytes.size
        val sound = if (inside) Mp3Frames.piece(bytes, tag.toInt()) else Mp3Frames.piece(ask(first.address, tag, PIECE).bytes())
        return Found(first.address, first.size, (if (inside) 0 else tag) + (sound?.start ?: 0), sound)
    }

    private fun open(f: Found, atMs: Long): Rest? {
        if (atMs > steadyToMs) {
            // An ad that was joined on can have another bit rate. Then the place would be off.
            for (ms in listOf(atMs / 2, atMs)) {
                val there = Mp3Frames.piece(ask(f.address, f.byteAt(ms) ?: return null, PIECE).bytes())
                if (there?.frameMs != f.sound?.frameMs || there?.frameBytes != f.sound?.frameBytes) return null
            }
            steadyToMs = atMs
        }
        val at = f.byteAt(atMs) ?: return null
        val reply = ask(f.address, at)
        return Rest(reply.address, reply.size, at, reply.http)
    }

    /** The answer to [ask]: where it came from in the end, and the [size] of the whole file. */
    private class Reply(val address: URI, val http: HttpURLConnection, val size: Long) {
        fun bytes(): ByteArray = http.inputStream.use { it.readNBytes(PIECE) }
    }

    /** The server answered, but not with the bytes that were asked for. */
    private class Refused(code: Int) : IOException("HTTP $code")

    /** Asks for [length] bytes of the file from byte [from] on, or for all the rest. */
    private fun ask(address: URI, from: Long, length: Int? = null): Reply {
        var at = address
        repeat(10) {
            val http = at.toURL().openConnection() as? HttpURLConnection ?: throw IOException("Not a web address")
            http.instanceFollowRedirects = false // Followed by hand: podcast hosts hop between https and http.
            http.connectTimeout = 10_000
            http.readTimeout = 15_000
            http.setRequestProperty("User-Agent", "PodcastPlayer")
            http.setRequestProperty("Accept", "*/*")
            http.setRequestProperty("Range", "bytes=$from-" + (length?.let { from + it - 1 } ?: ""))
            val code = http.responseCode
            val next = http.getHeaderField("Location")
            if (code in 300..399 && next != null) {
                http.inputStream.close()
                at = at.resolve(Net.address(next))
                return@repeat
            }
            val size = http.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
            if (code != HttpURLConnection.HTTP_PARTIAL || size == null) {
                http.disconnect()
                throw Refused(code)
            }
            return Reply(at, http, size)
        }
        throw IOException("Too many redirects")
    }

    /**
     * The rest of a file, from byte [at] on. When the connection breaks or goes quiet, a new one goes on where it
     * stopped. After two minutes without success it is given up as [lost].
     */
    inner class Rest internal constructor(private var file: URI, private var size: Long, private var at: Long, first: HttpURLConnection) : InputStream() {
        private var http: HttpURLConnection? = first
        private val stopped = CountDownLatch(1)

        @Volatile var lost = false
            private set

        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            var wait = 0L
            while (at < size) {
                if (stopped.await(wait, TimeUnit.MILLISECONDS)) throw IOException("Not wanted any more")
                try {
                    val n = (http ?: again().also { http = it }).inputStream.read(buf, off, len)
                    if (n > 0) { at += n; return n }
                } catch (_: Exception) {
                    // Tried again below.
                }
                drop()
                if (wait > 60_000) { lost = true; throw IOException("The connection was lost") }
                wait = wait * 2 + 1_000 // 1, 3, 7, 15, 31 and 63 seconds
            }
            return -1
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        private fun again(): HttpURLConnection {
            val reply = try { ask(file, at) } catch (_: Refused) { ask(Net.address(link), at) }
            file = reply.address
            size = reply.size // The link can lead to another copy by now, with other ads in it.
            return reply.http
        }

        /** Tells whoever is reading to end. Returns at once, which [close] may not when a read is waiting. */
        fun stop() = stopped.countDown()

        override fun close() {
            stop()
            drop()
        }

        private fun drop() {
            http?.let { runCatching { it.disconnect() } }
            http = null
        }
    }

    private companion object {
        /** Enough for a dozen frames at the highest bit rate. */
        const val PIECE = 16 * 1024
    }
}
