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
 * The sound card is kept running, with silence while the HomePods aren't heard yet: so it's never started, moved or
 * repeated in the middle of the sound.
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
        var l = open()
        /** Given to the sound card, silence too, and the place in the sound that comes next; none while it's silent. */
        var given = 0L
        var next = -1.0
        /** How far the PC is ahead of the HomePods, evened out. */
        var ahead = 0.0
        var loud = 0f
        var moved = 0L
        var since = System.nanoTime()
        /** What the HomePods are ahead of the sound card's count, lately: it stays the same while both run evenly. */
        val lately = ArrayDeque<Double>()
        var podsAt = 0L
        /** For how many steps they've both been running without being even enough. */
        var waited = 0
        val out = ByteArray(STEP * 4)
        while (!closed) {
            val played = l.frames
            val now = System.nanoTime()
            if (played != moved || given == played) { moved = played; since = now }
            if (now - since > STUCK_NS) {
                // A sound card can stop for good without saying so, see [AudioEngine]. Closing it can hang as well.
                l.let { old -> thread(isDaemon = true) { old.close() } }
                l = open()
                given = 0; moved = 0; next = -1.0; loud = 0f; since = now
                lately.clear()
                continue
            }
            if (given - played > WAITING) { Thread.sleep(5); continue }
            val pods = this.pods.frames
            if (pods == podsAt || played == 0L) lately.clear() else {
                lately += (pods - played).toDouble()
                if (lately.size > EVEN) lately.removeFirst()
            }
            podsAt = pods
            // What comes next will be heard once all that waits at the sound card was.
            val later = laterMs() * (AudioEngine.RATE / 1000.0)
            var step = 1.0
            var to = 0f
            if (next >= 0) {
                val off = next - (pods + (given - played) - later)
                ahead += (off - ahead) * 0.05
                step = 1 - (ahead / (AudioEngine.RATE * 2)).coerceIn(-MOST, MOST)
                // Too far apart to catch up: it goes silent, and comes in again at the right place.
                if (abs(ahead) < JUMP) to = 1f
            } else if (lately.size == EVEN && lately.max() - lately.min() < STEADY * (1 + waited++ / 50)) {
                val at = lately.average() + given - later
                if (at >= 0) { next = at; ahead = 0.0; waited = 0; to = 1f }
            }
            // The HomePods stand still before there's anything, or all of it was played.
            if (next < 0 || !take(out, next, step)) { out.fill(0); next = -1.0; loud = 0f } else {
                val was = loud
                loud = if (to > loud) minOf(to, loud + 0.1f) else maxOf(to, loud - 0.34f)
                PcVolume.apply(out, 0, out.size, was, loud)
                next = if (loud == 0f) -1.0 else next + STEP * step
                if (loud == 0f) lately.clear()
            }
            l.write(out, 0, out.size)
            given += STEP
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
        /** The PC comes in once both have run evenly for this many steps, of 10 ms each: when they start, they don't. */
        const val EVEN = 20
        const val STEADY = AudioEngine.RATE * 0.025
        /** Further apart than this, the PC jumps to the right place instead of catching up. */
        const val JUMP = AudioEngine.RATE * 0.04
        const val MOST = 0.003
        const val STUCK_NS = 2_500_000_000L
    }
}
