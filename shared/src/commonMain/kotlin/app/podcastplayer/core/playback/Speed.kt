package app.podcastplayer.core.playback

import kotlin.math.roundToInt

object Speed {
    const val MIN = 0.5f
    const val MAX = 3.0f
    const val STEP = 0.05f
    val presets = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.25f, 2.5f, 3.0f)

    /** Clamps to [MIN]..[MAX] and snaps to the nearest 0.05 step. */
    fun normalize(speed: Float): Float {
        val clamped = speed.coerceIn(MIN, MAX)
        return (clamped * 20).roundToInt() / 20f
    }

    fun step(speed: Float, up: Boolean): Float = normalize(speed + if (up) STEP else -STEP)

    fun label(speed: Float): String {
        val hundredths = (normalize(speed) * 100).roundToInt()
        val whole = hundredths / 100
        val frac = hundredths % 100
        return when {
            frac == 0 -> "$whole.0x"
            frac % 10 == 0 -> "$whole.${frac / 10}x"
            else -> "$whole.${frac.toString().padStart(2, '0')}x"
        }
    }

    /** Wall-clock seconds saved by listening to [audioSeconds] at [speed]. */
    fun secondsSaved(audioSeconds: Double, speed: Float): Double =
        if (speed <= 0f) 0.0 else audioSeconds - audioSeconds / speed
}
