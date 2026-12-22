package app.podcastplayer.core.transcript

import app.podcastplayer.core.util.Durations

/** One transcript line to copy. [who] is the speaker's name, "Ad", or null when it isn't known. */
data class CopyLine(val startMs: Long, val text: String, val who: String? = null)

/** A transcript, or part of one, as text to paste elsewhere: paragraphs, not one line per few words. */
object TranscriptCopy {
    /** Someone talking for long gets a new paragraph at the first sentence end after this many letters. */
    private const val LONG = 600

    /** [heading] lines go on top. [times] puts each paragraph's start time in front of it. */
    fun text(lines: List<CopyLine>, heading: List<String> = emptyList(), times: Boolean = false): String {
        val paragraphs = ArrayList<String>()
        val now = StringBuilder()
        var first: CopyLine? = null
        fun flush() {
            val f = first ?: return
            val stamp = if (times) "[${Durations.clock(f.startMs / 1000)}] " else ""
            paragraphs += stamp + f.who?.let { "$it: " }.orEmpty() + now
            now.clear()
            first = null
        }
        for (l in lines) {
            val t = l.text.trim()
            if (t.isEmpty()) continue
            if (first?.who != l.who || (now.length >= LONG && now.trimEnd('"', '”', '\'', '’', ')').endsWithSentence())) flush()
            if (first == null) first = l else now.append(' ')
            now.append(t)
        }
        flush()
        val top = heading.filter { it.isNotBlank() }.joinToString("\n")
        return (listOf(top).filter { it.isNotEmpty() } + paragraphs).joinToString("\n\n")
    }

    private fun CharSequence.endsWithSentence() = lastOrNull()?.let { it in ".?!…" } == true
}
