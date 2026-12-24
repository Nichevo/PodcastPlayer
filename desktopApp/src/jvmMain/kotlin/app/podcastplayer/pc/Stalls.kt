package app.podcastplayer.pc

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Java's web client only times a request until the reply begins. A connection that dies after that
 * (the PC slept, the Wi-Fi dropped) never says so, and whoever is reading waits for good: the phone
 * sync or the helper stood still until the app was started again. A reply read through [guard]
 * ends with an error once nothing has come in for a minute.
 */
object Stalls {
    private const val LIMIT_MS = 60_000L
    private val reading = ConcurrentHashMap.newKeySet<Guarded>()

    init {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "stalled-replies").apply { isDaemon = true } }
            .scheduleWithFixedDelay({ endStalled(LIMIT_MS) }, 5, 5, TimeUnit.SECONDS)
    }

    fun guard(body: InputStream): InputStream = Guarded(body).also { reading += it }

    /** Closes the replies that have been waited on for longer than [limitMs]. */
    internal fun endStalled(limitMs: Long) {
        val now = System.currentTimeMillis()
        for (g in reading) if (g.waitingSince != 0L && now - g.waitingSince > limitMs) {
            g.stalled = true
            runCatching { g.close() }
        }
    }

    private class Guarded(body: InputStream) : FilterInputStream(body) {
        /** When the read that's waiting now began; 0 between reads. */
        @Volatile var waitingSince = 0L
        @Volatile var stalled = false

        override fun read(): Int = timed { super.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = timed { super.read(b, off, len) }

        private inline fun timed(read: () -> Int): Int {
            waitingSince = System.currentTimeMillis()
            try {
                return read()
            } catch (e: IOException) {
                throw if (stalled) IOException("The connection stopped sending", e) else e
            } finally {
                waitingSince = 0
            }
        }

        override fun close() {
            reading -= this
            super.close()
        }
    }
}
