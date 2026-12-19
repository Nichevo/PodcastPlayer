package app.podcastplayer.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What an episode sounds like, one value per second, measured from the episode's own audio
 * (so the listener's volume setting plays no part):
 * - [loudDb]: how loud, in dB below full scale (about -60 quiet .. 0 loudest).
 * - [toneHz]: how bright, as the spectral centroid in Hz (darker voices and music lower).
 * - [voice]: a 12-number fingerprint of the voice (mel cepstrum), used to tell speakers apart.
 * Seconds that couldn't be measured hold NaN.
 */
class SoundProfile(
    val loudDb: FloatArray,
    val toneHz: FloatArray,
    /** [seconds] x [VOICE_DIMS], row by row. */
    val voice: FloatArray,
) {
    val seconds: Int get() = loudDb.size

    fun voiceAt(second: Int): FloatArray = voice.copyOfRange(second * VOICE_DIMS, (second + 1) * VOICE_DIMS)

    /** Share of seconds that were measured. */
    val coverage: Float get() = if (seconds == 0) 0f else loudDb.count { !it.isNaN() }.toFloat() / seconds

    /** Typical loudness of the talking (median of seconds that aren't near-silent). */
    fun typicalLoudDb(): Float = median(loudDb.filter { !it.isNaN() && it > SILENT_DB })

    fun typicalToneHz(): Float = median(toneHz.filterIndexed { i, v -> !v.isNaN() && loudDb[i] > SILENT_DB })

    /** [count] evenly spaced (min, mean, max) summaries of [values], for drawing at any width. */
    fun bins(values: FloatArray, count: Int, fromSec: Int = 0, toSec: Int = seconds): List<Float> {
        if (count <= 0 || toSec <= fromSec) return emptyList()
        val span = (toSec - fromSec).toDouble() / count
        return List(count) { b ->
            val a = fromSec + (b * span).toInt()
            val z = min(toSec, max(a + 1, fromSec + ((b + 1) * span).toInt()))
            var sum = 0.0
            var n = 0
            for (i in a until z) if (i in values.indices && !values[i].isNaN()) { sum += values[i]; n++ }
            if (n == 0) Float.NaN else (sum / n).toFloat()
        }
    }

    fun encode(): ByteArray {
        val n = seconds
        val out = ByteArray(8 + n * (2 + 2 + 2 * VOICE_DIMS))
        var p = 0
        fun putInt(v: Int) { for (s in 24 downTo 0 step 8) out[p++] = (v ushr s).toByte() }
        fun putShort(v: Int) { out[p++] = (v shr 8).toByte(); out[p++] = v.toByte() }
        fun q(v: Float, scale: Float) = if (v.isNaN()) Short.MIN_VALUE.toInt() else (v * scale).roundToInt().coerceIn(-32767, 32767)
        putInt(FORMAT)
        putInt(n)
        for (i in 0 until n) {
            putShort(q(loudDb[i], 100f))
            putShort(q(toneHz[i], 2f))
            for (d in 0 until VOICE_DIMS) putShort(q(voice[i * VOICE_DIMS + d], 500f))
        }
        return out
    }

    companion object {
        const val VOICE_DIMS = 12
        const val SILENT_DB = -50f
        private const val FORMAT = 1

        fun decode(bytes: ByteArray): SoundProfile? {
            if (bytes.size < 8) return null
            var p = 0
            fun int(): Int { var v = 0; repeat(4) { v = (v shl 8) or (bytes[p++].toInt() and 0xFF) }; return v }
            fun short(): Int { val v = ((bytes[p].toInt() shl 8) or (bytes[p + 1].toInt() and 0xFF)).toShort().toInt(); p += 2; return v }
            fun f(v: Int, scale: Float) = if (v == Short.MIN_VALUE.toInt()) Float.NaN else v / scale
            if (int() != FORMAT) return null
            val n = int()
            if (n < 0 || bytes.size < 8 + n * (4 + 2 * VOICE_DIMS)) return null
            val loud = FloatArray(n)
            val tone = FloatArray(n)
            val voice = FloatArray(n * VOICE_DIMS)
            for (i in 0 until n) {
                loud[i] = f(short(), 100f)
                tone[i] = f(short(), 2f)
                for (d in 0 until VOICE_DIMS) voice[i * VOICE_DIMS + d] = f(short(), 500f)
            }
            return SoundProfile(loud, tone, voice)
        }

        internal fun median(v: List<Float>): Float {
            if (v.isEmpty()) return Float.NaN
            val s = v.sorted()
            return s[s.size / 2]
        }
    }
}

/**
 * Measures a [SoundProfile] from 16 kHz mono samples, fed in any chunk sizes with their start time.
 * Cheap enough to run over an hour of audio in seconds: one 512-point FFT per 32 ms.
 */
class SoundAnalyzer(private val rate: Int = 16_000) {
    private val frame = 512
    private val window = FloatArray(frame) { (0.5 - 0.5 * cos(2 * PI * it / (frame - 1))).toFloat() }
    private val mel = MelBank(frame, rate, bands = 24, lowHz = 100.0, highHz = min(7600.0, rate / 2.0 - 1))
    private val re = DoubleArray(frame)
    private val im = DoubleArray(frame)

    // Per second being filled.
    private class Acc {
        var sumSq = 0.0; var n = 0
        var centroidSum = 0.0; var centroidW = 0.0
        val voice = DoubleArray(SoundProfile.VOICE_DIMS); var voiced = 0
    }
    private val seconds = HashMap<Int, Acc>()
    private val pending = FloatArray(frame)
    private var pendingLen = 0
    private var pendingStart = 0L // sample index of pending[0]

    /** Adds [samples] starting at [offsetMs] in the episode. */
    fun add(samples: FloatArray, offsetMs: Long) {
        val startSample = offsetMs * rate / 1000
        if (pendingLen > 0 && startSample != pendingStart + pendingLen) pendingLen = 0 // a gap: drop the partial frame
        if (pendingLen == 0) pendingStart = startSample
        var i = 0
        while (i < samples.size) {
            val take = min(frame - pendingLen, samples.size - i)
            samples.copyInto(pending, pendingLen, i, i + take)
            pendingLen += take
            i += take
            if (pendingLen == frame) {
                analyse(pending, pendingStart)
                pendingStart += frame
                pendingLen = 0
            }
        }
    }

    private fun analyse(x: FloatArray, start: Long) {
        val sec = (start / rate).toInt()
        val acc = seconds.getOrPut(sec) { Acc() }
        var sq = 0.0
        for (k in 0 until frame) { val v = x[k].toDouble(); sq += v * v; re[k] = v * window[k]; im[k] = 0.0 }
        acc.sumSq += sq; acc.n += frame
        val frameDb = 10 * log10(sq / frame + 1e-12)
        if (frameDb < SoundProfile.SILENT_DB) return
        Fft.transform(re, im)
        val half = frame / 2
        val power = DoubleArray(half + 1) { re[it] * re[it] + im[it] * im[it] }
        var c = 0.0; var w = 0.0
        for (k in 1..half) { c += power[k] * k * rate.toDouble() / frame; w += power[k] }
        if (w > 0) { acc.centroidSum += c; acc.centroidW += w }
        val cep = mel.cepstrum(power, SoundProfile.VOICE_DIMS)
        for (d in cep.indices) acc.voice[d] += cep[d]
        acc.voiced++
    }

    /** The profile so far, [totalSeconds] long (seconds never fed stay unmeasured). */
    fun result(totalSeconds: Int = (seconds.keys.maxOrNull() ?: -1) + 1): SoundProfile {
        val n = max(0, totalSeconds)
        val loud = FloatArray(n) { Float.NaN }
        val tone = FloatArray(n) { Float.NaN }
        val voice = FloatArray(n * SoundProfile.VOICE_DIMS) { Float.NaN }
        for ((s, a) in seconds) {
            if (s !in 0 until n || a.n == 0) continue
            loud[s] = (10 * log10(a.sumSq / a.n + 1e-12)).toFloat().coerceAtLeast(-90f)
            if (a.centroidW > 0) tone[s] = (a.centroidSum / a.centroidW).toFloat()
            if (a.voiced > 0) for (d in 0 until SoundProfile.VOICE_DIMS) voice[s * SoundProfile.VOICE_DIMS + d] = (a.voice[d] / a.voiced).toFloat()
        }
        return SoundProfile(loud, tone, voice)
    }
}

/** Triangular mel filters over an FFT's power spectrum, and the cepstrum (DCT of log energies). */
internal class MelBank(fftSize: Int, rate: Int, private val bands: Int, lowHz: Double, highHz: Double) {
    private fun toMel(hz: Double) = 2595 * log10(1 + hz / 700)
    private fun toHz(m: Double) = 700 * (10.0.pow(m / 2595) - 1)
    private val bins: IntArray
    init {
        val lo = toMel(lowHz); val hi = toMel(highHz)
        bins = IntArray(bands + 2) { i -> ((fftSize + 1) * toHz(lo + (hi - lo) * i / (bands + 1)) / rate).toInt() }
    }

    fun cepstrum(power: DoubleArray, dims: Int): DoubleArray {
        val logE = DoubleArray(bands) { b ->
            val a = bins[b]; val c = bins[b + 1]; val z = bins[b + 2]
            var e = 0.0
            for (k in a until c) if (k < power.size && c > a) e += power[k] * (k - a).toDouble() / (c - a)
            for (k in c until z) if (k < power.size && z > c) e += power[k] * (z - k).toDouble() / (z - c)
            ln(e + 1e-10)
        }
        // c1..c[dims]: c0 is overall loudness, which says nothing about whose voice it is.
        return DoubleArray(dims) { d ->
            val n = d + 1
            var s = 0.0
            for (b in 0 until bands) s += logE[b] * cos(PI * n * (b + 0.5) / bands)
            s * sqrt(2.0 / bands)
        }
    }
}

/** In-place radix-2 FFT. */
internal object Fft {
    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
