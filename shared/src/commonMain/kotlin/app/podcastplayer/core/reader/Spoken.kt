package app.podcastplayer.core.reader

import kotlinx.serialization.Serializable

/** A chapter to be read aloud. [read] is false for pages nobody listens to, such as the index: it's what's ticked at first. */
@Serializable
data class SpokenChapter(val title: String, val text: List<String>, val read: Boolean = true) {
    val letters: Int get() = text.sumOf { it.length }
}

/** Makes a book ready for a computer voice: its chapters, and the words as they're said. */
object Spoken {
    private val SKIP = Regex(
        """^(the )?(half )?(front |back |inside )?(cover|title( ?page)?|copyright.*|table of contents|contents|index|(end|foot)?notes|bibliography|references|works cited|further reading|colophon|imprint|dedication|acknowledge?ments?|credits|permissions|newsletter.*|landmarks|nav.*|(list of )?(illustrations|figures|tables|maps)|(praise|acclaim) for .*|(also|other|more|books|titles)( books| titles)? (by|from) .*|about the (author|publisher|translator|illustrator)s?|(an? )?(sneak )?(excerpt|preview|teaser).*|author biography|publisher|edition|about this (e-?)?(book|edition)|discover more.*|.*project gutenberg.*|.*transcriber.*)$""",
        RegexOption.IGNORE_CASE,
    )
    /** A chapter shorter than this, on average, is a section: then only the higher levels of the contents count. */
    private const val SHORT = 2_500
    const val START = "Before the first chapter"

    fun chapters(book: Epub): List<SpokenChapter> {
        val parts = HashMap<Int, Part>()
        fun part(i: Int) = parts.getOrPut(i) { book.part(i) }
        val total = book.spine.indices.sumOf { part(it).length }
        fun starts(depth: Int): List<Pair<Place, String>> {
            val out = LinkedHashMap<Place, String>()
            for (l in book.toc.filter { it.depth <= depth }) {
                val at = Place(l.part, if ('#' in l.target) part(l.part).ids[l.target.substringAfter('#')] ?: 0 else 0)
                // "Part One" and "Chapter 1" on the same page are one chapter.
                out[at] = out[at]?.let { if (l.title in it) it else "$it: ${l.title}" } ?: l.title
            }
            return out.toList().sortedBy { it.first }
        }
        val deepest = book.toc.maxOfOrNull { it.depth } ?: -1
        val marks = (deepest downTo 0).map(::starts).let { l -> l.firstOrNull { it.size < 4 || total / it.size >= SHORT } ?: l.lastOrNull() }.orEmpty()
        // A book without contents, or with one line in them, goes by its files.
        val from = if (marks.size > 1) marks else book.spine.indices.filter { part(it).length > 0 }.mapIndexed { n, i -> Place(i) to (part(i).blocks.firstOrNull { it.kind == Block.Kind.HEADING }?.text?.trim()?.take(80)?.ifEmpty { null } ?: "Part ${n + 1}") }
        val all = if (from.isEmpty() || from.first().first <= Place(0, 0)) from else listOf(Place(0, 0) to START) + from
        return all.mapIndexedNotNull { i, (start, title) ->
            val end = all.getOrNull(i + 1)?.first ?: Place(book.spine.size, 0)
            val text = ArrayList<String>()
            for (p in start.part..minOf(end.part, book.spine.lastIndex)) for (b in part(p).blocks) {
                val at = Place(p, b.at)
                if (at >= start && at < end) words(b)?.let { text += it }
            }
            val name = tidy(title)
            if (text.isEmpty()) return@mapIndexedNotNull null
            // A heading that's a picture is said as the contents call it.
            val top = plain(text.take(4).joinToString(" "))
            if (name != START && plain(name).takeLast(24) !in top && plain(name.substringAfterLast(": ")) !in top) text.add(0, name)
            SpokenChapter(name, text, read = !SKIP.matches(name) && !((name == START || plain(name) == plain(book.title)) && text.sumOf { it.length } < 4_000))
        }
    }

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun tidy(s: String) = s.replace(Regex("""\s+"""), " ").trim()

    /** The words of a paragraph without the little numbers of its footnotes, or null if it has none. */
    private fun words(b: Block): String? {
        if (b.kind != Block.Kind.TEXT && b.kind != Block.Kind.HEADING) return null
        val t = StringBuilder(b.text)
        for (s in b.spans.sortedByDescending { it.from }) {
            val run = b.text.substring(s.from.coerceIn(0, b.text.length), s.to.coerceIn(0, b.text.length))
            val note = s.style and Span.NOTE != 0 || s.style and Span.UP != 0 && s.link != null && run.none { it.isLetter() }
            // Spans can lie over each other: only take out what is still there.
            if (note && t.length >= s.to && t.substring(s.from, s.to) == run) t.deleteRange(s.from, s.to)
        }
        val out = tidy(t.toString())
        if (out.none { it.isLetterOrDigit() }) return null
        return if (b.kind == Block.Kind.HEADING && out.last().isLetterOrDigit()) "$out." else out
    }

    // ---------- The words as they're said ----------

    private val ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
    private val TENS = " | |twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety".split('|')
    private val NTH = mapOf("one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth")

    /** 1851 is "one thousand eight hundred and fifty-one". */
    fun number(n: Long): String = when {
        n < 0 -> "minus ${number(-n)}"
        n < 20 -> ONES[n.toInt()]
        n < 100 -> TENS[(n / 10).toInt()] + if (n % 10 > 0) "-" + ONES[(n % 10).toInt()] else ""
        n < 1000 -> ONES[(n / 100).toInt()] + " hundred" + if (n % 100 > 0) " and " + number(n % 100) else ""
        else -> listOf(1_000_000_000_000L to "trillion", 1_000_000_000L to "billion", 1_000_000L to "million", 1000L to "thousand").first { n >= it.first }.let { (size, name) ->
            number(n / size) + " $name" + (n % size).let { if (it == 0L) "" else if (it < 100) " and " + number(it) else " " + number(it) }
        }
    }

    fun nth(n: Long): String {
        val s = number(n)
        val last = s.takeLastWhile { it.isLetter() }
        return s.dropLast(last.length) + (NTH[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th")
    }

    /** 1851 is "eighteen fifty-one". */
    fun year(n: Int): String = when {
        n % 1000 < 10 -> number(n.toLong())
        n % 100 == 0 -> number(n / 100L) + " hundred"
        else -> number(n / 100L) + " " + if (n % 100 < 10) "oh " + number(n % 100L) else number(n % 100L)
    }

    private fun plural(s: String) = if (s.endsWith("y")) s.dropLast(1) + "ies" else if (s.endsWith("x")) s + "es" else s + "s"
    private fun digits(s: String) = s.map { ONES[it - '0'] }.joinToString(" ")
    private fun long(s: String): Long? = s.replace(",", "").toLongOrNull()?.takeIf { it < 1_000_000_000_000_000 }

    private fun roman(s: String): Int? {
        val v = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)
        var n = 0
        for (i in s.indices) { val a = v[s[i]] ?: return null; val b = s.getOrNull(i + 1)?.let { v[it] ?: return null } ?: 0; n += if (a < b) -a else a }
        // "IIX" and the like aren't numbers.
        return n.takeIf { it > 0 && write(it) == s }
    }
    private fun write(n: Int): String = StringBuilder().also { b -> var r = n; for ((v, s) in listOf(100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) while (r >= v) { b.append(s); r -= v } }.toString()

    private const val NUM = """\d{1,3}(?:,\d{3})+|\d+"""
    private val KINGS = "Henry|Louis|Charles|George|Edward|Richard|James|William|Elizabeth|Mary|John|Pius|Leo|Philip|Frederick|Nicholas|Alexander|Catherine|Peter|Paul|Napoleon|Ramses|Ramesses|Benedict|Gregory|Clement|Urban|Innocent|Otto|Gustav|Christian|Ferdinand|Francis|Alfonso|Leopold|Wilhelm|Ivan|Margrethe|Harald|Olaf|Robert|David|Malcolm|Darius|Xerxes|Ptolemy|Cleopatra|Mehmed|Selim|Murad|Boniface|Julius|Sixtus|Haakon"
    private val COUNTED = "chapter|part|book|volume|vol\\.|act|scene|section|canto|appendix|war|phase|type|figure|table|article|title|day|lesson|letter|stage"
    private val SHORTS = listOf(
        "Mr" to "Mister", "Mrs" to "Missus", "Ms" to "Miz", "Dr" to "Doctor", "Prof" to "Professor", "Capt" to "Captain", "Lt" to "Lieutenant", "Col" to "Colonel", "Gen" to "General", "Sgt" to "Sergeant", "Rev" to "Reverend", "Hon" to "Honourable",
    ).map { (a, b) -> Regex("""\b$a\.(?=\s)""") to b } + listOf(
        Regex("""\b(Jr)\.(?=\s|,|$)""") to "Junior", Regex("""\b(Sr)\.(?=\s|,|$)""") to "Senior", Regex("""\bSt\.(?=\s\p{Lu})""") to "Saint", Regex("""\bSt\.""") to "Street", Regex("""\bMt\.(?=\s\p{Lu})""") to "Mount",
        Regex("""\bi\.\s?e\.,?""") to "that is,", Regex("""\be\.\s?g\.,?""") to "for example,", Regex("""\betc\.(?=\s*[,;)a-z])""") to "et cetera", Regex("""\betc\.""") to "et cetera.", Regex("""\bvs?\.(?=\s)""") to "versus", Regex("""\b[Nn]os?\.\s?(?=\d)""") to "number ",
        Regex("""\bpp?\.\s?(?=\d)""") to "page ", Regex("""\b[Cc]a?\.\s?(?=\d)""") to "about ", Regex("""\bVol\.\s?(?=\d|[IVX])""") to "Volume ", Regex("""\bvol\.\s?(?=\d|[IVX])""") to "volume ",
    )

    /** [text] with its numbers, abbreviations and signs written out, so that no voice has to guess at them. */
    fun say(text: String): String {
        var s = text.replace(Regex("[\u00AD\u200B-\u200D\uFEFF\u2060]"), "").replace('\u00A0', ' ').replace("\u2026", "...").replace(Regex("""\.(\s\.){2,}"""), "...")
        // A line in capitals would be spelled out in places.
        if (s.count { it.isUpperCase() } > 3 && s.none { it.isLowerCase() }) s = Regex("""[\p{Lu}'’]+""").replace(s) { m -> if (m.value.length < 2 || roman(m.value) != null) m.value else m.value.take(1) + m.value.drop(1).lowercase() }
        if (roman(s.trim().trimEnd('.')) != null) return number(roman(s.trim().trimEnd('.'))!!.toLong()).replaceFirstChar { it.uppercase() } + "."
        for ((a, b) in SHORTS) s = a.replace(s, b)
        // "The U.S. Navy", "George F. Hale": a dot there isn't the end of a sentence.
        s = Regex("""\b(?:\p{Lu}\.\s?){2,}(?=\s?[\p{L}\d])""").replace(s) { m -> m.value.filter { it != '.' }.trimEnd() + " " }.replace(Regex("""(?<=\p{L}\s)([A-HJ-Z])\.(?=\s\p{Lu}\p{Ll})"""), "$1")
        s = Regex("""\b($COUNTED)\s+([IVXLC]+)\b""", RegexOption.IGNORE_CASE).replace(s) { m -> roman(m.groupValues[2])?.let { m.groupValues[1] + " " + number(it.toLong()) } ?: m.value }
        s = Regex("""\b($KINGS) ([IVX]+)\b(?!\.\s?\p{Lu}\.)""").replace(s) { m -> roman(m.groupValues[2])?.takeIf { m.groupValues[2].length > 1 || m.groupValues[2] == "V" }?.let { m.groupValues[1] + " the " + nth(it.toLong()) } ?: m.value }
        s = Regex("""\b(II|III|IV|VI|VII|VIII|IX|XI|XII|XIII|XIV|XV|XVI|XVII|XVIII|XIX|XX|XXI)\b""").replace(s) { m -> number(roman(m.value)!!.toLong()) }
        if ("://" in s || "www." in s) s = Regex("""\b(https?://)?(www\.)?([\w-]+(?:\.[\w-]+)+)(/\S*)?""").replace(s) { m -> if (m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty()) m.value else m.groupValues[3].replace(".", " dot ") }
        if (s.any { it.isDigit() }) s = numbers(s)
        s = s.replace(Regex("""\s*(?:—|―|--+)\s*(?=[.,;:!?”’"')\]]|$)"""), "—").replace(Regex("""\s*(?:—|―|--+)\s*(?![\s.,;:!?”’"')\]]|$)|\s+[–-]\s+"""), " — ")
        s = Regex("""(?<=\p{L})/(?=\p{L})""").replace(s, " ")
        s = s.replace("&", " and ").replace("%", " percent").replace("+", " plus ").replace("=", " equals ").replace(Regex("""[*•§†‡|_~^#<>\\{}›‹⁄′″\p{So}\p{Sm}]"""), " ").replace('[', '(').replace(']', ')')
        return s.replace(Regex("""\s+"""), " ").replace(Regex("""\s+(?=[,.;:!?])"""), "").trim()
    }

    private val NEW = Regex("""[.!?]["'”’)]*\s+$""")

    private fun numbers(text: String): String {
        var s = text
        val money = mapOf('$' to ("dollar" to "cent"), '£' to ("pound" to "penny"), '€' to ("euro" to "cent"))
        s = Regex("""([$£€])\s?($NUM)(?:\.(\d{2})(?!\d)|\.(\d+))?( (?:hundred|thousand|million|billion|trillion))?""").replace(s) { m ->
            val (one, small) = money.getValue(m.groupValues[1][0])
            val n = long(m.groupValues[2]) ?: return@replace m.value
            val cents = m.groupValues[3]; val size = m.groupValues[5]
            if (size.isNotEmpty() || m.groupValues[4].isNotEmpty()) number(n) + (cents + m.groupValues[4]).let { if (it.isEmpty()) "" else " point " + digits(it) } + "$size ${one}s"
            else {
                val c = cents.toLongOrNull() ?: 0
                val some = if (c == 0L) "" else number(c) + " " + if (c == 1L) small else if (small == "penny") "pence" else small + "s"
                if (n == 0L && c > 0) some else number(n) + " " + (if (n == 1L) one else one + "s") + if (c > 0) " and $some" else ""
            }
        }
        s = Regex("""\b(\d{1,2}):([0-5]\d)(?::[0-5]\d)?\b""").replace(s) { m -> val min = m.groupValues[2].toLong(); number(m.groupValues[1].toLong()) + if (min == 0L) " o'clock" else if (min < 10) " oh " + number(min) else " " + number(min) }
            .replace(Regex("""o'clock(?= ?[ap]\.?\s?m\b)"""), "")
        s = Regex("""\b([ap])\.\s?m\.(?=\s*(\p{Lu}|$))""").replace(s) { it.groupValues[1].uppercase() + "M." }.replace(Regex("""\b([ap])\.\s?m\.""")) { it.groupValues[1].uppercase() + "M" }
        s = Regex("""\b(\d+(?:,\d{3})*)(st|nd|rd|th)\b""").replace(s) { m -> long(m.groupValues[1])?.let(::nth) ?: m.value }
        s = Regex("""(?<![\d.,])['’]?((?:1[1-9]|20)?\d0)['’]?s\b""").replace(s) { m -> m.groupValues[1].let { d -> if (d.length == 4) d.toInt().let { y -> if (y % 100 == 0) plural(year(y)) else number(y / 100L) + " " + plural(number(y % 100L)) } else plural(number(d.toLong())) } }
        // "1914–18" and "pages 12-15".
        s = Regex("""(?<=\d)\s?[–-]\s?(?=\d)""").replace(s, " to ")
        s = Regex("""\b(\d+)/(\d+)\b""").replace(s) { m -> when (m.value) { "1/2" -> "a half"; "1/4" -> "a quarter"; "3/4" -> "three quarters"; "1/3" -> "a third"; "2/3" -> "two thirds"; else -> m.groupValues[1] + " over " + m.groupValues[2] } }
        for ((c, w) in listOf("½" to "a half", "¼" to "a quarter", "¾" to "three quarters", "⅓" to "a third", "⅔" to "two thirds")) s = s.replace(Regex("""(\d)\s?$c"""), "$1 and $w").replace(c, w)
        // "Section 2.1.4".
        s = Regex("""\b\d+(?:\.\d+){2,}""").replace(s) { it.value.replace(".", " point ") }
        s = Regex("""(\d)\s?°\s?([CF])?\b""").replace(s) { m -> m.groupValues[1] + " degrees" + when (m.groupValues[2]) { "C" -> " Celsius"; "F" -> " Fahrenheit"; else -> "" } }.replace("°", " degrees")
        return Regex("""($NUM)(?:\.(\d+))?""").replace(s) { m ->
            val whole = m.groupValues[1]; val after = m.groupValues[2]
            val n = long(whole)
            val before = s.getOrNull(m.range.first - 1); val next = s.getOrNull(m.range.last + 1)
            val said = when {
                n == null || whole.length > 1 && whole[0] == '0' -> digits(whole.filter { it.isDigit() })
                after.isNotEmpty() -> number(n) + " point " + digits(after)
                ',' !in whole && n in 1100..2099 -> year(n.toInt())
                else -> number(n)
            }
            // A sentence that starts with a number still starts with a capital.
            val first = n != null && NEW.containsMatchIn(s.substring(maxOf(m.range.first - 6, 0), m.range.first))
            (if (before?.isLetter() == true) " " else "") + (if (first) said.replaceFirstChar { it.uppercase() } else said) + if (next?.isLetter() == true) " " else ""
        }
    }

    // ---------- In pieces ----------

    private val END = Regex("""[.!?…]+["'”’)\]]*\s+(?=["'“‘(\[]*[\p{Lu}\d])""")
    private const val LONGEST = 320

    /** A paragraph in sentences, each short enough for the voice to say in one breath. Very short ones stay with the next: on their own they sound odd. */
    fun sentences(text: String): List<String> {
        val cuts = END.findAll(text).filter { m ->
            // Not after a letter with a dot: "J. R. Smith".
            !(text[m.range.first] == '.' && text.getOrNull(m.range.first - 1)?.isUpperCase() == true && text.getOrNull(m.range.first - 2).let { it == null || !it.isLetterOrDigit() })
        }.map { it.range.last + 1 }.toList()
        val out = ArrayList<String>()
        var from = 0
        for (to in cuts + text.length) {
            if (to < text.length && to - from < 25) continue
            var piece = text.substring(from, to).trim()
            while (piece.length > LONGEST) {
                val head = piece.take(LONGEST)
                val at = listOf("; ", ": ", " — ", ", ", " ").firstNotNullOfOrNull { c -> head.lastIndexOf(c).takeIf { it > LONGEST / 3 }?.plus(c.length) } ?: LONGEST
                out += piece.take(at).trim(); piece = piece.drop(at).trim()
            }
            if (piece.isNotEmpty()) out += piece
            from = to
        }
        return out
    }
}
