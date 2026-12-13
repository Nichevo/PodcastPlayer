package app.podcastplayer.core.transcript

/** Turns what someone types into a safe SQLite FTS4 MATCH expression, and finds hits for highlighting. */
object TranscriptSearch {
    private val word = Regex("""[\p{L}\p{N}][\p{L}\p{N}'’]*""")

    fun terms(input: String): List<String> =
        word.findAll(input.lowercase()).map { it.value.replace("’", "'").trim('\'') }.filter { it.isNotEmpty() }.toList()

    /**
     * Every word must appear; a quoted phrase stays a phrase; the last word matches as a prefix,
     * so results show up while typing. Returns null when there is nothing to search for.
     */
    fun ftsQuery(input: String): String? {
        val parts = ArrayList<String>()
        val phrase = Regex("\"([^\"]+)\"")
        var rest = input
        phrase.findAll(input).forEach { m ->
            val t = terms(m.groupValues[1])
            if (t.isNotEmpty()) parts += "\"" + t.joinToString(" ") + "\""
            rest = rest.replace(m.value, " ")
        }
        val loose = terms(rest)
        loose.forEachIndexed { i, t ->
            val last = i == loose.lastIndex && !input.trimEnd().endsWith('"') && !input.endsWith(' ')
            parts += if (last && t.length >= 2) "\"$t\"*" else "\"$t\""
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** Character ranges in [text] that match the search words (prefix match), for highlighting. */
    fun highlights(text: String, input: String): List<IntRange> {
        val ts = terms(input)
        if (ts.isEmpty()) return emptyList()
        val lower = text.lowercase()
        return word.findAll(lower)
            .filter { m -> ts.any { t -> m.value.replace("’", "'").startsWith(t) } }
            .map { it.range }
            .toList()
    }
}
