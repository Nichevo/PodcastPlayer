package app.podcastplayer.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** How much louder "Volume boost" makes speech. */
enum class VolumeBoost(val label: String, val gainDb: Float) {
    OFF("Off", 0f),
    LOW("Low", 5f),
    HIGH("High", 9f),
}

/** The audio effects that apply to every podcast. */
data class SpeechEffects(
    val boost: VolumeBoost = VolumeBoost.OFF,
    /** Cut rumble and lift the frequencies that carry speech, for noisy streets and cars. */
    val voiceClarity: Boolean = false,
    /** Both ears get the same sound: for one earbud, or shows panned hard left and right. */
    val mono: Boolean = false,
) {
    val active: Boolean get() = boost != VolumeBoost.OFF || voiceClarity || mono
}

/**
 * Speech effects on interleaved float samples in -1..1: mono mix, voice clarity
 * (a 100 Hz high-pass and a +5 dB presence lift around 2.5 kHz) and volume boost with a
 * soft limiter so loud parts don't clip. Pure Kotlin so it can be tested off the phone;
 * the player feeds it 16-bit PCM converted to floats.
 *
 * Not thread-safe: one instance per audio stream. [effects] may be swapped at any time.
 */
class SpeechDsp(sampleRate: Int, private val channels: Int) {
    @kotlin.concurrent.Volatile var effects: SpeechEffects = SpeechEffects()

    private val highPass = Array(channels) { Biquad.highPass(sampleRate.toDouble(), 100.0, 0.707) }
    private val presence = Array(channels) { Biquad.peaking(sampleRate.toDouble(), 2500.0, 0.9, 5.0) }

    /** Processes [samples] in place; frames are [channels] samples each. */
    fun process(samples: FloatArray, count: Int = samples.size) {
        val e = effects
        if (!e.active) return
        val gain = if (e.boost == VolumeBoost.OFF) 1f else 10f.pow(e.boost.gainDb / 20f)
        var i = 0
        while (i + channels <= count) {
            if (e.mono && channels >= 2) {
                var sum = 0f
                for (c in 0 until channels) sum += samples[i + c]
                val m = sum / channels
                for (c in 0 until channels) samples[i + c] = m
            }
            for (c in 0 until channels) {
                var v = samples[i + c].toDouble()
                if (e.voiceClarity) v = presence[c].next(highPass[c].next(v)) * CLARITY_TRIM
                if (gain != 1f) v = softLimit(v * gain)
                samples[i + c] = v.toFloat().coerceIn(-1f, 1f)
            }
            i += channels
        }
    }

    fun reset() {
        highPass.forEach { it.reset() }
        presence.forEach { it.reset() }
    }

    companion object {
        /** Keeps the presence lift from pushing peaks over full scale. */
        private const val CLARITY_TRIM = 0.8

        /** Linear below 0.6, then a tanh knee that never passes 1.0. */
        fun softLimit(v: Double): Double {
            val a = abs(v)
            if (a <= KNEE) return v
            val over = (a - KNEE) / (1 - KNEE)
            val out = KNEE + (1 - KNEE) * tanh(over)
            return if (v < 0) -out else out
        }

        private const val KNEE = 0.6

        fun shortToFloat(s: Short): Float = s / 32768f
        fun floatToShort(f: Float): Short = (f * 32767f).toInt().coerceIn(-32768, 32767).toShort()
    }
}

/** A standard RBJ cookbook biquad filter. */
internal class Biquad(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double,
) {
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    fun next(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }

    fun reset() { x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0 }

    companion object {
        fun highPass(fs: Double, f0: Double, q: Double): Biquad {
            val w = 2 * PI * f0 / fs
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a0 = 1 + alpha
            return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
        }

        fun peaking(fs: Double, f0: Double, q: Double, gainDb: Double): Biquad {
            val a = sqrt(10.0.pow(gainDb / 20))
            val w = 2 * PI * f0 / fs
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a0 = 1 + alpha / a
            return Biquad((1 + alpha * a) / a0, -2 * c / a0, (1 - alpha * a) / a0, -2 * c / a0, (1 - alpha / a) / a0)
        }
    }
}
