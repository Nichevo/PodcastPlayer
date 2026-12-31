package app.podcastplayer.core.music

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** What a song is split into, in the order they have in a file of parts: two channels each. */
enum class SongPart(val label: String) {
    DRUMS("Drums"), BASS("Bass"), REST("The rest"), VOCALS("Vocals");

    companion object {
        /** In the order they're shown. */
        val shown = listOf(VOCALS, DRUMS, BASS, REST)
        /** Channels in a file of parts. */
        val CHANNELS = entries.size * 2
    }
}

/** How loud each part of one song is: 1 as it was made, 0 off. */
@Serializable
data class PartsMix(val drums: Float = 1f, val bass: Float = 1f, val rest: Float = 1f, val vocals: Float = 1f, val at: Long = 0) {
    operator fun get(p: SongPart): Float = when (p) { SongPart.DRUMS -> drums; SongPart.BASS -> bass; SongPart.REST -> rest; SongPart.VOCALS -> vocals }.coerceIn(0f, MOST)

    fun with(p: SongPart, v: Float): PartsMix = v.coerceIn(0f, MOST).let { when (p) { SongPart.DRUMS -> copy(drums = it); SongPart.BASS -> copy(bass = it); SongPart.REST -> copy(rest = it); SongPart.VOCALS -> copy(vocals = it) } }

    /** Nothing is changed: then the song's own file is played. */
    val asMade: Boolean get() = SongPart.entries.all { this[it] == 1f }

    fun same(o: PartsMix): Boolean = SongPart.entries.all { this[it] == o[it] }

    companion object {
        const val MOST = 1.5f
        val AS_MADE = PartsMix()
        /** Ready-made ones, by name. */
        val PRESETS = listOf("As it was made" to AS_MADE, "No vocals" to PartsMix(vocals = 0f), "Only vocals" to PartsMix(0f, 0f, 0f), "No drums" to PartsMix(drums = 0f))
    }
}

/**
 * Puts the parts of a song together again, each as loud as [mix] says. That may change at any moment: the parts
 * move over to it within a few hundredths of a second. What gets too loud is held under full scale.
 */
class PartsDsp(rate: Int) {
    @kotlin.concurrent.Volatile var mix: PartsMix = PartsMix.AS_MADE

    private val now = FloatArray(SongPart.entries.size) { -1f }
    /** From off to as made in 30 ms. */
    private val pace = 1f / (rate * 0.03f)
    private var hold = 1f
    private val release = 1f - 1f / (0.2f * rate)

    /** [frames] of 8 channels in [parts] become as many of 2 in [out]. */
    fun process(parts: FloatArray, out: FloatArray, frames: Int) {
        val m = mix
        // At the start there's nothing to move over from.
        if (now[0] < 0) for (p in SongPart.entries) now[p.ordinal] = m[p]
        val goal = FloatArray(now.size) { m[SongPart.entries[it]] }
        for (f in 0 until frames) {
            var l = 0f
            var r = 0f
            for (p in now.indices) {
                val d = goal[p] - now[p]
                if (d != 0f) now[p] = if (abs(d) <= pace) goal[p] else now[p] + if (d > 0) pace else -pace
                val at = f * now.size * 2 + p * 2
                l += parts[at] * now[p]
                r += parts[at + 1] * now[p]
            }
            hold = 1 - (1 - hold) * release
            val peak = maxOf(abs(l), abs(r))
            if (peak * hold > TOP) hold = TOP / peak
            out[f * 2] = l * hold
            out[f * 2 + 1] = r * hold
        }
    }

    private companion object { const val TOP = 0.98f }
}

/** The parts of a song as they go to the phone. */
@Serializable
data class SentParts(val bytes: Long)
