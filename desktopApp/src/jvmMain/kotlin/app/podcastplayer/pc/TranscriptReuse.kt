package app.podcastplayer.pc

import app.podcastplayer.core.pc.PcResult
import java.io.File
import kotlin.math.abs

/**
 * Saves a second Whisper and Ollama run when the same episode already has a transcript made from
 * another copy (its podcast audio and its saved video). The copy is reused only when both are the
 * same length, so the times still line up; otherwise the new file is transcribed as before.
 */
object TranscriptReuse {
    /** Files already compared (path to size), so a length mismatch isn't probed again every turn. */
    private val checked = HashMap<String, Long>()

    /**
     * Copies [from] to [out] when [from] is a finished transcript whose audio is as long as [media].
     * Returns true when [out] now holds a transcript.
     */
    @Synchronized
    fun tryReuse(from: File, media: File, out: File, log: (String) -> Unit = {}): Boolean {
        if (out.exists()) return true
        if (!from.exists() || checked[media.path] == media.length()) return false
        checked[media.path] = media.length()
        val result = runCatching { PcResult.parse(from.readText()) }.getOrNull() ?: return false
        if (result.audioMs <= 0 || result.segments.isEmpty()) return false
        val mediaMs = Ffmpeg.durationMs(media) ?: return false
        if (!sameLength(result.audioMs, mediaMs)) {
            log("Not reusing the transcript for ${media.name}: ${result.audioMs / 1000} s vs ${mediaMs / 1000} s")
            return false
        }
        return runCatching {
            AppFiles.writeAtomic(out, from.readText())
            log("Reused the transcript for ${media.name} (same length, no second run)")
            true
        }.getOrDefault(false)
    }

    /** Within 3 seconds, or half a percent for long episodes. */
    fun sameLength(aMs: Long, bMs: Long): Boolean = abs(aMs - bMs) <= maxOf(3_000L, maxOf(aMs, bMs) / 200)
}
