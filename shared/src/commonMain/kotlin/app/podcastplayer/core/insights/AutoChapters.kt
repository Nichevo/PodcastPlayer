package app.podcastplayer.core.insights

import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A chapter made on the phone from the transcript. */
@Serializable
data class AutoChapter(val startMs: Long, val title: String, val ad: Boolean = false)

/** A stretch of transcript to summarise into one chapter. */
data class ChapterChunk(val startMs: Long, val endMs: Long, val text: String, val ad: Boolean)

/**
 * Splits a timed transcript into chapter-sized chunks for an on-device summariser,
 * and tidies what comes back. The model itself lives in the Android app.
 */
object AutoChapters {
    /** The on-device model takes about 3000 words; stay well under so nothing is cut off. */
    const val MAX_WORDS = 1800

    /** Too little text gives the model nothing to summarise (it needs 400+ characters). */
    const val MIN_CHARS = 450

    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(AutoChapter.serializer())

    /**
     * Chapter length: about a twelfth of the episode, at least 5 and at most 15 minutes,
     * cut at line ends. Stretches that are mostly a detected ad become their own "ad" chunk.
     */
    fun chunks(lines: List<TranscriptSegment>, ads: List<AdSegment> = emptyList(), durationMs: Long = 0): List<ChapterChunk> {
        val timed = lines.filter { it.timed && it.text.isNotBlank() }
        if (timed.isEmpty()) return emptyList()
        val total = maxOf(durationMs, timed.last().endMs, timed.last().startMs)
        val target = (total / 12).coerceIn(5 * 60_000L, 15 * 60_000L)

        fun inAd(l: TranscriptSegment) = ads.any { l.startMs in it }
        val out = mutableListOf<ChapterChunk>()
        var cur = mutableListOf<TranscriptSegment>()
        var curAd = false
        var words = 0
        fun flush() {
            if (cur.isEmpty()) return
            val text = cur.joinToString(" ") { it.text.trim() }
            out += ChapterChunk(cur.first().startMs, maxOf(cur.last().endMs, cur.last().startMs), text, curAd)
            cur = mutableListOf(); words = 0
        }
        for (l in timed) {
            val ad = inAd(l)
            val w = l.text.split(Regex("\\s+")).count { it.isNotEmpty() }
            val long = cur.isNotEmpty() && (l.startMs - cur.first().startMs >= target || words + w > MAX_WORDS)
            if (cur.isNotEmpty() && (ad != curAd || (long && !ad))) flush()
            if (cur.isEmpty()) curAd = ad
            cur += l
            words += w
        }
        flush()
        // Fold short non-ad scraps into the chapter before them, so each has enough to summarise.
        val merged = mutableListOf<ChapterChunk>()
        for (c in out) {
            val prev = merged.lastOrNull()
            if (!c.ad && c.text.length < MIN_CHARS && prev != null && !prev.ad &&
                wordCount(prev.text) + wordCount(c.text) <= MAX_WORDS
            ) {
                merged[merged.lastIndex] = prev.copy(endMs = c.endMs, text = prev.text + " " + c.text)
            } else {
                merged += c
            }
        }
        return merged
    }

    /** Turns a one-bullet summary into a chapter title: no bullet mark, one line, not too long. */
    fun title(summary: String, maxChars: Int = 90): String {
        val line = summary.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val clean = line.trimStart('*', '-', '•', ' ').trim().removeSuffix(".")
        if (clean.length <= maxChars) return clean
        val cut = clean.take(maxChars)
        val space = cut.lastIndexOf(' ')
        return (if (space > maxChars / 2) cut.take(space) else cut).trimEnd(',', ';', ':', ' ') + "…"
    }

    /** Text for the whole-episode summary: the chapter titles, in order. */
    fun summaryInput(chapters: List<AutoChapter>): String =
        chapters.filter { !it.ad }.joinToString("\n") { it.title + "." }

    fun encode(chapters: List<AutoChapter>): String = json.encodeToString(listSerializer, chapters)

    fun decode(stored: String?): List<AutoChapter> =
        if (stored.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(listSerializer, stored) }.getOrDefault(emptyList())

    private fun wordCount(s: String) = s.split(Regex("\\s+")).count { it.isNotEmpty() }
}
