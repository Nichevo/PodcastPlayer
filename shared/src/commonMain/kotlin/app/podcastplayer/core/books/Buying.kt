package app.podcastplayer.core.books

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** A book as one shop sells it as an ebook. */
@Serializable
data class ShopOffer(val price: Double? = null, val currency: String = "", val link: String = "", /** The shop or the publisher says it comes without copy protection. */ val free: Boolean = false) {
    /** "NZ$14.99", or "Free". */
    val text: String? get() = price?.let { p ->
        if (p == 0.0) "Free" else (Buying.SIGNS[currency] ?: "$currency ") + (kotlin.math.round(p * 100).toLong()).let { c -> "${c / 100}.${(c % 100).toString().padStart(2, '0')}" }
    }
}

/** What was found out about buying a book. A publisher's prices and copy protection are mostly the same in every shop, so one shop's answer says much about the others. */
@Serializable
data class Buying(
    /** Apple's shop, asked for the price in your country and what the publisher says about copy protection. */
    val apple: ShopOffer? = null,
    /** Smashwords sells everything without copy protection. */
    val smashwords: ShopOffer? = null,
    /** When Apple was asked; 0 if it wasn't. */
    val at: Long = 0,
) {
    val asked: Boolean get() = at > 0
    val drmFree: Boolean get() = smashwords != null || apple?.free == true
    /** The price to show: in your own money if it's known. */
    val price: String? get() = (apple ?: smashwords)?.text ?: smashwords?.text
    val amount: Double? get() = apple?.price ?: smashwords?.price

    companion object { internal val SIGNS = mapOf("NZD" to "NZ$", "AUD" to "A$", "USD" to "US$", "CAD" to "CA$", "GBP" to "£", "EUR" to "€") }
}

/** One place to buy a book. */
data class ShopLink(val shop: String, val say: String, val url: String, val price: String? = null, val good: Boolean = false)

object Buy {
    /** Publishers that sell without copy protection have this put in their books' descriptions, in every shop. */
    private val WITHOUT = Regex("""(?i)without\s+(?:any\s+)?(?:digital rights management|DRM\b)|\bDRM[- ]free\b""")

    fun saysFree(about: String): Boolean = WITHOUT.containsMatchIn(about)

    fun key(n: NextBook, l: LibraryBook?): String = BookLibrary.key(l?.title ?: n.title, l?.author ?: n.author)

    /** Several books in one, or something about a book. */
    private val OTHER = Regex("""(?i)\b(box(ed)? ?set|omnibus|bundle|books? \d+ ?(-|–|to|and|&) ?\d+|(complete|entire) (series|collection|saga|trilogy)|summary|study guide|sampler|preview|excerpt|companion|workbook)\b""")

    /** 0 another book, 1 the same but for a subtitle, which can be another of its series; the higher, the surer. The author has to be the same. */
    fun fits(title: String, author: String, shopTitle: String, shopAuthor: String): Int {
        val names = BookText.authors(author).map(BookText::surname).filter { it.isNotEmpty() }
        val theirs = BookText.plain(shopAuthor).split(' ')
        if (names.isEmpty() || names.none { it in theirs }) return 0
        return Goodreads.fit(Goodreads.Title(ShopTitle.of(title).title), "", Goodreads.Title(ShopTitle.of(shopTitle).title)).takeIf { OTHER.containsMatchIn(title) || !OTHER.containsMatchIn(shopTitle) } ?: 0
    }

    /** The one of a shop's [books] (title, how it [fits], offer) that is the book: the surest, and of those the cheapest. */
    fun best(books: List<Triple<String, Int, ShopOffer>>): ShopOffer? {
        val top = books.filter { it.second > 0 }.let { l -> l.filter { it.second == l.maxOf { b -> b.second } } }
        // "Saga: One" and "Saga: Two" are no answer to "Saga".
        if (top.isEmpty() || top[0].second == 1 && top.map { BookText.sortKey(it.first) }.distinct().size > 1) return null
        return top.minBy { it.third.price ?: Double.MAX_VALUE }.third
    }

    /** The question for Apple's shop. [country] is two letters, as in "nz". */
    fun appleUrl(title: String, author: String, country: String): String =
        "https://itunes.apple.com/search?entity=ebook&limit=10&country=${country.lowercase()}&term=" + web("${ShopTitle.of(title).title.substringBefore(':')} ${BookText.authors(author).firstOrNull().orEmpty()}".trim())

    /** The book in Apple's answer, or null if it isn't sold there. Throws if it isn't an answer. */
    fun apple(json: String, title: String, author: String): ShopOffer? {
        val list = Json.parseToJsonElement(json).jsonObject["results"] as? JsonArray ?: throw IllegalArgumentException("No answer")
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return best(list.filterIsInstance<JsonObject>().map { b ->
            Triple(b.text("trackName"), fits(title, author, b.text("trackName"), b.text("artistName")), ShopOffer((b["price"] as? JsonPrimitive)?.doubleOrNull, b.text("currency"), b.text("trackViewUrl").substringBefore('?'), saysFree(b.text("description"))))
        })
    }

    /** Kobo's shops with English pages. */
    private val KOBO = setOf("nz", "au", "us", "ca", "gb", "ie", "sg", "my", "ph", "za", "hk", "in")
    private val ASIN = Regex("""/(?:dp|gp/product|kindle-dbs/product)/([A-Z0-9]{10})""")

    /** Where to buy a book: shops without copy protection first, Amazon last. */
    fun links(title: String, author: String, link: String?, b: Buying?, country: String): List<ShopLink> = buildList {
        val c = country.lowercase()
        val words = web("${ShopTitle.of(title).title} $author".trim())
        val free = b?.drmFree == true
        val about = b?.apple?.text?.let { if (it == "Free") it else "about $it" }
        b?.smashwords?.let { add(ShopLink("Smashwords", "DRM-free, like everything there", it.link, it.text, good = true)) }
        val byPublisher = b?.apple?.free == true
        add(ShopLink("Kobo", if (byPublisher) "DRM-free: download it as an EPUB" else "Its page says \"DRM-Free\" if it is", "https://www.kobo.com/${if (c in KOBO) c else "us"}/en/search?query=$words&fcmedia=Book", about, good = byPublisher))
        add(ShopLink("eBooks.com", if (byPublisher) "DRM-free" else "Has a DRM-free filter beside the results", "https://www.ebooks.com/en-$c/searchapp/searchresults.net?term=$words", about, good = byPublisher))
        if (!free) add(ShopLink("Author's or publisher's own shop", "A web search for a DRM-free copy", "https://duckduckgo.com/?q=" + web("\"${ShopTitle.of(title).title}\" $author ebook DRM-free buy epub")))
        val amazon = link?.takeIf { it.contains("amazon.", ignoreCase = true) || it.contains("://a.co/") }
        val asin = amazon?.let { ASIN.find(it)?.groupValues?.get(1) }
        add(ShopLink("Amazon, for Kindle", if (byPublisher) "Can be downloaded as an EPUB if the publisher allows it there" else "Mostly copy-protected", if (asin != null) "https://www.amazon.com/dp/$asin" else amazon ?: "https://www.amazon.com/s?i=digital-text&k=$words"))
        if (link != null && amazon == null) add(ShopLink("The link you saved", "", link))
    }

    /** What to say above the shops. */
    fun word(b: Buying?): String = when {
        b == null || !b.asked && b.smashwords == null -> "Not looked up yet."
        b.apple?.free == true -> "The publisher sells it without copy protection, in every shop."
        b.smashwords != null -> "Smashwords has it without copy protection."
        b.apple != null -> "No shop we can ask says it's DRM-free. It may still be: look at the shop's page."
        else -> "Apple's shop doesn't have it as an ebook. It may be sold only by Amazon, or not as an ebook."
    }

    private fun web(s: String): String = buildString {
        for (b in s.encodeToByteArray()) { val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.")) append(c.toChar()) else append('%').append(c.toString(16).uppercase().padStart(2, '0')) }
    }
}
