package app.podcastplayer.core

import app.podcastplayer.core.music.Tempo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Beats of a known speed, measured. */
class TempoTest {
    private val rate = Tempo.RATE

    /** Bass drum on 1 and 3, snare on 2 and 4, a hi-hat every half beat, and a chord that changes each bar. */
    private fun band(bpm: Double, seconds: Int = 60, sloppy: Double = 0.0): ShortArray {
        val random = Random(7)
        val out = DoubleArray(seconds * rate)
        fun hit(at: Double, length: Double, sound: (Double) -> Double) {
            val from = ((at + (random.nextDouble() - 0.5) * sloppy) * rate).toInt().coerceAtLeast(0)
            for (i in 0 until (length * rate).toInt()) if (from + i < out.size) out[from + i] += sound(i.toDouble() / rate)
        }
        val beat = 60 / bpm
        var n = 0
        while (n * beat < seconds) {
            val at = n * beat
            if (n % 2 == 0) hit(at, 0.2) { t -> 0.6 * sin(2 * PI * 60 * t) * exp(-t * 18) } else hit(at, 0.15) { t -> 0.3 * (random.nextDouble() * 2 - 1) * exp(-t * 25) }
            for (h in 0..1) hit(at + h * beat / 2, 0.04) { t -> 0.08 * (random.nextDouble() * 2 - 1) * exp(-t * 90) }
            if (n % 4 == 0) { val f = listOf(220.0, 174.6, 196.0, 146.8)[n / 4 % 4]; hit(at, 4 * beat) { t -> 0.1 * (sin(2 * PI * f * t) + sin(2 * PI * f * 1.5 * t)) } }
            n++
        }
        return ShortArray(out.size) { (out[it].coerceIn(-1.0, 1.0) * 32000).toInt().toShort() }
    }

    @Test
    fun countsTheBeats() {
        val wrong = ArrayList<String>()
        for (bpm in listOf(66.0, 72.0, 81.05, 90.0, 100.0, 111.3, 120.0, 128.0, 140.0, 150.0)) {
            val got = Tempo.of(band(bpm))
            if (got == null || abs(got - bpm) > 0.6) wrong += "$bpm measured as $got"
        }
        assertTrue(wrong.isEmpty(), "$wrong")
        val byHand = Tempo.of(band(104.0, sloppy = 0.03))
        assertTrue(byHand != null && abs(byHand - 104) < 1.5, "104 by hand measured as $byHand")
    }

    @Test
    fun noBeat() {
        assertNull(Tempo.of(ShortArray(60 * rate)), "silence")
        assertNull(Tempo.of(ShortArray(60 * rate) { (sin(2 * PI * 220 * it / rate) * 9000).toInt().toShort() }), "one long tone")
        assertNull(Tempo.of(ShortArray(100)), "next to nothing")
        val random = Random(3)
        assertNull(Tempo.of(ShortArray(60 * rate) { (random.nextDouble() * 9000).toInt().toShort() }), "noise")
    }
}
