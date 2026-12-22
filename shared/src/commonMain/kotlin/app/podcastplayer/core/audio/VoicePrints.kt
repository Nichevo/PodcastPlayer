package app.podcastplayer.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The speaker recognition model behind [VoicePrints]: WeSpeaker's CAM++ trained on VoxCeleb
 * (CC BY 4.0). It turns a couple of seconds of speech into a voiceprint: numbers that are
 * close together for the same person and far apart for different people, however alike they sound.
 * Downloaded once, then runs on the device.
 */
object VoiceModel {
    const val FILE_NAME = "wespeaker-voxceleb-campplus-lm.onnx"
    const val URL = "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/wespeaker_en_voxceleb_CAM%2B%2B_LM.onnx"
    const val SHA256 = "0be5daa2973ccf935ff75016ac908e78a2b8bba6b0d92a4d51474a6f4e767704"
    const val BYTES = 29_281_678L
}

/** Turns speech features ([VoiceFeatures], frame by frame) into a voiceprint. */
fun interface VoiceEmbedder {
    fun embed(features: FloatArray, frames: Int): FloatArray
}

/**
 * An episode's voiceprints: one per [WINDOW_MS] of audio, each of length 1, or null where
 * it was too quiet to tell.
 */
class VoicePrints(val prints: List<FloatArray?>) {
    fun encode(): ByteArray {
        val dims = prints.firstNotNullOfOrNull { it?.size } ?: 0
        val out = ByteArray(HEADER + prints.size * (1 + dims))
        var p = 0
        fun putInt(v: Int) { for (s in 24 downTo 0 step 8) out[p++] = (v ushr s).toByte() }
        putInt(FORMAT)
        putInt(dims)
        putInt(prints.size)
        for (v in prints) {
            if (v == null) { p += 1 + dims; continue }
            out[p++] = 1
            // A byte per number is plenty: only the direction matters, so each print has its own scale.
            val top = v.maxOf { abs(it) }.coerceAtLeast(1e-9f)
            for (x in v) out[p++] = (x / top * 127).roundToInt().toByte()
        }
        return out
    }

    companion object {
        const val WINDOW_MS = 2_000L
        private const val FORMAT = 1
        private const val HEADER = 12

        fun decode(bytes: ByteArray): VoicePrints? {
            if (bytes.size < HEADER) return null
            var p = 0
            fun int(): Int { var v = 0; repeat(4) { v = (v shl 8) or (bytes[p++].toInt() and 0xFF) }; return v }
            if (int() != FORMAT) return null
            val dims = int()
            val n = int()
            if (dims < 0 || n < 0 || bytes.size.toLong() != HEADER + n.toLong() * (1 + dims)) return null
            return VoicePrints(List(n) {
                val there = bytes[p++].toInt() == 1
                val v = if (there) unit(FloatArray(dims) { d -> bytes[p + d].toFloat() }) else null
                p += dims
                v
            })
        }

        internal fun unit(v: FloatArray): FloatArray {
            var s = 0.0
            for (x in v) s += x * x
            val len = sqrt(s).toFloat()
            return if (len > 0f) FloatArray(v.size) { v[it] / len } else v
        }
    }
}

/** Makes [VoicePrints] from 16 kHz mono samples, fed in any chunk sizes with their start time. */
class VoicePrintMaker(private val embedder: VoiceEmbedder) {
    private val rate = VoiceFeatures.RATE
    private val size = (VoicePrints.WINDOW_MS * rate / 1000).toInt()
    private val features = VoiceFeatures()
    private val window = FloatArray(size)
    private var filled = 0
    private var next = -1L // sample index expected next
    private val prints = HashMap<Int, FloatArray>()
    private var count = 0

    fun add(samples: FloatArray, offsetMs: Long) {
        val start = offsetMs * rate / 1000
        // Rounding the time to a millisecond can shift it by a few samples; anything more is a gap.
        var at = if (next >= 0 && abs(start - next) <= rate / 1000) next else start.also { filled = 0 }
        var i = 0
        while (i < samples.size) {
            val inWindow = (at % size).toInt()
            val take = min(size - inWindow, samples.size - i)
            // A window entered part way (after a gap) is skipped.
            if (inWindow == filled) {
                samples.copyInto(window, filled, i, i + take)
                filled += take
            }
            i += take
            at += take
            if (at % size == 0L) {
                val index = (at / size - 1).toInt()
                count = max(count, index + 1)
                if (filled == size) measure(index)
                filled = 0
            }
        }
        next = at
    }

    private fun measure(index: Int) {
        var sq = 0.0
        for (x in window) sq += x * x
        if (10 * log10(sq / size + 1e-12) < SoundProfile.SILENT_DB) return
        val f = features.of(window)
        val v = VoicePrints.unit(embedder.embed(f, f.size / VoiceFeatures.BANDS))
        if (v.none { it.isNaN() }) prints[index] = v
    }

    fun result() = VoicePrints(List(count) { prints[it] })
}

/**
 * The features speaker recognition models are trained on (Kaldi's filter banks): 80 mel bands
 * every 10 ms, with each band's average taken out so the microphone and room matter less.
 */
class VoiceFeatures {
    private val hamming = DoubleArray(FRAME) { 0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1)) }
    /** Per band: first FFT bin and the weights from there on. */
    private val bank: List<Pair<Int, DoubleArray>>
    private val re = DoubleArray(FFT)
    private val im = DoubleArray(FFT)
    private val power = DoubleArray(FFT / 2)

    init {
        fun mel(hz: Double) = 1127 * ln(1 + hz / 700)
        val lo = mel(20.0)
        val step = (mel(RATE / 2.0) - lo) / (BANDS + 1)
        bank = List(BANDS) { b ->
            val left = lo + b * step
            val w = DoubleArray(FFT / 2) { k ->
                val m = mel(k.toDouble() * RATE / FFT)
                max(0.0, min((m - left) / step, (left + 2 * step - m) / step))
            }
            val first = w.indexOfFirst { it > 0 }.coerceAtLeast(0)
            first to w.copyOfRange(first, max(first, w.indexOfLast { it > 0 } + 1))
        }
    }

    /** [BANDS] numbers per frame, frame by frame, for [samples] in -1..1. */
    fun of(samples: FloatArray): FloatArray {
        val frames = if (samples.size < FRAME) 0 else 1 + (samples.size - FRAME) / HOP
        val out = FloatArray(frames * BANDS)
        for (f in 0 until frames) {
            val at = f * HOP
            var mean = 0.0
            for (i in 0 until FRAME) mean += samples[at + i]
            mean /= FRAME
            // The models expect 16-bit sample values, with the high notes lifted a little.
            var before = (samples[at] - mean) * 32768
            for (i in 0 until FRAME) {
                val x = (samples[at + i] - mean) * 32768
                re[i] = (x - 0.97 * before) * hamming[i]
                before = x
            }
            re.fill(0.0, FRAME, FFT)
            im.fill(0.0)
            Fft.transform(re, im)
            for (k in power.indices) power[k] = re[k] * re[k] + im[k] * im[k]
            for (b in 0 until BANDS) {
                val (first, weights) = bank[b]
                var e = 0.0
                for (k in weights.indices) e += weights[k] * power[first + k]
                out[f * BANDS + b] = ln(max(e, 1.19e-7)).toFloat()
            }
        }
        for (b in 0 until BANDS) {
            var sum = 0.0
            for (f in 0 until frames) sum += out[f * BANDS + b]
            val avg = (sum / max(1, frames)).toFloat()
            for (f in 0 until frames) out[f * BANDS + b] -= avg
        }
        return out
    }

    companion object {
        const val RATE = 16_000
        const val BANDS = 80
        private const val FRAME = 400
        private const val HOP = 160
        private const val FFT = 512
    }
}

/**
 * Sorts voiceprints into people. Starts with every print on its own and keeps joining the two
 * most alike groups until none are alike enough to be one person.
 */
internal object VoiceGroups {
    /**
     * How alike (average cosine) two groups must be to be one person. Measured on labelled
     * conversations (VoxConverse): prints of one person are mostly above 0.5, of two people below 0.35.
     */
    private const val SAME_PERSON = 0.4f
    /** Groups whose centres are this alike are one person after all. */
    private const val SAME_CENTRE = 0.5f
    /** Someone heard for less than this share of the episode doesn't get a voice of their own. */
    private const val MIN_SHARE = 0.05
    /** Joining groups takes (count squared) memory and time; longer episodes are sampled evenly. */
    private const val MAX_POINTS = 1_200

    /** Group (0 until count) of each of [x], and the count. All [x] have length 1. */
    fun group(x: List<FloatArray>, maxVoices: Int): Pair<IntArray, Int> {
        if (x.isEmpty()) return IntArray(0) to 0
        val sample = if (x.size <= MAX_POINTS) x else List(MAX_POINTS) { x[(it.toLong() * x.size / MAX_POINTS).toInt()] }
        val groups = join(sample).sortedByDescending { it.size }
        val least = max(2.0, MIN_SHARE * sample.size)
        val big = groups.take(maxVoices).filter { it.size >= least }.ifEmpty { groups.take(1) }
        val members = big.map { g -> g.map { sample[it] } }.toMutableList()
        while (members.size > 1) {
            val c = members.map(::centre)
            var best = SAME_CENTRE
            var pair: Pair<Int, Int>? = null
            for (a in c.indices) for (b in a + 1 until c.size) dot(c[a], c[b]).let { if (it >= best) { best = it; pair = a to b } }
            val (a, b) = pair ?: break
            members[a] = members[a] + members[b]
            members.removeAt(b)
        }
        val centres = members.map(::centre)
        return IntArray(x.size) { i -> centres.indices.maxBy { dot(x[i], centres[it]) } } to centres.size
    }

    /** Average-linkage clustering by nearest-neighbour chains, cut at [SAME_PERSON]. */
    private fun join(x: List<FloatArray>): List<List<Int>> {
        val n = x.size
        val sim = Array(n) { FloatArray(n) }
        for (i in 0 until n) for (j in 0 until i) { val s = dot(x[i], x[j]); sim[i][j] = s; sim[j][i] = s }
        val members = Array<MutableList<Int>?>(n) { mutableListOf(it) }
        val done = ArrayList<List<Int>>()
        val chain = ArrayList<Int>()
        while (true) {
            if (chain.isEmpty()) chain += members.indexOfFirst { it != null }.takeIf { it >= 0 } ?: break
            val a = chain.last()
            val before = chain.getOrNull(chain.size - 2)
            // Ties go to the one before in the chain, so the chain always ends.
            var near = before ?: -1
            var best = if (before != null) sim[a][before] else Float.NEGATIVE_INFINITY
            for (j in 0 until n) if (j != a && members[j] != null && sim[a][j] > best) { best = sim[a][j]; near = j }
            if (near < 0 || best < SAME_PERSON) {
                // Nothing left is like this group, and joining others can't make them more like it: it's finished.
                done += members[a]!!
                members[a] = null
                chain.removeAt(chain.lastIndex)
            } else if (near == before) {
                val na = members[a]!!.size
                val nb = members[near]!!.size
                for (j in 0 until n) if (members[j] != null && j != a && j != near) {
                    val s = (sim[a][j] * na + sim[near][j] * nb) / (na + nb)
                    sim[near][j] = s
                    sim[j][near] = s
                }
                members[near]!! += members[a]!!
                members[a] = null
                chain.removeAt(chain.lastIndex)
                chain.removeAt(chain.lastIndex)
            } else chain += near
        }
        return done
    }

    private fun centre(vs: List<FloatArray>): FloatArray {
        val c = FloatArray(vs[0].size)
        for (v in vs) for (d in c.indices) c[d] += v[d]
        return VoicePrints.unit(c)
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (d in a.indices) s += a[d] * b[d]
        return s
    }
}
