package app.podcastplayer.pc.player

import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookSeries
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.ShopBook
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.net.URLEncoder

/**
 * Which series the books belong to, and what else is in them, from Audible's public catalogue. It's
 * asked by the books' own Audible numbers (or title and author), without an account.
 */
class SeriesFinder(private val file: File = File(AppFiles.dir, "book-series.json"), pauseMs: Long = 300, get: (String) -> String = Net::text) {
    private val shop = ShopCatalogue(pauseMs, get)

    @Serializable data class Ref(val id: String, val title: String, val part: String? = null)

    /** A book's own entry: the series it's in, and its language. */
    @Serializable data class Known(val series: List<Ref> = emptyList(), val language: String = "")

    @Serializable data class Listed(val id: String, val title: String, val books: List<ShopBook> = emptyList(), val at: Long = 0)

    @Serializable data class Saved(val books: Map<String, Known> = emptyMap(), val series: Map<String, Listed> = emptyMap(), val triedAt: Long = 0,
        /** By the plain name. */
        val authors: Map<String, Listed> = emptyMap(),
    )

    @Volatile private var saved: Saved = runCatching { SyncFiles.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrDefault(Saved())

    /** Something is due: a day since the last look, or books it hasn't asked about. */
    fun due(books: List<Book>, now: Long): Boolean = now - saved.triedAt > DAY || (now - saved.triedAt > HOUR && books.any { it.id !in saved.books })

    /**
     * The one series each book is shown in. The shop puts many in two or three: the one that most
     * of your books are in counts, so they stay together, then the one the file names. A series
     * without numbers is often a whole world of books, and only taken when there's nothing else.
     */
    private fun mains(books: List<Book>): Map<String, Ref> {
        val sizes = books.flatMap { b -> saved.books[b.id]?.series.orEmpty().map { it.id }.distinct() }.groupingBy { it }.eachCount()
        val byTitle = saved.series.values.associateBy { BookText.sortKey(it.title) }
        return books.mapNotNull { b ->
            val tag = b.series?.let(BookText::sortKey)
            val ref = saved.books[b.id]?.series.orEmpty()
                .maxWithOrNull(compareBy<Ref> { it.part != null }.thenBy { sizes[it.id] ?: 0 }.thenBy { BookText.sortKey(it.title) == tag })
                // A book the shop no longer sells still belongs with the others of its series.
                ?: tag?.let { t -> byTitle[t]?.let { Ref(it.id, it.title, b.seriesPart) } }
            ref?.let { b.id to it }
        }.toMap()
    }

    /** The books with their series and number as the shop has them, and those series. */
    fun apply(books: List<Book>): Pair<List<Book>, List<BookSeries>> {
        val refs = mains(books)
        val named = books.map { b -> refs[b.id]?.let { b.copy(series = it.title, seriesPart = it.part ?: b.seriesPart.takeIf { _ -> b.series == it.title }) } ?: b }
        val series = books.mapNotNull { b -> refs[b.id]?.let { it.id to b } }.groupBy({ it.first }, { it.second }).mapNotNull { (id, mine) ->
            val s = saved.series[id] ?: return@mapNotNull null
            val language = mine.mapNotNull { saved.books[it.id]?.language?.ifEmpty { null } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
            BookSeries(id, s.title, Series.tidy(s.books, language, mine.mapNotNull { it.asin }.toSet()))
        }
        return named to series.sortedBy { it.id }
    }

    /** Asks about new books, and once a week about each series. True if something was learnt. */
    @Synchronized
    fun refresh(books: List<Book>, now: Long = System.currentTimeMillis(), progress: (String) -> Unit = {}): Boolean {
        val before = saved
        saved = saved.copy(triedAt = now)
        try {
            val new = books.filter { it.id !in saved.books }
            for ((i, some) in new.filter { it.asin != null }.chunked(50).withIndex()) {
                progress("Looking up series, ${i * 50 + some.size} of ${new.size} books")
                val found = shop.products(some.map { it.asin!! }, "series,product_attrs").associateBy { it.text("asin") }
                saved = saved.copy(books = saved.books + some.associate { it.id to (found[it.asin]?.let(::known) ?: Known()) })
            }
            for (b in new.filter { it.asin == null }) {
                saved = saved.copy(books = saved.books + (b.id to (shop.named(b.title, b.author)?.let(::known) ?: Known())))
            }
            val wanted = mains(books).values.distinctBy { it.id }.filter { now - (saved.series[it.id]?.at ?: 0) > WEEK }
            wanted.forEachIndexed { i, ref ->
                progress("Looking up series, ${i + 1} of ${wanted.size}")
                val list = shop.members(ref.id)
                // An empty answer is no reason to forget what was known.
                val old = saved.series[ref.id]
                saved = saved.copy(series = saved.series + (ref.id to Listed(ref.id, ref.title, list.ifEmpty { old?.books.orEmpty() }, now)))
            }
        } finally {
            // Cut off halfway: what was found is kept, and the rest is asked for next time.
            AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Saved.serializer(), saved))
        }
        return saved.copy(triedAt = 0) != before.copy(triedAt = 0)
    }

    /** The language most of these books are in, as far as the shop said. */
    fun language(books: List<Book>): String {
        fun most(list: Collection<Known>) = list.map { it.language }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        return most(books.mapNotNull { saved.books[it.id] }) ?: most(saved.books.values).orEmpty()
    }

    fun knownAuthor(name: String): List<ShopBook> = saved.authors[BookText.plain(name)]?.books.orEmpty()

    /** What the shop has by an author, in every edition and language; asked at most once a week. */
    @Synchronized
    fun author(name: String, now: Long = System.currentTimeMillis()): List<ShopBook> {
        val key = BookText.plain(name)
        saved.authors[key]?.takeIf { now - it.at < WEEK }?.let { return it.books }
        val found = LinkedHashMap<String, ShopBook>()
        for (page in 0 until 8) {
            val list = shop.by(name, page)
            for (b in list) if (b != null) found[b.asin] = b
            if (list.size < 50) break
        }
        val old = saved.authors[key]
        saved = saved.copy(authors = saved.authors + (key to Listed(key, name, found.values.toList().ifEmpty { old?.books.orEmpty() }, now)))
        AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Saved.serializer(), saved))
        return saved.authors.getValue(key).books
    }

    private fun known(p: JsonObject) = Known(shop.series(p), p.text("language"))

    companion object {
        const val API = "https://api.audible.com/1.0/catalog/products"
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        private const val WEEK = 7 * DAY
    }
}

/** Questions to Audible's public catalogue, which needs no account. */
class ShopCatalogue(private val pauseMs: Long = 300, private val get: (String) -> String = Net::text) {
    /** The series a book is in. */
    fun series(p: JsonObject): List<SeriesFinder.Ref> = p.list("series").map { SeriesFinder.Ref(it.text("asin"), it.text("title"), it.text("sequence").ifBlank { null }) }.filter { it.id.isNotEmpty() }

    fun products(asins: List<String>, groups: String): List<JsonObject> = ask("${SeriesFinder.API}?asins=${asins.joinToString(",") { enc(it) }}&response_groups=$groups").list("products")

    /** The book with this very title, by this author. */
    fun named(title: String, author: String): JsonObject? =
        ask("${SeriesFinder.API}?title=${enc(title)}&author=${enc(author.substringBefore(','))}&num_results=5&response_groups=$ALL").list("products").firstOrNull { p ->
            BookText.sortKey(p.text("title")) == BookText.sortKey(title) && BookText.surname(author(p)) == BookText.surname(author)
        }

    /** What fits some words, which can be a title, an author or a series. */
    fun search(words: String): List<JsonObject> = ask("${SeriesFinder.API}?keywords=${enc(words)}&num_results=25&response_groups=$ALL").list("products")

    /** Every book of a series, in all its editions, languages and dramatisations. */
    fun members(series: String): List<ShopBook> {
        val children = (ask("${SeriesFinder.API}/$series?response_groups=relationships")["product"] as? JsonObject)?.list("relationships").orEmpty().filter { it.text("relationship_to_product") == "child" }
        val part = children.associate { it.text("asin") to it.text("sequence").ifBlank { null } }
        return part.keys.filter { it.isNotEmpty() }.chunked(50).flatMap { products(it, "product_attrs,product_desc,contributors") }.map { book(it, part[it.text("asin")]) }
    }

    /** A page of 50 books by an author, the newest first. Null for one that doesn't count: the shop also finds people with a name that's a little like it, podcasts, and sets of several books ("1-3"). */
    fun by(author: String, page: Int): List<ShopBook?> =
        ask("${SeriesFinder.API}?author=${enc(author)}&num_results=50&page=$page&products_sort_by=-ReleaseDate&response_groups=$ALL").list("products").map { p ->
            val series = p.list("series")
            if (authors(p).none { BookText.plain(it) == BookText.plain(author) } || p.text("content_delivery_type").startsWith("Podcast")) return@map null
            if (series.any { s -> s.text("sequence").let { it.isNotBlank() && it.trim().toDoubleOrNull() == null } }) return@map null
            val main = series.maxByOrNull { it.text("sequence").isNotBlank() }
            book(p, null).copy(inSeries = main?.let { s -> s.text("title") + (s.text("sequence").ifBlank { null }?.let { ", book $it" } ?: "") })
        }

    fun author(p: JsonObject) = authors(p).firstOrNull().orEmpty()

    private fun authors(p: JsonObject) = p.list("authors").map { it.text("name") }

    private fun book(p: JsonObject, part: String?) = ShopBook(p.text("asin"), p.text("title"), part, author(p), p.text("release_date"), p.text("language"), p.text("format_type") == "abridged")

    private fun ask(url: String): JsonObject {
        if (pauseMs > 0) Thread.sleep(pauseMs)
        return SyncFiles.json.parseToJsonElement(get(url)).jsonObject
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object { const val ALL = "series,product_attrs,product_desc,contributors" }
}

private fun JsonObject.text(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
