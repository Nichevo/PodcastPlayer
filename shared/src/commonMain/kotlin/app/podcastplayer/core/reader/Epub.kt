package app.podcastplayer.core.reader

import kotlinx.serialization.Serializable

/** The files inside a book. */
interface Packed {
    val names: Collection<String>
    /** Unpacked size, or 0. */
    fun size(name: String): Long
    fun bytes(name: String): ByteArray?
    fun text(name: String): String? = bytes(name)?.decodeToString()?.removePrefix("\uFEFF")
}

/** A spot in a book: which of its files, and which letter of the text in it. The same on every device, whatever the page looks like. */
@Serializable
data class Place(val part: Int = 0, val at: Int = 0) : Comparable<Place> {
    override fun compareTo(other: Place): Int = compareValuesBy(this, other, { it.part }, { it.at })
}

/** How a run of letters looks. [size] is against the letters around it. */
data class Span(val from: Int, val to: Int, val style: Int = 0, val size: Float = 1f, val link: String? = null) {
    companion object {
        const val ITALIC = 1; const val BOLD = 2; const val UP = 4; const val DOWN = 8; const val SMALL_CAPS = 16; const val UNDERLINE = 32; const val STRIKE = 64; const val MONO = 128
        /** A link to a footnote. */
        const val NOTE = 256
    }
}

/** A paragraph, heading, picture or line of a part. Sizes are in widths of the letter m. */
class Block(
    val kind: Kind, /** Where it starts in the text of its part. */ val at: Int, val text: String, val spans: List<Span> = emptyList(),
    /** 1 to 6 for a heading. */ val level: Int = 0, val align: Align? = null, val indent: Float = 0f, val left: Float = 0f, val before: Float = 0f, val after: Float = 0f,
    /** "•" or "3." in front of a line of a list. */ val marker: String? = null, /** For a picture: its name in the book. */ val image: String? = null, val newPage: Boolean = false, val keepSpaces: Boolean = false,
) {
    enum class Kind { TEXT, HEADING, IMAGE, RULE }
    val end: Int get() = at + text.length
}

class Part(val index: Int, val name: String, val blocks: List<Block>, val ids: Map<String, Int>, /** Footnotes that are kept out of the text. */ val notes: Map<String, String>) {
    val length: Int = blocks.lastOrNull()?.end ?: 0
    val text: String by lazy { StringBuilder(length).also { b -> blocks.forEach { if (b.isNotEmpty() || it.at > 0) b.append('\n'); b.append(it.text) } }.toString() }
    fun block(at: Int): Int = blocks.binarySearch { it.at.compareTo(at) }.let { if (it >= 0) it else maxOf(-it - 2, 0) }
}

data class TocLine(val title: String, val target: String, val depth: Int, val part: Int)

data class Found(val place: Place, val length: Int, /** The words around it, and where the match is in them. */ val around: String, val from: Int)

/** An EPUB book, opened. Reads its parts when they're asked for. */
class Epub(private val zip: Packed) {
    private val folder: String
    val title: String
    val author: String
    val language: String?
    /** The files of the text in reading order. */
    val spine: List<String>
    val toc: List<TocLine>
    private val sizes: LongArray
    private val total: Long
    private val byName = zip.names.associateBy { it.lowercase() }

    init {
        val opf = zip.text("META-INF/container.xml")?.let { Html.parse(it, xml = true).first("rootfile")?.attr("full-path") } ?: zip.names.firstOrNull { it.endsWith(".opf") } ?: throw IllegalArgumentException("This isn't an EPUB book")
        folder = opf.substringBeforeLast('/', "")
        val root = Html.parse(zip.text(opf) ?: throw IllegalArgumentException("The book's list of contents is missing"), xml = true)
        title = root.first("title")?.text().orEmpty()
        author = root.all().filter { it.name == "creator" }.joinToString(", ") { it.text() }
        language = root.first("language")?.text()?.ifEmpty { null }
        val items = root.all().filter { it.name == "item" }.associateBy { it.attr("id").orEmpty() }
        val refs = root.all().filter { it.name == "itemref" }.mapNotNull { r -> items[r.attr("idref")]?.let { it to (r.attr("linear") != "no") } }.toList()
        // Pages outside the row (a big picture, an answer) come last: links still find them.
        val pages = (refs.filter { it.second } + refs.filter { !it.second }).map { it.first }.filter { i -> i.attr("media-type").let { it == null || "html" in it || "xml" in it && "svg" !in it } || i.attr("href").orEmpty().contains(Regex("""\.x?html?$""")) }
        spine = pages.mapNotNull { it.attr("href")?.let { h -> name(folder, h) } }.distinct().ifEmpty { zip.names.filter { it.contains(Regex("""\.x?html?$""")) }.sorted() }
        if (spine.isEmpty()) throw IllegalArgumentException("The book has no pages")
        sizes = LongArray(spine.size) { maxOf(zip.size(spine[it]), 1) }
        total = sizes.sum()
        val nav = items.values.firstOrNull { "nav" in it.attr("properties").orEmpty().split(' ') }?.attr("href")
        val ncx = (items[root.first("spine")?.attr("toc")] ?: items.values.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" })?.attr("href")
        toc = nav?.let { runCatching { nav(name(folder, it)) }.getOrNull() }?.ifEmpty { null } ?: ncx?.let { runCatching { ncx(name(folder, it)) }.getOrNull() }.orEmpty()
    }

    /** A name in the zip for a link from a file in [folder]. */
    private fun name(folder: String, href: String): String {
        val path = decode(href.substringBefore('#').substringBefore('?'))
        val out = ArrayList<String>()
        for (p in ((if (folder.isEmpty() || path.startsWith("/")) "" else "$folder/") + path).split('/')) when (p) { "", "." -> {}; ".." -> out.removeLastOrNull(); else -> out += p }
        return out.joinToString("/").let { n -> if (n in zip.names) n else byName[n.lowercase()] ?: n }
    }

    private fun decode(s: String): String {
        if ('%' !in s) return s
        val bytes = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val hex = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) { bytes += hex.toByte(); i += 3 } else { s[i].toString().encodeToByteArray().forEach { bytes += it }; i++ }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun target(from: String, href: String): String = name(from.substringBeforeLast('/', ""), href.ifEmpty { "" }).let { n -> (if (href.startsWith("#")) from else n) + if ('#' in href) "#" + decode(href.substringAfter('#')) else "" }

    private fun nav(file: String): List<TocLine> {
        val page = Html.parse(zip.text(file) ?: return emptyList())
        val nav = page.all().filter { it.name == "nav" }.let { l -> l.firstOrNull { "toc" in it.types } ?: l.firstOrNull() } ?: return emptyList()
        val out = ArrayList<TocLine>()
        fun list(e: El, depth: Int) {
            for (c in e.elements) {
                if (c.name == "li") {
                    val label = c.elements.firstOrNull { it.name == "a" || it.name == "span" } ?: c.elements.firstOrNull { it.name != "ol" && it.name != "ul" }?.let { it.first("a") ?: it }
                    val link = label?.takeIf { it.name == "a" }?.attr("href") ?: c.first("a")?.attr("href")
                    if (label != null && link != null) line(label.text(), target(file, link), depth)?.let { out += it }
                    c.elements.filter { it.name == "ol" || it.name == "ul" }.forEach { list(it, depth + 1) }
                } else list(c, depth)
            }
        }
        list(nav, 0)
        return out
    }

    private fun ncx(file: String): List<TocLine> {
        val root = Html.parse(zip.text(file) ?: return emptyList(), xml = true)
        val out = ArrayList<TocLine>()
        fun list(e: El, depth: Int) {
            for (c in e.elements.filter { it.name == "navpoint" }) {
                val link = c.elements.firstOrNull { it.name == "content" }?.attr("src")
                if (link != null) line(c.elements.firstOrNull { it.name == "navlabel" }?.text().orEmpty(), target(file, link), depth)?.let { out += it }
                list(c, depth + 1)
            }
        }
        root.first("navmap")?.let { list(it, 0) }
        return out
    }

    private fun line(title: String, target: String, depth: Int): TocLine? = spine.indexOf(target.substringBefore('#')).takeIf { it >= 0 }?.let { TocLine(title.ifBlank { "Untitled" }, target, depth, it) }

    fun bytes(name: String): ByteArray? = zip.bytes(name)

    private val sheets = HashMap<String, String>()

    /** Reads a part. Takes a moment for a long one: keep what it gives. */
    fun part(index: Int): Part {
        val file = spine[index]
        val root = Html.parse(zip.text(file).orEmpty())
        val css = root.all().mapNotNull { e ->
            when {
                e.name == "link" && "stylesheet" in e.attr("rel").orEmpty().lowercase() && "alternate" !in e.attr("rel").orEmpty().lowercase() -> e.attr("href")?.let { h -> name(file.substringBeforeLast('/', ""), h) }?.let { n -> sheets[n] ?: zip.text(n).orEmpty().also { sheets[n] = it } }
                e.name == "style" -> e.children.filterIsInstance<String>().joinToString("")
                else -> null
            }
        }.toList()
        return PartReader(index, file, Css(css)) { target(file, it) }.read(root.first("body") ?: root)
    }

    /** How far in the book a place is, 0 to 1. [length] is that of its part. */
    fun progress(p: Place, length: Int): Double {
        val before = sizes.take(p.part).sum()
        return ((before + sizes.getOrElse(p.part) { 0L } * (if (length <= 0) 0.0 else p.at.toDouble() / length).coerceIn(0.0, 1.0)) / total).coerceIn(0.0, 1.0)
    }

    /** The part at [progress], and how far in it. */
    fun at(progress: Double): Pair<Int, Double> {
        var left = progress.coerceIn(0.0, 1.0) * total
        for (i in sizes.indices) { if (left < sizes[i] || i == sizes.lastIndex) return i to (left / sizes[i]).coerceIn(0.0, 1.0); left -= sizes[i] }
        return 0 to 0.0
    }
    /** About how many letters the book has: pages are a third marks and tags. */
    val letters: Long get() = total * 2 / 3
    fun share(part: Int): Double = sizes[part].toDouble() / total

    companion object {
        /** Every place where [words] stand, whatever their capitals, accents and kind of apostrophe. */
        fun search(part: Part, words: String): List<Found> = search(part.text, part.index, words)

        internal fun search(text: String, part: Int, words: String): List<Found> {
            val q = same(words.trim())
            if (q.length < 2) return emptyList()
            val plain = same(text)
            val out = ArrayList<Found>()
            var i = plain.indexOf(q)
            while (i >= 0) {
                val from = maxOf(0, i - 40).let { f -> if (f == 0) 0 else text.indexOf(' ', f).let { if (it in f..<i) it + 1 else f } }
                val to = minOf(text.length, i + q.length + 60).let { t -> if (t == text.length) t else text.lastIndexOf(' ', t).let { if (it > i + q.length) it else t } }
                out += Found(Place(part, i), q.length, text.substring(from, to).replace('\n', ' '), i - from)
                i = plain.indexOf(q, i + q.length)
            }
            return out
        }

        private const val ACCENTED = "àáâãäåçèéêëìíîïñòóôõöøùúûüýÿ’‘“”–—\u00A0"
        private const val PLAIN = "aaaaaaceeeeiiiinoooooouuuuyy''\"\"-- "
        /** Letter for letter, so places stay the same. */
        private fun same(s: String): String = StringBuilder(s.length).also { b -> for (c in s) { val l = c.lowercaseChar(); val i = if (l < '\u0080') -1 else ACCENTED.indexOf(l); b.append(if (i >= 0) PLAIN[i] else l) } }.toString()
    }
}

/** Turns a page of a book into paragraphs. */
private class PartReader(private val index: Int, private val file: String, private val css: Css, private val target: (String) -> String) {
    /** What the words are in: handed down from outside to inside. */
    private data class On(
        val style: Int = 0, val size: Float = 1f, val link: String? = null, val align: Align? = null, val indent: Float = 0f, val left: Float = 0f, val caps: Boolean = false, val keepSpaces: Boolean = false, val level: Int = 0,
    )

    private val blocks = ArrayList<Block>()
    private val ids = HashMap<String, Int>()
    private val notes = LinkedHashMap<String, String>()
    private val text = StringBuilder()
    private val spans = ArrayList<Span>()
    private var at = 0
    private var on = On()
    private var before = 0f
    private var newPage = false
    private var marker: String? = null
    private val waiting = ArrayList<String>()

    fun read(body: El): Part {
        children(body, On().let { b -> css.of(body).let { l -> b.copy(align = l.align) } })
        flush(0f)
        waiting.forEach { ids[it] = maxOf(at - 1, 0) }
        return Part(index, file, blocks, ids, notes)
    }

    private fun add(b: Block) { blocks += b; at = b.end + 1; before = 0f; newPage = false }

    /** Ends the paragraph. [after] is the room below it. */
    private fun flush(after: Float) {
        if (!on.keepSpaces) while (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1) else while (text.isNotEmpty() && text.last() == '\n') text.setLength(text.length - 1)
        if (text.isEmpty()) { spans.clear(); if (after > 0 && blocks.isNotEmpty() && blocks.last().after < after) blocks[blocks.lastIndex] = blocks.last().let { b -> Block(b.kind, b.at, b.text, b.spans, b.level, b.align, b.indent, b.left, b.before, after, b.marker, b.image, b.newPage, b.keepSpaces) }; return }
        val s = spans.mapNotNull { if (it.from >= text.length) null else it.copy(to = minOf(it.to, text.length)) }
        add(Block(if (on.level > 0) Block.Kind.HEADING else Block.Kind.TEXT, at, text.toString(), s, on.level, on.align, if (marker != null) 0f else on.indent.coerceIn(-4f, 4f), on.left.coerceIn(0f, 8f), before.coerceIn(0f, 4f), after.coerceIn(0f, 4f), marker, null, newPage, on.keepSpaces))
        text.setLength(0); spans.clear(); marker = null
    }

    private fun mark(e: El) { (e.attrs["id"] ?: if (e.name == "a") e.attrs["name"] else null)?.let { waiting += it } }
    private fun settle(from: Int = text.length) { if (waiting.isNotEmpty()) { waiting.forEach { ids.getOrPut(it) { at + from } }; waiting.clear() } }

    private fun words(s: String, o: On) {
        val from = text.length
        if (o.keepSpaces) text.append(s.replace("\r\n", "\n").replace("\t", "    ")) else for (c in s) {
            // A soft hyphen is a hint for a page of one width: searching and copying go wrong with it.
            if (c == '\u00AD') continue
            if (c == ' ' || c == '\n' || c == '\t' || c == '\r') { if (text.isNotEmpty() && text.last() != ' ' && text.last() != '\n') text.append(' ') } else text.append(if (o.caps) c.uppercaseChar() else c)
        }
        if (text.length == from) return
        (from..<text.length).firstOrNull { !text[it].isWhitespace() }?.let { settle(it) }
        if (o.style != 0 || o.link != null || o.size != 1f) {
            val last = spans.lastOrNull()
            if (last != null && last.to == from && last.style == o.style && last.link == o.link && last.size == o.size) spans[spans.lastIndex] = last.copy(to = text.length) else spans += Span(from, text.length, o.style, o.size, o.link)
        }
    }

    private fun children(e: El, o: On) { var n = 0; for (c in e.children) if (c is El) { if (c.name == "li") n++; element(c, o, n) } else words(c as String, o) }

    private fun picture(name: String, alt: String) {
        // A small picture in the middle of a sentence is mostly a letter or an ornament.
        flush(0f)
        settle()
        add(Block(Block.Kind.IMAGE, at, "\uFFFC", image = name, before = before, after = .5f, align = on.align, newPage = newPage, marker = alt.ifBlank { null }))
    }

    private fun element(e: El, parent: On, nth: Int) {
        val look = LOOKS[e.name]?.plus(css.of(e)) ?: css.of(e)
        if (e.name in SKIP || look.hidden == true) return
        mark(e)
        // The number of a page in the paper book, in the middle of the words.
        if ("pagebreak" in e.types) return
        if (e.name == "aside" && e.types.any { it in NOTES }) { e.attrs["id"]?.let { notes[it] = e.text() }; return }
        when (e.name) {
            "br" -> { if (text.isNotEmpty()) { if (!parent.keepSpaces) while (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1); text.append('\n') }; return }
            "img" -> { e.attr("src")?.takeIf { !it.startsWith("data:") }?.let { picture(target(it), e.attrs["alt"].orEmpty()) }; return }
            "image" -> { e.attr("href")?.takeIf { !it.startsWith("data:") }?.let { picture(target(it), "") }; return }
            "svg" -> { e.elements.forEach { if (it.name == "image" || it.name == "g") element(it, parent, 0) }; return }
            "math" -> { words(e.attrs["alttext"] ?: e.text(), parent); return }
            "hr" -> { flush(0f); add(Block(Block.Kind.RULE, at, "", before = 1f, after = 1f)); return }
        }
        var style = parent.style
        fun set(flag: Int, v: Boolean?) { if (v != null) style = if (v) style or flag else style and flag.inv() }
        set(Span.ITALIC, look.italic); set(Span.BOLD, look.bold); set(Span.SMALL_CAPS, look.smallCaps); set(Span.UNDERLINE, look.underline); set(Span.STRIKE, look.strike)
        if (e.name in MONO) set(Span.MONO, true)
        val block = look.block ?: (e.name in BLOCK)
        if (!block && look.raised != null) { set(Span.UP, look.raised > 0); set(Span.DOWN, look.raised < 0) }
        val href = e.attrs["href"]?.takeIf { e.name == "a" && it.isNotBlank() }
        val link = href?.let { if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(it)) it else target(it) } ?: parent.link
        if (href != null && '#' in href) {
            val t = e.text()
            // "[12]" or "*" raised above the line: a note, also if the book doesn't say so.
            val raised = style and Span.UP != 0 || e.all().any { it.name == "sup" }
            set(Span.NOTE, "noteref" in e.types || t.length <= 6 && (raised && t.any { it.isDigit() } || Regex("""^[\[(]?(\d{1,3}|[*†‡§]+)[])]?$""").matches(t)))
        }
        // The size of a whole paragraph is yours to choose; only words inside it that differ keep theirs.
        val size = if (block) 1f else (parent.size * (look.size ?: 1f)).coerceIn(.6f, 2f)
        var o = parent.copy(style = style, size = size, link = link, caps = look.caps ?: parent.caps, keepSpaces = look.keepSpaces ?: parent.keepSpaces)
        if (!block) { children(e, o); return }

        val level = if (e.name.length == 2 && e.name[0] == 'h' && e.name[1].isDigit()) e.name[1] - '0' else parent.level
        o = o.copy(align = look.align ?: parent.align, indent = look.indent ?: parent.indent, left = parent.left + (look.left ?: 0f).coerceIn(-2f, 4f), level = level)
        val row = e.name == "tr"
        flush(0f)
        if (look.breakBefore == true && blocks.isNotEmpty()) newPage = true
        before = maxOf(before, look.top ?: if (e.name in SPACED) if (level > 0) 1.4f else 1f else 0f)
        if (e.name == "li") marker = if (e.parent?.name == "ol") "${(e.parent.attrs["start"]?.toIntOrNull() ?: 1) + nth - 1}." else "•"
        val outer = on
        on = o
        if (row) e.elements.forEachIndexed { i, c -> if (i > 0 && text.isNotEmpty()) words("  |  ", o.copy(keepSpaces = true)); mark(c); children(c, if (c.name == "th") o.copy(style = o.style or Span.BOLD) else o) } else children(e, o)
        flush(look.bottom ?: if (e.name in SPACED) if (level > 0) .7f else 1f else 0f)
        on = outer
    }

    private companion object {
        val SKIP = setOf("head", "script", "style", "title", "template", "iframe", "audio", "video", "object", "nav", "form", "button", "rt", "rp", "canvas")
        val NOTES = setOf("footnote", "endnote", "rearnote", "note")
        val MONO = setOf("code", "tt", "kbd", "samp", "pre")
        val SPACED = setOf("p", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "ul", "ol", "dl", "table", "figure")
        val BLOCK = SPACED + setOf("body", "div", "section", "article", "li", "dt", "dd", "tr", "thead", "tbody", "tfoot", "caption", "figcaption", "header", "footer", "main", "aside", "address", "center", "hgroup", "details", "summary")
        val LOOKS = mapOf(
            "em" to Look(italic = true), "i" to Look(italic = true), "cite" to Look(italic = true), "dfn" to Look(italic = true), "var" to Look(italic = true), "address" to Look(italic = true),
            "b" to Look(bold = true), "strong" to Look(bold = true), "th" to Look(bold = true), "dt" to Look(bold = true), "u" to Look(underline = true), "ins" to Look(underline = true), "s" to Look(strike = true), "del" to Look(strike = true), "strike" to Look(strike = true),
            "sup" to Look(raised = 1, size = .75f), "sub" to Look(raised = -1, size = .75f), "small" to Look(size = .85f), "big" to Look(size = 1.2f), "center" to Look(align = Align.CENTER), "pre" to Look(keepSpaces = true),
            "blockquote" to Look(left = 1.5f), "dd" to Look(left = 1.5f), "li" to Look(left = 1.5f, top = .2f, bottom = .2f), "figcaption" to Look(align = Align.CENTER, italic = true), "caption" to Look(align = Align.CENTER, italic = true),
        ) + (1..6).associate { "h$it" to Look(bold = true) }
    }
}
