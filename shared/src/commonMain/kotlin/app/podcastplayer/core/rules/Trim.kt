package app.podcastplayer.core.rules

/** Per-podcast skipping of intros and outros. */
object Trim {
    /** Where to start an episode: its saved position, but never inside the intro. */
    fun startPosition(savedMs: Long, introSec: Int?): Long {
        val intro = (introSec ?: 0).coerceAtLeast(0) * 1000L
        return if (savedMs < intro) intro else savedMs
    }

    /**
     * True when playback has reached the outro and should move on.
     * Ignored when the length is unknown, or the outro would cover more than half the episode.
     */
    fun inOutro(positionMs: Long, durationMs: Long, outroSec: Int?): Boolean {
        val outro = (outroSec ?: 0).coerceAtLeast(0) * 1000L
        if (outro <= 0 || durationMs <= 0 || outro * 2 > durationMs) return false
        return positionMs >= durationMs - outro
    }
}
