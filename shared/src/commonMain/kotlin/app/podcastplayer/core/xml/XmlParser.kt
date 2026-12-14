package app.podcastplayer.core.xml

/**
 * Minimal non-validating XML parser producing an [XmlElement] tree.
 *
 * Handles: prolog, comments, processing instructions, DOCTYPE, CDATA,
 * the five XML entities, numeric character references and the common HTML
 * named entities that show up in real feeds. Mismatched closing tags are
 * tolerated by closing back to the nearest matching open element.
 */
object XmlParser {

    /**
     * [consume] sees each element as it closes, with its parent's name and the root element's
     * attributes. Returning true hands the element over: it is left out of the tree, so a caller
     * can handle a long run of elements (a feed's items) one at a time instead of holding them all.
     */
    fun parse(
        input: String,
        consume: ((element: XmlElement, parentName: String, rootAttributes: Map<String, String>) -> Boolean)? = null,
    ): XmlElement {
        val p = Cursor(input)
        val root = Builder("#document", emptyMap())
        val stack = ArrayList<Builder>().apply { add(root) }
        fun attach(done: XmlElement) {
            val parent = stack.last()
            if (consume != null && parent !== root &&
                consume(done, parent.name, stack.getOrNull(1)?.attrs ?: emptyMap())
            ) return
            parent.children.add(done)
        }

        while (!p.atEnd()) {
            if (p.peek() != '<') {
                val raw = p.readUntil('<')
                stack.last().text.append(decodeEntities(raw))
                continue
            }
            when {
                p.startsWith("<!--") -> p.skipPast("-->")
                p.startsWith("<![CDATA[") -> {
                    p.advance(9)
                    stack.last().text.append(p.readUntilSeq("]]>"))
                    p.advance(3)
                }
                p.startsWith("<?") -> p.skipPast("?>")
                p.startsWith("<!") -> skipDeclaration(p)
                p.startsWith("</") -> {
                    p.advance(2)
                    val name = p.readName()
                    p.skipPast(">")
                    val idx = stack.indexOfLast { it.name == name }
                    if (idx > 0) {
                        while (stack.size > idx) {
                            val done = stack.removeAt(stack.size - 1)
                            attach(done.build())
                        }
                    }
                }
                else -> {
                    p.advance(1)
                    val name = p.readName()
                    if (name.isEmpty()) {
                        // A literal '<' in text; keep it.
                        stack.last().text.append('<')
                        continue
                    }
                    val attrs = LinkedHashMap<String, String>()
                    var selfClosing = false
                    while (!p.atEnd()) {
                        p.skipWhitespace()
                        val c = p.peek()
                        if (c == '>') { p.advance(1); break }
                        if (c == '/' && p.peekAt(1) == '>') { p.advance(2); selfClosing = true; break }
                        val attrName = p.readName()
                        if (attrName.isEmpty()) { p.advance(1); continue }
                        p.skipWhitespace()
                        if (p.peek() == '=') {
                            p.advance(1)
                            p.skipWhitespace()
                            val q = p.peek()
                            val value = if (q == '"' || q == '\'') {
                                p.advance(1)
                                val v = p.readUntil(q)
                                p.advance(1)
                                v
                            } else {
                                p.readWhile { !it.isWhitespace() && it != '>' && it != '/' }
                            }
                            attrs[attrName] = decodeEntities(value)
                        } else {
                            attrs[attrName] = ""
                        }
                    }
                    val b = Builder(name, attrs)
                    if (selfClosing) attach(b.build()) else stack.add(b)
                }
            }
        }
        while (stack.size > 1) {
            val done = stack.removeAt(stack.size - 1)
            attach(done.build())
        }
        return root.build().children.firstOrNull()
            ?: throw XmlParseException("No root element")
    }

    private fun skipDeclaration(p: Cursor) {
        // <!DOCTYPE ... [ ... ]>
        var depth = 0
        while (!p.atEnd()) {
            when (p.next()) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) return
            }
        }
    }

    private class Builder(val name: String, val attrs: Map<String, String>) {
        val children = ArrayList<XmlElement>()
        val text = StringBuilder()
        fun build() = XmlElement(name, attrs, children, text.toString())
    }

    private class Cursor(val s: String) {
        var i = 0
        fun atEnd() = i >= s.length
        fun peek(): Char = if (i < s.length) s[i] else '\u0000'
        fun peekAt(offset: Int): Char = if (i + offset < s.length) s[i + offset] else '\u0000'
        fun next(): Char = s[i++]
        fun advance(n: Int) { i = minOf(s.length, i + n) }
        fun startsWith(prefix: String) = s.startsWith(prefix, i)
        fun skipWhitespace() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun readUntil(c: Char): String {
            val start = i
            val end = s.indexOf(c, i).let { if (it < 0) s.length else it }
            i = end
            return s.substring(start, end)
        }
        fun readUntilSeq(seq: String): String {
            val start = i
            val end = s.indexOf(seq, i).let { if (it < 0) s.length else it }
            i = end
            return s.substring(start, end)
        }
        fun skipPast(seq: String) {
            val end = s.indexOf(seq, i)
            i = if (end < 0) s.length else end + seq.length
        }
        inline fun readWhile(pred: (Char) -> Boolean): String {
            val start = i
            while (i < s.length && pred(s[i])) i++
            return s.substring(start, i)
        }
        fun readName(): String = readWhile { it.isLetterOrDigit() || it == ':' || it == '_' || it == '-' || it == '.' }
    }

    private val namedEntities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
        "copy" to "©", "reg" to "®", "trade" to "™", "eacute" to "é",
        "egrave" to "è", "aacute" to "á", "agrave" to "à", "uuml" to "ü",
        "ouml" to "ö", "auml" to "ä", "ccedil" to "ç", "bull" to "•",
        "middot" to "·", "times" to "×", "euro" to "€", "pound" to "£",
    )

    fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val ent = s.substring(i + 1, semi)
                    val decoded = when {
                        ent.startsWith("#x") || ent.startsWith("#X") ->
                            ent.substring(2).toIntOrNull(16)?.let { codePointToString(it) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { codePointToString(it) }
                        else -> namedEntities[ent]
                    }
                    if (decoded != null) {
                        out.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun codePointToString(cp: Int): String? {
        if (cp < 0 || cp > 0x10FFFF) return null
        return if (cp < 0x10000) {
            cp.toChar().toString()
        } else {
            val v = cp - 0x10000
            charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
        }
    }
}
