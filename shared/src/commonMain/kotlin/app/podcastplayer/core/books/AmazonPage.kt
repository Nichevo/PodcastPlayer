package app.podcastplayer.core.books

import app.podcastplayer.core.xml.XmlParser

/** A book on one of your own Amazon pages. */
data class AmazonBook(val title: String, val author: String, val asin: String?, val link: String?, /** The name of its cover among Amazon's pictures. */ val picture: String? = null)

/** The books on a saved page: everything on your Kindle, or a wish list. */
data class AmazonList(val kindle: Boolean, val books: List<AmazonBook>, /** Things on a wish list that aren't books. */ val others: Int = 0, /** The numbers of samples on a Kindle: you don't have those books. */ val samples: Set<String> = emptySet())

/**
 * Amazon has no way in for other programs, so this reads a page you saved from your own browser:
 * the Kindle library (read.amazon.com/kindle-library) or a wish list.
 */
object AmazonPage {
    private val TITLE = Regex("""id="(?:content-)?title-([A-Z0-9]{10})"[^>]*>""")
    /** Also when the page was saved with its pictures: they keep their names. */
    private val COVER = Regex("""<img[^>]*\sid="(?:content-)?cover-([A-Z0-9]{10})"[^>]*\ssrc="(?:[^"]*/)?([A-Za-z0-9+%-]{8,20})\.[^"/]*"""")
    private val SAMPLE = Regex("""id="(?:sample-cover|library-item-option-sample[a-z-]*)-([A-Z0-9]{10})"""")
    private val WISH = Regex("""<[a-z]+\s[^>]*id="itemName_([^"]+)"[^>]*>""")
    private val CODE = Regex("""/(?:dp|gp/product)/([A-Z0-9]{10})""")
    private val FORMATS = listOf("kindle", "paperback", "hardcover", "audible", "audio cd", "mass market", "library binding", "board book", "spiral")

    /** Null if it's another page, or one saved before the books were on it. */
    fun parse(html: String): AmazonList? {
        val page = html.replace(Regex("""(?is)<(script|style)\b.*?</\1>"""), "")
        val pictures = COVER.findAll(page).associate { it.groupValues[1] to it.groupValues[2] }
        val kindle = TITLE.findAll(page).mapNotNull { m ->
            val asin = m.groupValues[1]
            val title = text(page, m.range.last + 1) ?: return@mapNotNull null
            val by = Regex("""id="(?:content-)?author-$asin"[^>]*>""").find(page, m.range.last)?.let { text(page, it.range.last + 1) }
            AmazonBook(title, names(by.orEmpty()), asin, null, pictures[asin])
        }.distinctBy { it.asin }.toList()
        if (kindle.isNotEmpty()) {
            val samples = SAMPLE.findAll(page).map { it.groupValues[1] }.toSet()
            return AmazonList(true, kindle.filter { it.asin !in samples }, samples = samples)
        }
        val wishes = WISH.findAll(page).mapNotNull { m ->
            val title = (attribute(m.value, "title") ?: text(page, m.range.last + 1))?.ifBlank { null } ?: return@mapNotNull null
            val by = Regex("""id="item-byline-${Regex.escape(m.groupValues[1])}"[^>]*>""").find(page, m.range.last)?.let { text(page, it.range.last + 1) }.orEmpty()
            val asin = attribute(m.value, "href")?.let { CODE.find(it)?.groupValues?.get(1) }
            val format = Regex("""\(([^()]*)\)\s*$""").find(by)?.groupValues?.get(1).orEmpty().lowercase()
            (FORMATS.any { it in format }) to AmazonBook(title, by.replace(Regex("""\s*\([^()]*\)\s*$"""), "").removePrefix("by ").trim().trimEnd(','), asin, asin?.let { "https://www.amazon.com/dp/$it" })
        }.distinctBy { it.second.asin ?: it.second.title }.toList()
        if (wishes.isEmpty()) return null
        return AmazonList(false, wishes.filter { it.first }.map { it.second }, wishes.count { !it.first })
    }

    private fun attribute(tag: String, name: String): String? = Regex("""\s$name="([^"]*)"""").find(tag)?.groupValues?.get(1)?.let { XmlParser.decodeEntities(it).trim() }

    /** The first words after [from], as long as no other named part of the page starts before them. */
    private fun text(page: String, from: Int): String? {
        var at = from
        while (at < page.length) {
            val open = page.indexOf('<', at).let { if (it < 0) page.length else it }
            page.substring(at, open).let { XmlParser.decodeEntities(it).replace(Regex("""\s+"""), " ").trim() }.ifEmpty { null }?.let { return it }
            val close = page.indexOf('>', open)
            if (close < 0 || " id=\"" in page.substring(open, close)) return null
            at = close + 1
        }
        return null
    }

    /** The Kindle library writes "Lee, Ann; Ray, Bo", often with everyone twice, and sometimes "Lee, Ann:Ray, Bo:". */
    private fun names(s: String): String = s.split(';', ':').map { it.trim().trimEnd(',') }.filter { it.isNotEmpty() }.map { n ->
        val p = n.split(',').map { it.trim() }
        if (p.size == 2) "${p[1]} ${p[0]}" else n
    }.distinct().joinToString(", ")
}
