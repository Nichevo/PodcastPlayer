package app.podcastplayer.pc.player

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * HomePods and this PC at the same time. The HomePods lead, since they can't be hurried: the same sound is kept here
 * until they're heard, and then also goes to the sound card. Their clocks don't run equally fast, so the PC is played
 * a tiny bit faster or slower all the time (at most 0.3 %, which can't be heard) to stay with them.
 *
 * [laterMs] moves the PC against the HomePods: what the sound card says it has played can still be on its way, for one
 * to a wireless headset.
 */
class BothOut(private val pods: SoundOut, private val laterMs: () -> Int, private val trouble: (String) -> Unit = {}, private val card: () -> SoundOut) : SoundOut {
    /** The last seconds that were written, for the PC to take from: frame n is at n modulo its size. */
    private val kept = ByteArray(KEEP * 4)
    private var written = 0L
    @Volatile private var closed = false
    private var line: SoundOut? = null

    init { thread(isDaemon = true, name = "pc with homepods") { runCatching { along() }.onFailure { if (!closed) trouble("This PC can't play along: ${it.message}") } } }

    override val frames: Long get() = pods.frames
    override val problem: String? get() = pods.problem

    override fun write(buf: ByteArray, at: Int, size: Int) {
        synchronized(kept) {
            var from = at
            while (from < at + size) {
                val to = ((written % KEEP) * 4).toInt()
                val n = minOf(kept.size - to, at + size - from)
                System.arraycopy(buf, from, kept, to, n)
                from += n
                written += n / 4
            }
        }
        // It waits here when enough is on its way, so nothing that's still needed is written over.
        pods.write(buf, at, size)
    }

    override fun drain() {
        pods.drain()
        laterMs().let { if (it > 0) Thread.sleep(it.toLong()) }
    }

    override fun close() {
        closed = true
        synchronized(this) { line?.close(); line = null }
        pods.close()
    }

    private fun open(): SoundOut = card().also { synchronized(this) { if (closed) { it.close(); throw IOException("closed") }; line = it } }

    private fun along() {
        while (!closed && pods.frames == 0L) Thread.sleep(5)
        if (closed) return
        var l = open()
        /** Given to the sound card, and the place in the sound that comes next. */
        var given = 0L
        var next = -1.0
        /** How far the PC is ahead of the HomePods, evened out. */
        var ahead = 0.0
        var moved = 0L
        var since = System.nanoTime()
        val out = ByteArray(STEP * 4)
        while (!closed) {
            val played = l.frames
            val now = System.nanoTime()
            if (played != moved || given == played) { moved = played; since = now }
            if (now - since > STUCK_NS) {
                // A sound card can stop for good without saying so, see [AudioEngine]. Closing it can hang as well.
                l.let { old -> thread(isDaemon = true) { old.close() } }
                l = open()
                given = 0; moved = 0; next = -1.0; since = now
                continue
            }
            if (given - played > WAITING) { Thread.sleep(5); continue }
            // What comes next will be heard once all that waits at the sound card was.
            val wanted = pods.frames + (given - played) - laterMs() * (AudioEngine.RATE / 1000.0)
            val off = next - wanted
            ahead = if (next < 0 || abs(off - ahead) > JUMP) off else ahead + (off - ahead) * 0.05
            if (next < 0 || abs(ahead) > JUMP) { next = wanted.coerceAtLeast(0.0); ahead = 0.0 }
            val step = 1 - (ahead / (AudioEngine.RATE * 2)).coerceIn(-MOST, MOST)
            // The HomePods stand still, or all of it was played.
            if (wanted < 0 || !take(out, next, step)) { Thread.sleep(5); continue }
            l.write(out, 0, out.size)
            given += STEP
            next += STEP * step
        }
    }

    /** Fills [out] with the sound from [from] on, [step] frames of it for each one; false if it isn't all there. */
    private fun take(out: ByteArray, from: Double, step: Double): Boolean = synchronized(kept) {
        val last = (from + STEP * step).toLong() + 1
        if (last >= written || from < written - KEEP) return false
        val all = ByteBuffer.wrap(kept).order(ByteOrder.LITTLE_ENDIAN)
        val to = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until STEP) {
            val x = from + i * step
            val n = x.toLong()
            val a = ((n % KEEP) * 4).toInt()
            val b = (((n + 1) % KEEP) * 4).toInt()
            for (c in 0..2 step 2) to.putShort(i * 4 + c, (all.getShort(a + c) + (all.getShort(b + c) - all.getShort(a + c)) * (x - n)).roundToInt().toShort())
        }
        true
    }

    private companion object {
        /** More than HomePods are sent ahead, and than the PC can be moved. */
        const val KEEP = AudioEngine.RATE * 10
        const val STEP = 441
        const val WAITING = AudioEngine.RATE / 8
        /** Further apart than this, the PC jumps to the right place instead of catching up. */
        const val JUMP = AudioEngine.RATE * 0.04
        const val MOST = 0.003
        const val STUCK_NS = 2_500_000_000L
    }
}
