package app.podcastplayer.core.insights

import app.podcastplayer.core.export.HtmlText

/** A line or two on what an episode is about, for under its title in a list. */
object EpisodeAbout {
    const val MAX = 240
    /** This much of the show notes is enough to find it. */
    const val NOTES = 4_000

    private val linked = Regex("""\[([^]]*)]\([^)]*\)""")
    private val address = Regex("""(?i)(https?://|www\.)\S+""")
    private val mark = Regex("""^\s*(?:[-*•·–]|#+|\d+[.)])\s+""")
    private val gaps = Regex("""\s+""")
    /** Lines that say nothing about the episode: thanks to sponsors, where to follow the show. */
    private val aside = Regex(
        """(?i)\b(sponsor(s|ed)?|advertis\w*|promo code|discount code|use code|ad choices|adchoices|privacy policy|subscribe|sign up|follow us|follow me|find us|patreon|newsletter|merch|rate and review|leave (us )?a review|support (the|this|our) (show|podcast)|megaphone\.fm|acast\.com|omnystudio|visit \S+\.(com|org|net) (for|to))\b""",
    )

    /** From the [summary] made from the transcript, else from the start of the show [notes]. Null when neither says anything. */
    fun of(summary: String?, notes: String?): String? = lines(summary, false) ?: lines(notes?.let(HtmlText::toMarkdown), true)

    private fun lines(text: String?, notes: Boolean): String? {
        if (text.isNullOrBlank()) return null
        val out = StringBuilder()
        for (raw in text.lines()) {
            if (notes && aside.containsMatchIn(raw)) { if (out.isNotEmpty()) break else continue }
            val line = raw.replace(linked, "$1").replace(address, "").replace("**", "").replace(mark, "").trim('*', '_', ' ').replace(gaps, " ").trim()
            // A stray word or a heading isn't a line about the episode, unless it's a summary's.
            if (line.length < (if (notes && out.isEmpty()) 20 else 3) || line.none { it.isLetter() }) continue
            if (out.isNotEmpty()) out.append(if (out.last() in ".!?:;…") " " else ". ")
            out.append(line)
            if (out.length >= MAX) break
        }
        if (out.isEmpty()) return null
        if (out.length <= MAX) return out.toString()
        val cut = out.substring(0, MAX)
        return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > MAX / 2 } ?: MAX).trimEnd(' ', ',', ';', ':', '-', '.') + "…"
    }
}
