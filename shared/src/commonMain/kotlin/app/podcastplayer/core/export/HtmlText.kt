package app.podcastplayer.core.export

import app.podcastplayer.core.xml.XmlParser

/** Turns show-notes HTML into readable Markdown: paragraphs, line breaks, lists and links survive. */
object HtmlText {
    private val link = Regex("""(?is)<a\s[^>]*?href\s*=\s*(["'])(.*?)\1[^>]*>(.*?)</a>""")
    private val tag = Regex("""(?s)<[^>]+>""")
    private val blockEnd = Regex("""(?i)</(p|div|h[1-6]|ul|ol|blockquote|section|article|table|tr)>""")
    private val blockStart = Regex("""(?i)<(p|div|h[1-6]|ul|ol|blockquote|section|article|table|tr)(\s[^>]*)?>""")
    private val br = Regex("""(?i)<br\s*/?>""")
    private val li = Regex("""(?i)<li(\s[^>]*)?>""")
    private val strong = Regex("""(?is)<(b|strong)(\s[^>]*)?>(.*?)</\1>""")
    private val em = Regex("""(?is)<(i|em)(\s[^>]*)?>(.*?)</\1>""")
    private val scriptOrStyle = Regex("""(?is)<(script|style)[^>]*>.*?</\1>""")

    fun toMarkdown(html: String?): String {
        if (html.isNullOrBlank()) return ""
        // Plain text notes: keep as they are.
        if ('<' !in html) return XmlParser.decodeEntities(html).trim()
        var s = html.replace("\r\n", "\n")
        s = scriptOrStyle.replace(s, "")
        s = link.replace(s) { m ->
            val href = XmlParser.decodeEntities(m.groupValues[2]).trim()
            val text = tag.replace(m.groupValues[3], "").trim()
            when {
                href.isEmpty() || href.startsWith("javascript:", ignoreCase = true) -> text
                text.isEmpty() || XmlParser.decodeEntities(text) == href -> href
                else -> "[${escapeBrackets(text)}](${href.replace(" ", "%20").replace(")", "%29")})"
            }
        }
        s = strong.replace(s) { m -> m.groupValues[3].trim().takeIf { it.isNotEmpty() }?.let { "**$it**" }.orEmpty() }
        s = em.replace(s) { m -> m.groupValues[3].trim().takeIf { it.isNotEmpty() }?.let { "*$it*" }.orEmpty() }
        // In HTML, raw newlines are just spaces.
        s = s.replace('\n', ' ')
        s = br.replace(s, "\n")
        s = li.replace(s, "\n- ")
        s = blockStart.replace(s, "\n\n")
        s = blockEnd.replace(s, "\n\n")
        s = tag.replace(s, "")
        s = XmlParser.decodeEntities(s).replace(' ', ' ')
        return s.lines()
            .map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun escapeBrackets(s: String) = s.replace("[", "\\[").replace("]", "\\]")
}
