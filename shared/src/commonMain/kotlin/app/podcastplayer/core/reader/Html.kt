package app.podcastplayer.core.reader

import app.podcastplayer.core.xml.XmlParser

/** An element of a page. Names are lower case and without their prefix, except for attributes. */
internal class El(val name: String, val attrs: Map<String, String>, val parent: El?) {
    /** [El]s and [String]s. */
    val children = ArrayList<Any>()
    val elements: List<El> get() = children.filterIsInstance<El>()
    fun attr(name: String): String? = attrs[name] ?: attrs.entries.firstOrNull { it.key.endsWith(":$name") }?.value
    val classes: List<String> = attrs["class"]?.split(' ', '\n', '\t')?.filter { it.isNotEmpty() }.orEmpty()
    /** What it's marked as: "footnote", "noteref", "toc". */
    val types: List<String> = (attrs["epub:type"].orEmpty() + " " + attrs["role"].orEmpty().replace("doc-", "")).split(' ', '\n').filter { it.isNotEmpty() }

    fun all(): Sequence<El> = sequence { for (e in elements) { yield(e); yieldAll(e.all()) } }
    fun first(name: String): El? = all().firstOrNull { it.name == name }
    fun text(): String = StringBuilder().also { b -> fun add(e: El) { e.children.forEach { if (it is El) add(it) else b.append(it) } }; add(this) }.toString().replace(Regex("""\s+"""), " ").trim()
}

/** Reads the pages of a book, and its description. Books are often written a little wrong: whatever comes, it makes something of it. */
internal object Html {
    private val VOID = setOf("br", "img", "hr", "meta", "link", "input", "col", "wbr", "area", "base", "source", "track", "embed", "param")
    /** These end a paragraph that wasn't closed. */
    private val BLOCKS = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "blockquote", "section", "table", "pre", "hr", "dl", "figure", "aside")
    private val ATTRIBUTE = Regex("""([^\s=/"'<>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")

    /** [xml] keeps the names of things that are empty in web pages but not in a book's description. */
    fun parse(text: String, xml: Boolean = false): El {
        val root = El("", emptyMap(), null)
        var at = root
        var i = 0
        fun words(s: String) { if (s.isNotEmpty()) at.children += if ('&' in s) XmlParser.decodeEntities(s) else s }
        while (i < text.length) {
            val open = text.indexOf('<', i)
            if (open < 0) { words(text.substring(i)); break }
            if (open > i) words(text.substring(i, open))
            if (text.startsWith("<!--", open)) { i = text.indexOf("-->", open + 4).let { if (it < 0) text.length else it + 3 }; continue }
            if (text.startsWith("<![CDATA[", open)) {
                val end = text.indexOf("]]>", open + 9).let { if (it < 0) text.length else it }
                at.children += text.substring(open + 9, end)
                i = minOf(end + 3, text.length); continue
            }
            if (text.startsWith("<!", open) || text.startsWith("<?", open)) {
                // A doctype may have its own list in square brackets.
                val list = text.indexOf('[', open)
                val close = text.indexOf('>', open)
                i = (if (list in 0..<close && close >= 0) text.indexOf("]", list).let { if (it < 0) -1 else text.indexOf('>', it) } else close).let { if (it < 0) text.length else it + 1 }; continue
            }
            val next = text.getOrNull(open + 1)
            if (next == null || !(next.isLetter() || next == '/' || next == '_')) { words("<"); i = open + 1; continue }
            val close = end(text, open + 1)
            val body = text.substring(open + 1, close)
            i = minOf(close + 1, text.length)
            if (body.startsWith("/")) {
                val name = local(body.drop(1).trim())
                var e: El? = at
                while (e != null && e.name != name) e = e.parent
                if (e?.parent != null) at = e.parent!!
                continue
            }
            val name = local(body.takeWhile { !it.isWhitespace() && it != '/' })
            val attrs = HashMap<String, String>()
            val rest = body.substring(body.takeWhile { !it.isWhitespace() && it != '/' }.length)
            if (rest.isNotBlank()) for (m in ATTRIBUTE.findAll(rest)) attrs[m.groupValues[1].lowercase()] = (m.groupValues[2] + m.groupValues[3] + m.groupValues[4]).let { if ('&' in it) XmlParser.decodeEntities(it) else it }
            if (!xml && (name in BLOCKS || name == "li") && at.name == (if (name == "li") "li" else "p") && at.parent != null) at = at.parent!!
            if (!xml && (name == "td" || name == "th" || name == "tr")) { if (at.name == "td" || at.name == "th") at = at.parent!!; if (name == "tr" && at.name == "tr") at = at.parent!! }
            val e = El(name, attrs, at)
            at.children += e
            if (body.endsWith("/") || !xml && name in VOID) continue
            if (!xml && (name == "script" || name == "style")) {
                val end = text.indexOf("</$name", i, ignoreCase = true).let { if (it < 0) text.length else it }
                e.children += text.substring(i, end)
                i = text.indexOf('>', end).let { if (it < 0) text.length else it + 1 }
                continue
            }
            at = e
        }
        return root
    }

    private fun local(s: String) = s.substringAfter(':').lowercase()

    /** The end of a tag; a ">" inside quotes doesn't count. */
    private fun end(text: String, from: Int): Int {
        var quote = ' '
        for (i in from until text.length) {
            val c = text[i]
            if (quote != ' ') { if (c == quote) quote = ' ' } else if (c == '"' || c == '\'') quote = c else if (c == '>') return i
        }
        return text.indexOf('>', from).let { if (it < 0) text.length else it }
    }
}

/** What a style sheet says that matters to a reader. Null is "nothing". */
internal data class Look(
    val italic: Boolean? = null, val bold: Boolean? = null, val align: Align? = null,
    /** In widths of the letter m. */
    val indent: Float? = null, val left: Float? = null, val top: Float? = null, val bottom: Float? = null,
    val hidden: Boolean? = null, val breakBefore: Boolean? = null, val smallCaps: Boolean? = null, val raised: Int? = null, val caps: Boolean? = null, val underline: Boolean? = null, val strike: Boolean? = null,
    val keepSpaces: Boolean? = null, val size: Float? = null, val block: Boolean? = null,
) {
    fun plus(o: Look) = Look(
        o.italic ?: italic, o.bold ?: bold, o.align ?: align, o.indent ?: indent, o.left ?: left, o.top ?: top, o.bottom ?: bottom, o.hidden ?: hidden, o.breakBefore ?: breakBefore,
        o.smallCaps ?: smallCaps, o.raised ?: raised, o.caps ?: caps, o.underline ?: underline, o.strike ?: strike, o.keepSpaces ?: keepSpaces, o.size ?: size, o.block ?: block,
    )
}

enum class Align { START, CENTER, END, JUSTIFY }

/** The rules of a book's style sheets. Only what a reader needs of them: which words lean, which lines stand in the middle. */
internal class Css(sheets: List<String>) {
    /** [how] is what stands before it in the selector: ">" inside, "+" right after, "~" somewhere after, " " anywhere inside. */
    private class Part(val how: Char, val tag: String?, val id: String?, val classes: List<String>) { fun fits(e: El) = (tag == null || tag == e.name) && (id == null || e.attrs["id"] == id) && classes.all { it in e.classes } }
    private class Rule(val parts: List<Part>, val weight: Int, val order: Int, val look: Look)

    private val byTag = HashMap<String, MutableList<Rule>>()
    private val byClass = HashMap<String, MutableList<Rule>>()
    private val rest = ArrayList<Rule>()

    init {
        var n = 0
        for (sheet in sheets) for ((selectors, body) in rules(sheet.replace(COMMENT, " "))) {
            val look = look(body)
            if (look == NOTHING) continue
            for (s in selectors.split(',')) {
                val words = Regex("""([>+~])\s*|([^\s>+~]+)""").findAll(s.trim()).map { it.value.trim() }.toList()
                val all = words.mapIndexedNotNull { i, w -> if (w.length == 1 && w[0] in ">+~") null else part(w, words.getOrNull(i - 1)?.singleOrNull()?.takeIf { it in ">+~" } ?: ' ') ?: Part('!', null, null, emptyList()) }
                if (all.isEmpty() || all.any { it.how == '!' }) continue
                val r = Rule(all, all.sumOf { (if (it.id != null) 10_000 else 0) + it.classes.size * 100 + (if (it.tag != null) 1 else 0) }, n++, look)
                val last = all.last()
                if (last.classes.isNotEmpty()) byClass.getOrPut(last.classes[0]) { ArrayList() } += r else if (last.tag != null && last.id == null) byTag.getOrPut(last.tag) { ArrayList() } += r else rest += r
            }
        }
    }

    fun of(e: El): Look {
        val fit = (byTag[e.name].orEmpty() + e.classes.flatMap { byClass[it].orEmpty() } + rest).filter { e.fits(it) }.sortedWith(compareBy({ it.weight }, { it.order }))
        val sheet = fit.fold(NOTHING) { a, r -> a.plus(r.look) }
        return e.attrs["style"]?.let { sheet.plus(look(it)) } ?: sheet
    }

    private fun El.fits(r: Rule): Boolean {
        fun from(e: El, i: Int): Boolean {
            if (!r.parts[i].fits(e)) return false
            if (i == 0) return true
            val above = generateSequence(e.parent) { it.parent }
            return when (r.parts[i].how) {
                '>' -> e.parent?.let { from(it, i - 1) } ?: false
                '+' -> e.before().firstOrNull()?.let { from(it, i - 1) } ?: false
                '~' -> e.before().any { from(it, i - 1) }
                else -> above.any { from(it, i - 1) }
            }
        }
        return from(this, r.parts.size - 1)
    }

    /** The elements before this one in the same place, the nearest first. */
    private fun El.before(): List<El> = parent?.elements.orEmpty().let { l -> l.take(l.indexOfFirst { it === this }.coerceAtLeast(0)).asReversed() }

    companion object {
        val NOTHING = Look()
        private val COMMENT = Regex("""/\*[\s\S]*?\*/""")
        private val PART = Regex("""^([a-zA-Z][\w-]*|\*)?((?:[.#][\w-]+)*)$""")

        private fun part(s: String, how: Char): Part? {
            // ":first-child" and the like can't be told here: such a rule is left out.
            val m = PART.find(s) ?: return null
            val marks = Regex("""[.#][\w-]+""").findAll(m.groupValues[2]).map { it.value }.toList()
            return Part(how, m.groupValues[1].lowercase().takeIf { it.isNotEmpty() && it != "*" }, marks.firstOrNull { it[0] == '#' }?.drop(1), marks.filter { it[0] == '.' }.map { it.drop(1) })
        }

        /** Selector and body of each rule. What's inside "@media" is for special devices, and left out. */
        private fun rules(css: String): Sequence<Pair<String, String>> = sequence {
            var i = 0
            while (true) {
                val open = css.indexOf('{', i)
                if (open < 0) break
                val head = css.substring(i, open).substringAfterLast(';').trim()
                if (head.startsWith("@")) {
                    var depth = 1
                    var j = open + 1
                    while (j < css.length && depth > 0) { if (css[j] == '{') depth++ else if (css[j] == '}') depth--; j++ }
                    i = j; continue
                }
                val close = css.indexOf('}', open).let { if (it < 0) css.length else it }
                yield(head to css.substring(open + 1, close))
                i = minOf(close + 1, css.length)
            }
        }

        private fun em(v: String): Float? {
            val n = Regex("""^-?\d*\.?\d+""").find(v)?.value?.toFloatOrNull() ?: return null
            return when { v.endsWith("em") -> n; v.endsWith("px") -> n / 16; v.endsWith("pt") -> n / 12; v.endsWith("%") -> n / 100 * 30; n == 0f -> 0f; else -> null }
        }

        fun look(body: String): Look {
            var l = NOTHING
            for (d in body.split(';')) {
                val name = d.substringBefore(':', "").trim().lowercase()
                val v = d.substringAfter(':', "").replace("!important", "").trim().lowercase()
                if (name.isEmpty() || v.isEmpty()) continue
                l = when (name) {
                    "font-style" -> l.copy(italic = v == "italic" || v == "oblique")
                    "font-weight" -> l.copy(bold = v == "bold" || v == "bolder" || (v.toIntOrNull() ?: 0) >= 600)
                    "text-align" -> l.copy(align = when (v) { "center" -> Align.CENTER; "right", "end" -> Align.END; "justify" -> Align.JUSTIFY; "left", "start" -> Align.START; else -> l.align })
                    "text-indent" -> l.copy(indent = em(v))
                    "margin-left", "padding-left" -> l.copy(left = (em(v) ?: 0f).let { if (l.left != null) l.left!! + it else it })
                    "margin-top" -> l.copy(top = em(v))
                    "margin-bottom" -> l.copy(bottom = em(v))
                    "margin" -> v.split(Regex("""\s+""")).map(::em).let { m -> l.copy(top = m[0], bottom = m.getOrNull(2) ?: m[0], left = when (m.size) { 1 -> m[0]; 4 -> m[3]; else -> m[1] }) }
                    "display" -> l.copy(hidden = v == "none", block = if (v == "block") true else if (v.startsWith("inline")) false else null)
                    "visibility" -> if (v == "hidden") l.copy(hidden = true) else l
                    "page-break-before", "break-before" -> l.copy(breakBefore = v in setOf("always", "page", "left", "right"))
                    "font-variant", "font-variant-caps" -> l.copy(smallCaps = "small-caps" in v)
                    "vertical-align" -> l.copy(raised = when (v) { "super", "text-top", "top" -> 1; "sub", "text-bottom" -> -1; "baseline" -> 0; else -> l.raised })
                    "text-transform" -> l.copy(caps = v == "uppercase")
                    "text-decoration", "text-decoration-line" -> l.copy(underline = "underline" in v, strike = "line-through" in v)
                    "white-space" -> l.copy(keepSpaces = v.startsWith("pre"))
                    "font-size" -> l.copy(size = when { v.endsWith("em") -> em(v); v.endsWith("%") -> v.dropLast(1).toFloatOrNull()?.div(100); v == "small" || v == "smaller" -> .85f; v == "x-small" -> .7f; v == "large" || v == "larger" -> 1.2f; v == "x-large" -> 1.5f; else -> null })
                    else -> l
                }
            }
            return l
        }
    }
}
