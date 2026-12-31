package app.podcastplayer.pc.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** This PC along with HomePods, both pretended. The sound is a slope, so how loud it is tells which place is heard. */
class BothOutTest {
    private fun clock(since: Long, speed: Double = 1.0) = ((System.nanoTime() - since) / 1e9 * AudioEngine.RATE * speed).toLong()

    /** Heard two seconds after the first sound came, as over AirPlay. */
    private class Pods(val at: (Long) -> Long) : SoundOut {
        @Volatile var got = 0L
        @Volatile var first = 0L
        /** What it stood still for, as when the network was too slow. */
        @Volatile var lost = 0L
        override val frames get() = if (first == 0L) 0L else (at(first) - AudioEngine.RATE * START_MS / 1000 - lost).coerceIn(0L, got)
        override fun write(buf: ByteArray, at: Int, size: Int) { if (first == 0L) first = System.nanoTime(); while (got - frames > AudioEngine.RATE * 4) Thread.sleep(5); got += size / 4 }
        override fun drain() {}
        override fun close() {}
    }

    /** A sound card with a clock of its own. */
    private inner class Card(val speed: Double, /** How long it takes until it moves, once it's given sound. */ val slowMs: Int = 0) : SoundOut {
        val all = ByteBuffer.allocate(AudioEngine.RATE * 4 * 20).order(ByteOrder.LITTLE_ENDIAN)
        @Volatile var got = 0L
        /** It counts on from what it had when it ran empty. */
        private var from = 0L
        private var base = 0L
        override val frames: Long @Synchronized get() {
            if (from == 0L) return base
            val n = base + (clock(from, speed) - AudioEngine.RATE * slowMs / 1000L).coerceAtLeast(0).let { if (slowMs == 0) it else it - it % 441 }
            if (n < got) return n
            base = got; from = 0L
            return base
        }
        @Synchronized override fun write(buf: ByteArray, at: Int, size: Int) { frames; if (from == 0L) from = System.nanoTime(); all.put(buf, at, size); got += size / 4 }
        fun heard(): Int = frames.let { if (it == 0L) 0 else all.getShort(((it - 1) * 4).toInt()).toInt() } * SLOPE
        override fun drain() {}
        override fun close() {}
    }

    /** How far apart they are in ms, the PC later being more, looked at from [fromMs] to [toMs]. */
    private fun apart(speed: Double, later: Int, fromMs: Int, toMs: Int, card: Card = Card(speed), during: (Pods) -> Unit = {}): List<Double> {
        val pods = Pods { clock(it) }
        val both = BothOut(pods, { later }) { card }
        thread(isDaemon = true) {
            val b = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
            var n = 0
            runCatching { while (n < AudioEngine.RATE * 14) { for (i in 0 until 4096) { b.putShort(i * 4, (n / SLOPE).toShort()); b.putShort(i * 4 + 2, (n / SLOPE).toShort()); n++ }; both.write(b.array(), 0, b.capacity()) } }
        }
        val start = System.nanoTime()
        fun ms() = (System.nanoTime() - start) / 1_000_000
        while (ms() < fromMs) Thread.sleep(5)
        during(pods)
        val seen = ArrayList<Double>()
        while (ms() < toMs) { seen += (pods.frames - card.heard()) * 1000.0 / AudioEngine.RATE; Thread.sleep(20) }
        both.close()
        return seen
    }

    @Test fun theyStayTogetherWhenTheSoundCardRunsFastOrSlow() {
        // Far worse than real ones: a tenth of a percent is 3.6 s in an hour.
        val runs = listOf(1.001, 0.999).map { speed -> var r = emptyList<Double>(); thread { r = apart(speed, 0, 4_000, 9_000) } to { r } }
        for ((t, r) in runs) { t.join(); val off = r(); assertTrue(off.all { abs(it) < 15 }, "apart by ${off.min()} to ${off.max()} ms") }
    }

    @Test fun thePcCanBeMoved() {
        val runs = listOf(200, -200).map { by -> var r = emptyList<Double>(); by to (thread { r = apart(1.0, by, 4_000, 6_000) } to { r }) }
        for ((by, run) in runs) { run.first.join(); val off = run.second(); assertTrue(off.all { abs(it - by) < 15 }, "$by: ${off.min()} to ${off.max()} ms") }
    }

    @Test fun itFindsThemAgainAfterTheyStoodStill() {
        val off = apart(1.0, 0, 3_500, 6_500) { it.lost = AudioEngine.RATE / 2L }
        assertTrue(off.takeLast(40).all { abs(it) < 15 }, "apart by ${off.takeLast(40).min()} to ${off.takeLast(40).max()} ms")
    }

    /** What came to the sound card, in runs that are each without a gap, a jump or a repeat; how many frames each has. */
    private fun Card.runs(): List<Int> {
        val all = (0 until got.toInt()).map { this.all.getShort(it * 4).toInt() }
        val runs = ArrayList<Int>()
        var n = 0
        // Silence, or a fade, isn't on the slope: only what goes on evenly counts.
        for (i in 441 until all.size step 441) if (all[i - 441] > 0 && all[i] - all[i - 441] in 15..20) n++ else { if (n > 0) runs += n * 441; n = 0 }
        return (runs + n * 441).filter { it > 0 }
    }

    @Test fun startingAgainIsSmoothOnASlowSoundCard() {
        val card = Card(1.0, slowMs = 150)
        val off = apart(1.0, 0, 3_500, 5_500, card)
        assertTrue(off.all { abs(it) < 25 }, "apart by ${off.min()} to ${off.max()} ms")
        assertTrue(card.runs().size == 1, "in pieces of ${card.runs()}")
    }

    @Test fun homePodsThatStartWithAHitchAreNotRepeatedHere() {
        val card = Card(1.0)
        apart(1.0, 0, 2_100, 5_500, card) { pods -> val end = System.nanoTime() + 400_000_000; while (System.nanoTime() < end) { pods.lost += 220; Thread.sleep(5) } }
        assertTrue(card.runs().size <= 2, "in pieces of ${card.runs()}")
    }

    private companion object { const val SLOPE = 25; const val START_MS = 2_000 }
}
