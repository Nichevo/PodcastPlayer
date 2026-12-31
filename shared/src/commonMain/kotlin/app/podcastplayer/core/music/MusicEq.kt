package app.podcastplayer.core.music

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class EqPreset(val label: String, /** In dB, low to high; null for your own. */ val bands: List<Float>?) {
    FLAT("Flat", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    BASS("More bass", listOf(6f, 4f, 0f, -1f, 0f, 2f, 3f)),
    VOICE("Clearer voice", listOf(-3f, -2f, 0f, 2f, 4f, 2f, 0f)),
    MINE("Mine", null),
}

/** The sound of all music on one device: how much louder or softer it is from low to high. */
@Serializable
data class MusicEq(val on: Boolean = false, val preset: EqPreset = EqPreset.FLAT, val mine: List<Float> = List(BANDS.size) { 0f }) {
    val bands: List<Float> get() = preset.bands ?: List(BANDS.size) { mine.getOrElse(it) { 0f }.coerceIn(-MOST, MOST) }
    val active: Boolean get() = on && bands.any { it != 0f }

    /** Moving a slider starts your own sound from the one that's chosen. */
    fun with(band: Int, db: Float): MusicEq = copy(on = true, preset = EqPreset.MINE, mine = bands.mapIndexed { i, v -> if (i == band) db.coerceIn(-MOST, MOST) else v })

    companion object {
        /** The middle of each band, in Hz. */
        val BANDS = listOf(60, 150, 400, 1_000, 2_400, 6_000, 15_000)
        /** As far as a band goes up or down, in dB. */
        const val MOST = 12f

        fun name(band: Int): String = BANDS[band].let { if (it < 1_000) "$it" else (if (it % 1_000 == 0) "${it / 1_000}" else "${it / 1_000}.${it % 1_000 / 100}") + "k" }
    }
}

/**
 * Does [MusicEq] to interleaved samples in -1..1. [eq] may change at any moment: the filters move over to it
 * within a few hundredths of a second, so a slider makes no clicks. What's made louder is held under full scale.
 *
 * One for each stream of sound, on one thread.
 */
class EqDsp(private val rate: Int, private val channels: Int) {
    @kotlin.concurrent.Volatile var eq: MusicEq = MusicEq()

    private val count = MusicEq.BANDS.size
    /** Where the bands are now, on their way to what's asked. */
    private val now = FloatArray(count)
    private val on = BooleanArray(count) { MusicEq.BANDS[it] < rate * 0.45 }
    private val b0 = DoubleArray(count) { 1.0 }
    private val b1 = DoubleArray(count)
    private val b2 = DoubleArray(count)
    private val a1 = DoubleArray(count)
    private val a2 = DoubleArray(count)
    private val z1 = Array(channels) { DoubleArray(count) }
    private val z2 = Array(channels) { DoubleArray(count) }
    /** What everything is turned down by, to leave room for what's turned up. */
    private var room = 1.0
    /** The limiter: 1 when nothing goes over the top. */
    private var hold = 1.0
    private val release = 1.0 - (1.0 / 0.2 / rate)

    /** False when there's nothing to do: then the sound can pass as it is. */
    val busy: Boolean get() = eq.active || now.any { it != 0f }

    /** Changes [samples] in place, whole frames only. */
    fun process(samples: FloatArray, size: Int = samples.size) {
        if (!busy) return
        val goal = eq.let { if (it.active) it.bands else List(count) { 0f } }
        var i = 0
        while (i < size) {
            val end = minOf(size, i + STEP * channels)
            move(goal)
            while (i + channels <= end) {
                var peak = 0.0
                for (c in 0 until channels) {
                    var v = samples[i + c] * room
                    val s1 = z1[c]
                    val s2 = z2[c]
                    for (k in 0 until count) if (on[k] && now[k] != 0f) {
                        val y = b0[k] * v + s1[k]
                        s1[k] = b1[k] * v - a1[k] * y + s2[k]
                        s2[k] = b2[k] * v - a2[k] * y
                        v = y
                    }
                    samples[i + c] = v.toFloat()
                    peak = maxOf(peak, abs(v))
                }
                // Down at once, and slowly up again. Both ears alike, or the sound would move about.
                hold = 1 - (1 - hold) * release
                if (peak * hold > TOP) hold = TOP / peak
                if (hold < 1) for (c in 0 until channels) samples[i + c] = (samples[i + c] * hold).toFloat().coerceIn(-1f, 1f)
                i += channels
            }
            if (end == size) break
        }
    }

    private fun move(goal: List<Float>) {
        var moved = false
        for (k in 0 until count) {
            val d = goal[k] - now[k]
            if (d == 0f) continue
            now[k] = if (abs(d) <= PACE) goal[k] else now[k] + if (d > 0) PACE else -PACE
            moved = true
            if (now[k] == 0f) for (c in 0 until channels) { z1[c][k] = 0.0; z2[c][k] = 0.0 }
            tune(k)
        }
        // Half of the most that's added: less would keep the limiter busy, more would make music quiet.
        if (moved) room = 10.0.pow(-(now.max().coerceAtLeast(0f)) / 2 / 20.0)
    }

    /** A peaking filter from the RBJ cookbook. */
    private fun tune(k: Int) {
        val a = sqrt(10.0.pow(now[k] / 20.0))
        val w = 2 * PI * MusicEq.BANDS[k] / rate
        val alpha = sin(w) / (2 * WIDTH)
        val a0 = 1 + alpha / a
        b0[k] = (1 + alpha * a) / a0
        b1[k] = -2 * cos(w) / a0
        b2[k] = (1 - alpha * a) / a0
        a1[k] = b1[k]
        a2[k] = (1 - alpha / a) / a0
    }

    private companion object {
        /** Frames between two steps of a moving slider, and how far each goes in dB. */
        const val STEP = 64
        const val PACE = 0.25f
        /** The bands lie about 1.3 octaves apart. */
        const val WIDTH = 1.0
        const val TOP = 0.98
    }
}
