package app.podcastplayer.core.transcript

import kotlinx.serialization.Serializable

/**
 * One line of a transcript. Times are in milliseconds from the start of the audio;
 * transcripts without timing (plain text, some HTML) use [UNTIMED] for both.
 */
@Serializable
data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
) {
    val timed: Boolean get() = startMs >= 0

    companion object {
        const val UNTIMED = -1L
    }
}

/** Where a transcript came from, stored with it so the UI can say so. */
object TranscriptSource {
    const val FEED = "feed"
    const val ON_DEVICE = "on-device"
    /** Made by the PC helper from the same audio file the phone has: times match, ads can be found. */
    const val PC = "pc"
    /** Made by the PC helper from another copy of the episode: good to read, times may be off. */
    const val PC_TEXT = "pc-text"
    /** Made from an earlier download of the episode: the file has since been replaced by one with other ads. */
    const val OTHER_COPY = "other-copy"

    /** Transcribed from the phone's own file, so its times can be trusted for ads and clips. */
    fun matchesFile(source: String?): Boolean = source == ON_DEVICE || source == PC
}

object Transcripts {
    private val sentenceEnd = Regex("""[.!?…]["')\]]?$""")

    /**
     * Joins short cues (word-level JSON, two-second VTT cues) into readable lines.
     * A line ends at a sentence end once it is long enough, at a speaker change,
     * at a pause, or when it gets too long.
     */
    fun merge(
        segments: List<TranscriptSegment>,
        minChars: Int = 60,
        maxChars: Int = 320,
        maxGapMs: Long = 2_000,
    ): List<TranscriptSegment> {
        val out = ArrayList<TranscriptSegment>()
        var cur: TranscriptSegment? = null
        for (raw in segments) {
            val text = raw.text.trim()
            if (text.isEmpty()) continue
            val s = raw.copy(text = text)
            val c = cur
            if (c == null) { cur = s; continue }
            val speakerChange = s.speaker != null && c.speaker != null && s.speaker != c.speaker
            val gap = if (c.timed && s.timed) s.startMs - c.endMs else 0
            val endsSentence = sentenceEnd.containsMatchIn(c.text)
            val breakHere = speakerChange || gap > maxGapMs ||
                (endsSentence && c.text.length >= minChars) ||
                c.text.length + s.text.length + 1 > maxChars ||
                c.timed != s.timed
            if (breakHere) {
                out += c
                cur = s
            } else {
                cur = c.copy(
                    endMs = if (c.timed) maxOf(c.endMs, s.endMs) else c.endMs,
                    text = joinText(c.text, s.text),
                    speaker = c.speaker ?: s.speaker,
                )
            }
        }
        cur?.let { out += it }
        return out
    }

    private fun joinText(a: String, b: String): String =
        if (b.firstOrNull()?.let { it in ".,!?;:'’)" } == true) a + b else "$a $b"

    /** Index of the segment playing at [positionMs], or -1. Segments must be sorted by start. */
    fun indexAt(segments: List<TranscriptSegment>, positionMs: Long): Int {
        var lo = 0
        var hi = segments.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (segments[mid].startMs <= positionMs) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (best < 0 || !segments[best].timed) return -1
        // Past the end of the last line by a long way: nothing is "current".
        val s = segments[best]
        return if (positionMs <= maxOf(s.endMs, s.startMs) + 5_000 || best + 1 < segments.size) best else -1
    }

    /** The words spoken between two times, for a clip. */
    fun textBetween(segments: List<TranscriptSegment>, startMs: Long, endMs: Long): String =
        segments.filter { it.timed && it.endMs > startMs && it.startMs < endMs }
            .joinToString(" ") { it.text }
            .trim()

    /** Fills in missing end times from the next line's start, and sorts. */
    fun normalize(segments: List<TranscriptSegment>, durationMs: Long? = null): List<TranscriptSegment> {
        val timed = segments.filter { it.timed }.sortedBy { it.startMs }
        if (timed.isEmpty()) return segments
        return timed.mapIndexed { i, s ->
            val next = timed.getOrNull(i + 1)?.startMs
            val end = when {
                s.endMs > s.startMs -> s.endMs
                next != null -> next
                durationMs != null && durationMs > s.startMs -> durationMs
                else -> s.startMs + 5_000
            }
            s.copy(endMs = end)
        }
    }
}
