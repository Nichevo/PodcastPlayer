package app.podcastplayer.core.books

/** Titles and names, made comparable. */
object BookText {
    private const val ACCENTED = "àáâãäåāăąçćčďèéêëēėęěìíîïīįłñńňòóôõöøōőřśšşťùúûüūůűýÿźżž"
    private const val PLAIN = "aaaaaaaaacccdeeeeeeeeiiiiiilnnnoooooooorssstuuuuuuuyyzzz"

    /** Lower case, no accents or punctuation, single spaces. */
    fun plain(s: String): String {
        val b = StringBuilder(s.length)
        for (c0 in s.lowercase()) {
            val i = ACCENTED.indexOf(c0)
            val c = if (i >= 0) PLAIN[i] else c0
            when {
                c.isLetterOrDigit() -> b.append(c)
                c == '&' -> b.append(" and ")
                c == '\'' || c == '’' -> {} // "Ender's" is one word
                else -> b.append(' ')
            }
        }
        return b.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** For sorting: without "The", "A" or "An" in front. */
    fun sortKey(s: String): String = plain(s).let { p -> Regex("^(the|a|an) (?=.)").replace(p, "") }

    /** "The Red Sea Saga" and "Red Sea Trilogy" are one series. */
    fun series(s: String): String = sortKey(s).let { it.replace(Regex(" (series|saga|trilogy|cycle|duology|quartet)$"), "") }

    /** The authors of a book as separate names, without translators and the like: "Ann Lee, Bo Ray". */
    fun authors(author: String): List<String> {
        val out = ArrayList<String>()
        for (part in author.split(',', ';', '&').map { it.trim() }.filter { it.isNotEmpty() }) {
            if (plain(part) in SUFFIXES && out.isNotEmpty()) out[out.lastIndex] = out.last() + ", " + part
            else if (!ROLE.containsMatchIn(part)) out += part
        }
        return out.distinctBy(::plain)
    }

    private val ROLE = Regex("""\s[-–—]\s""")

    private val SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv", "phd", "md")

    /** The last name of "Ursula K. Le Guin" or "Le Guin, Ursula". */
    fun surname(name: String): String {
        val first = name.split(",").first().trim().ifEmpty { name }
        val words = plain(first).split(' ').filter { it.isNotEmpty() && it !in SUFFIXES }
        return words.lastOrNull().orEmpty()
    }
}
