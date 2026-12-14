package app.podcastplayer.core.feed

/** A timestamp written in show notes ("12:34", "1:02:03", "[05:10]") that can be tapped to seek. */
data class NoteTime(val start: Int, val end: Int, val seconds: Long)

object ShowNoteTimes {
    private val time = Regex("""(?<![\d:.,/])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?![\d:]|\.\d|\s?[aApP]\.?[mM]\b)""")

    /**
     * Timestamps in plain show-notes text. Clock times ("10:30 am") and anything past the end of
     * the episode (when its length is known) are left alone. A notes block needs at least two
     * timestamps, or one in a line that reads like a chapter list, so a lone "3:16" verse or score
     * isn't turned into a link.
     */
    fun find(text: String, durationSec: Long? = null): List<NoteTime> {
        val found = time.findAll(text).mapNotNull { m ->
            val h = m.groupValues[1].takeIf { it.isNotEmpty() }?.toLong() ?: 0
            val min = m.groupValues[2].toLong()
            val s = m.groupValues[3].toLong()
            if (s >= 60 || (h > 0 && min >= 60)) return@mapNotNull null
            val total = h * 3600 + min * 60 + s
            if (durationSec != null && durationSec > 0 && total > durationSec + 5) return@mapNotNull null
            NoteTime(m.range.first, m.range.last + 1, total)
        }.toList()
        if (found.size >= 2) return found
        return found.filter { t ->
            val lineStart = text.lastIndexOf('\n', t.start - 1) + 1
            text.substring(lineStart, t.start).trim().trimStart('(', '[', '-', '•', '*').isEmpty()
        }
    }
}
