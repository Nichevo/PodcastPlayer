package app.podcastplayer.core.opml

import app.podcastplayer.core.xml.XmlElement
import app.podcastplayer.core.xml.XmlParser

data class OpmlFeed(val title: String?, val feedUrl: String)

/** Reads and writes OPML subscription lists, the format every podcast app can export. */
object Opml {

    /** Returns every outline with an xmlUrl, at any depth, de-duplicated by URL. */
    fun parse(xml: String): List<OpmlFeed> {
        val root = XmlParser.parse(xml)
        val body = root.childLocal("body") ?: return emptyList()
        val out = LinkedHashMap<String, OpmlFeed>()
        fun walk(e: XmlElement) {
            for (c in e.children) {
                if (c.localName != "outline") continue
                val url = (c.attr("xmlUrl") ?: c.attr("xmlurl") ?: c.attr("url"))?.trim()
                if (!url.isNullOrEmpty() && (c.attr("type") == null || c.attr("type") == "rss" || c.attr("type") == "link")) {
                    if (url !in out) out[url] = OpmlFeed(c.attr("text") ?: c.attr("title"), url)
                }
                walk(c)
            }
        }
        walk(body)
        return out.values.toList()
    }

    fun write(feeds: List<OpmlFeed>, title: String = "PodcastPlayer subscriptions"): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<opml version=\"1.0\">\n")
        append("  <head>\n    <title>").append(escape(title)).append("</title>\n  </head>\n")
        append("  <body>\n")
        for (f in feeds) {
            val t = escape(f.title ?: f.feedUrl)
            append("    <outline type=\"rss\" text=\"").append(t).append("\" title=\"").append(t)
                .append("\" xmlUrl=\"").append(escape(f.feedUrl)).append("\" />\n")
        }
        append("  </body>\n</opml>\n")
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
