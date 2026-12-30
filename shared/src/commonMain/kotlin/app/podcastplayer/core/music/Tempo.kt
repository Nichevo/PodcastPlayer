package app.podcastplayer.core.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Measures how many beats a minute a song has: where something new sounds in it, and how regularly that comes back.
 * A song can be counted at half or twice the speed too; the count nearest to how people usually tap along is taken.
 */
object Tempo {
    val RANGE = 40.0..250.0
    /** What [of] wants its sound at. */
    const val RATE = 11_025

    private const val HOP = 110
    private const val SIZE = 512
    private const val FPS = RATE.toDouble() / HOP
    private const val BANDS = 24

    /** Null when nothing in it keeps a beat. */
    fun of(pcm: ShortArray): Double? {
        val loud = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size.coerceAtLeast(1)) / 32768
        if (loud < 0.0005) return null
        val flux = onsets(pcm, 0.1 / loud)
        if (flux.size < FPS * 10) return null
        val most = minOf(flux.size / 2, (FPS * 60 / RANGE.start * 4).toInt() + 2)
        val same = alike(flux, most)
        if (same[0] <= 0) return null
        fun at(lag: Double): Double { val i = lag.toInt(); return if (i + 1 >= same.size) 0.0 else same[i] + (same[i + 1] - same[i]) * (lag - i) }
        // A beat comes back after one, two, three and four beats.
        fun comb(bpm: Double): Double { val lag = FPS * 60 / bpm; return (1..4).sumOf { k -> at(lag * k) } / 4 }
        fun usual(bpm: Double) = exp(-0.5 * (ln(bpm / 112) / ln(2.0) / 1.2).pow(2))
        val tries = generateSequence(RANGE.start) { it * 1.0025 }.takeWhile { it <= RANGE.endInclusive }.toList()
        // Squared, so that a beat with something weaker halfway counts as one beat and not as two.
        val best = tries.maxBy { comb(it).coerceAtLeast(0.0).pow(2) * usual(it) }
        if (comb(best) < 0.06) return null
        // Many beats further on, a small difference shows.
        val lag = FPS * 60 / best
        val far = generateSequence(1) { it * 2 }.takeWhile { lag * it + it < most }.last()
        var fine = lag
        var step = 1
        while (step <= far) {
            val near = generateSequence(fine - 0.6 / step) { it + 0.05 / step }.takeWhile { it <= fine + 0.6 / step }
            fine = near.maxBy { l -> at(l * step) - abs(l - fine) * 1e-6 }
            step *= 2
        }
        return (FPS * 60 / fine).takeIf { it in RANGE }?.let { kotlin.math.round(it * 10) / 10 }
    }

    /** How much new sound there is at each moment, above what's usual around it. */
    private fun onsets(pcm: ShortArray, gain: Double): DoubleArray {
        val n = (pcm.size - SIZE) / HOP + 1
        if (n < 2) return DoubleArray(0)
        val window = DoubleArray(SIZE) { 0.5 - 0.5 * cos(2 * PI * it / SIZE) }
        val edges = IntArray(BANDS + 1) { b -> (2 * (SIZE / 4.0).pow(b.toDouble() / BANDS)).toInt().coerceAtMost(SIZE / 2) + b / 3 }.also { e -> for (i in 1..BANDS) e[i] = maxOf(e[i], e[i - 1] + 1).coerceAtMost(SIZE / 2) }
        val re = DoubleArray(SIZE)
        val im = DoubleArray(SIZE)
        var was = DoubleArray(BANDS)
        var now = DoubleArray(BANDS)
        val out = DoubleArray(n)
        for (t in 0 until n) {
            for (i in 0 until SIZE) { re[i] = pcm[t * HOP + i] / 32768.0 * gain * window[i]; im[i] = 0.0 }
            fft(re, im)
            for (b in 0 until BANDS) {
                var sum = 0.0
                for (i in edges[b] until edges[b + 1]) sum += sqrt(re[i] * re[i] + im[i] * im[i])
                now[b] = ln(1 + sum)
                if (t > 0) out[t] += (now[b] - was[b]).coerceAtLeast(0.0)
            }
            val x = was; was = now; now = x
        }
        val wide = (FPS / 2).toInt()
        val sums = DoubleArray(n + 1)
        for (t in 0 until n) sums[t + 1] = sums[t] + out[t]
        val clean = DoubleArray(n) { t -> val a = maxOf(0, t - wide); val b = minOf(n, t + wide + 1); (out[t] - (sums[b] - sums[a]) / (b - a)).coerceAtLeast(0.0) }
        // A beat that's a hundredth of a second early or late is still that beat.
        // One long tone, or silence: nothing starts anywhere.
        if (clean.sortedArray()[n * 97 / 100] < 0.5) return DoubleArray(0)
        val soft = DoubleArray(n) { t -> var s = 0.0; for (k in -3..3) if (t + k in 0 until n) s += clean[t + k] * SOFT[k + 3]; s }
        val mean = soft.average()
        return DoubleArray(n) { soft[it] - mean }
    }
    private val SOFT = DoubleArray(7) { exp(-0.5 * ((it - 3) / 1.3).pow(2)) }

    /** How much it's like itself so many steps later, from 0 to 1. */
    private fun alike(x: DoubleArray, most: Int): DoubleArray {
        val whole = x.sumOf { it * it } / x.size
        return DoubleArray(most) { lag -> var s = 0.0; for (i in 0 until x.size - lag) s += x[i] * x[i + lag]; if (whole <= 1e-12) 0.0 else s / (x.size - lag) / whole }
    }

    private val COS = DoubleArray(SIZE / 2) { cos(2 * PI * it / SIZE) }
    private val SIN = DoubleArray(SIZE / 2) { sin(2 * PI * it / SIZE) }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        var j = 0
        for (i in 1 until SIZE) {
            var bit = SIZE shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val r = re[i]; re[i] = re[j]; re[j] = r; val m = im[i]; im[i] = im[j]; im[j] = m }
        }
        var len = 2
        while (len <= SIZE) {
            val half = len / 2
            val step = SIZE / len
            for (i in 0 until SIZE step len) for (k in 0 until half) {
                val c = COS[k * step]; val s = -SIN[k * step]
                val a = i + k; val b = a + half
                val r = re[b] * c - im[b] * s; val m = re[b] * s + im[b] * c
                re[b] = re[a] - r; im[b] = im[a] - m; re[a] += r; im[a] += m
            }
            len *= 2
        }
    }
}
