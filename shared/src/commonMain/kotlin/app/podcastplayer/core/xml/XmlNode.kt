package app.podcastplayer.core.xml

/**
 * A small, forgiving XML element tree. Podcast feeds are often slightly broken
 * (unknown HTML entities, stray ampersands), so the parser favours recovering
 * over failing.
 */
class XmlElement(
    /** Qualified name as written in the document, e.g. "itunes:duration". */
    val name: String,
    val attributes: Map<String, String>,
    val children: List<XmlElement>,
    /** Concatenated text and CDATA directly inside this element. */
    val text: String,
) {
    val localName: String get() = name.substringAfter(':')
    val prefix: String? get() = if (':' in name) name.substringBefore(':') else null

    fun attr(name: String): String? = attributes[name]

    /** First child whose qualified name matches exactly. */
    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    fun childrenNamed(name: String): List<XmlElement> = children.filter { it.name == name }

    /** First child whose local name matches, whatever its prefix. */
    fun childLocal(localName: String): XmlElement? = children.firstOrNull { it.localName == localName }

    fun childText(name: String): String? = child(name)?.text?.trim()?.ifEmpty { null }

    override fun toString(): String = "<$name ${attributes}>"
}

class XmlParseException(message: String) : Exception(message)
