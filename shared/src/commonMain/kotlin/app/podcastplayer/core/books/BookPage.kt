package app.podcastplayer.core.books

import app.podcastplayer.core.export.HtmlText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Which book a shop's or reading site's page is about. The words in a link can't be trusted to say
 * it: Amazon's are often the series, or a title the book no longer has.
 */
object BookPage {
    /** The address to read: Amazon's own short one, without what a search or a mail put behind it. */
    fun address(link: String): String {
        val url = link.trim()
        val code = AMAZON.find(url)?.groupValues ?: return url.substringBefore('#')
        return "https://${code[1]}/dp/${code[2]}"
    }

    /** Reads the page [html] that opened at [to], for the [link] that was pasted. Without a title when it says nothing about a book. */
    fun read(html: String, to: String, link: String): SharedBook = amazon(html, link) ?: described(html, link) ?: named(name(html), to, link)

    /** What to ask Audible's catalogue when the page can't be read: unlike others it knows series, and those are often what the link says. */
    fun question(link: String): Map<String, String>? = BookLink.parse(link).title?.let { t -> BookText.plain(t).split(' ').filterNot(::number).joinToString(" ") }?.takeIf { it.length > 2 }
        ?.let { mapOf("keywords" to it, "num_results" to "20", "response_groups" to "product_desc,product_attrs,contributors,series") }

    /** The books in the catalogue's [answer] that have every word of the [link] in their title, series or author, the likeliest first; translations only if there's nothing in English. */
    fun heard(answer: String, link: String): List<SharedBook> {
        val said = BookLink.parse(link).title ?: return emptyList()
        val all = BookText.plain(said).split(' ').filter { it.isNotEmpty() }
        val words = all.filterNot(::number); val part = all.singleOrNull(::number)
        val list = (runCatching { json.parseToJsonElement(answer) }.getOrNull() as? JsonObject)?.get("products") as? JsonArray ?: return emptyList()
        return list.filterIsInstance<JsonObject>().mapNotNull { p ->
            val title = p.word("title") ?: return@mapNotNull null
            val by = (p["authors"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { it.word("name") }.filterNot { it.contains(" - ") || it.contains(" — ") }
            val series = (p["series"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { s -> s.word("title")?.let { it to s.word("sequence") } }
            val pool = BookText.plain((listOf(title, p.word("subtitle").orEmpty()) + by + series.map { it.first }).joinToString(" ")).split(' ').toSet()
            if (by.isEmpty() || words.any { it !in pool }) return@mapNotNull null
            // The series the link names goes before others the book is in.
            val main = series.filter { it.second != null }.maxByOrNull { (name, _) -> BookText.plain(name).split(' ').count { it in words } }
            val exact = BookText.plain(title).let { it == words.joinToString(" ") || it == BookText.plain(said) }
            val score = (if (exact) 4 else 0) + (if (part != null && series.any { it.second == part }) 4 else 0) - (if (p.word("format_type") == "abridged") 1 else 0)
            Triple(score, p.word("language").equals("english", true), SharedBook(title + main?.takeIf { ShopTitle.of(title).series == null }?.let { " (${it.first}, #${it.second})" }.orEmpty(), null, link, by.take(3).joinToString(", ")))
        }.let { l -> if (l.any { it.second }) l.filter { it.second } else l }.sortedByDescending { it.first }.map { it.third }.distinctBy { BookLibrary.key(it.title.orEmpty(), it.author.orEmpty()) }.take(5)
    }

    private fun number(word: String) = word.length < 3 && word.all { it.isDigit() }

    private val AMAZON = Regex("""(?i)^https?://((?:[\w-]+\.)*amazon\.[a-z.]{2,6})/(?:[^?#]*/)?(?:dp|gp/product|gp/aw/d)/([A-Z0-9]{10})(?![A-Z0-9])""")
    private val AUTHOR = Regex("""(?is)<span class="author\b[^>]*>.{0,400}?<a\b[^>]*>([^<]{2,120})</a>(.{0,400}?)</span>""")
    private val PART = Regex("""(?i)>\s*Book (\d{1,3}(?:\.\d+)?)(?: of \d+)?: ([^<]{2,120})<""")
    private val ISBN13 = Regex("""(?s)ISBN-13.{0,300}?\b(97[89])-?(\d{10})\b""")

    private fun amazon(html: String, link: String): SharedBook? {
        val at = html.indexOf("id=\"productTitle\"").takeIf { it >= 0 } ?: return null
        val title = text(html.substring(html.indexOf('>', at) + 1).substringBefore('<')) ?: return null
        // The names stand right below the title; further down are those of other books.
        val near = html.substring(at, minOf(html.length, at + 30_000))
        val people = AUTHOR.findAll(near).map { text(it.groupValues[1]).orEmpty() to it.groupValues[2] }.filter { it.first.isNotEmpty() }.toList()
        val authors = people.filter { it.second.contains("(Author") }.ifEmpty { people.take(1) }.map { it.first }.distinct()
        val series = PART.find(near)?.takeIf { ShopTitle.of(title).series == null }?.let { " (${text(it.groupValues[2])}, #${it.groupValues[1]})" }.orEmpty()
        return SharedBook(title + series, BookLink.parse(link).isbn ?: ISBN13.find(html)?.let { it.groupValues[1] + it.groupValues[2] }, link, authors.joinToString(", "))
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val DATA = Regex("""(?i)<script[^>]+application/ld\+json[^>]*>""")

    /** What Goodreads and most bookshops put in the page for search engines. */
    private fun described(html: String, link: String): SharedBook? = DATA.findAll(html).firstNotNullOfOrNull { m ->
        val book = runCatching { json.parseToJsonElement(html.substring(m.range.last + 1).substringBefore("</script")) }.getOrNull()?.let(::book) ?: return@firstNotNullOfOrNull null
        val title = book.word("name") ?: return@firstNotNullOfOrNull null
        val by = book["author"].let { if (it is JsonArray) it.toList() else listOfNotNull(it) }.mapNotNull { a -> if (a is JsonObject) a.word("name") else (a as? JsonPrimitive)?.contentOrNull?.let(::text) }
        SharedBook(title, BookLink.parse(link).isbn ?: book.word("isbn")?.let(Goodreads::isbn), link, by.distinct().take(3).joinToString(", "))
    }

    private fun book(e: JsonElement): JsonObject? = when (e) {
        is JsonArray -> e.firstNotNullOfOrNull(::book)
        is JsonObject -> if (e["@type"].let { t -> (t as? JsonPrimitive)?.contentOrNull == "Book" || (t as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull == "Book" } == true }) e else e["@graph"]?.let(::book) ?: e["mainEntity"]?.let(::book)
        else -> null
    }

    private fun JsonObject.word(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.let(::text)
    private fun text(s: String): String? = HtmlText.toMarkdown(s).replace(Regex("""\s+"""), " ").trim().ifEmpty { null }

    private val TITLE = listOf(Regex("""(?is)<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']{2,300})["']"""), Regex("""(?is)<title[^>]*>(.{2,300}?)</title>"""))
    private fun name(html: String): String = TITLE.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }?.let(::text).orEmpty()

    private val ISBN = Regex("""(?<!\d)97[89]\d{10}(?!\d)""")
    /** Pages that came instead of the book's own. */
    private val WALL = Regex("""(?i)^(verify\b.*|just a moment.*|robot check|access denied.*|attention required.*|(sorry|page not found|not found|error|404)\b.*|amazon(\.\w+)*|sign in.*|reddit.*)$""")

    /** The book in the name of a shop's page: "Dune: Herbert, Frank: 9780441172719: Amazon.com: Books". */
    fun named(name: String, to: String, link: String): SharedBook {
        val bare = name.trim().replace(Regex("""(?i)^amazon[\w.]*:\s+"""), "").split(Regex("""(?i)\s+e?book\s*:|\s+:\s""")).first()
        val s = SharedBook.parse(if (WALL.matches(bare)) to else "$bare $to")
        return s.copy(isbn = s.isbn ?: ISBN.find(name)?.value, link = link)
    }
}
