package app.podcastplayer.books.data

import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookPage
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Catalogue
import app.podcastplayer.core.books.FoundBookDetails
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.SharedBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException

/** Finds books in Open Library, a free catalogue without an account. Only the words you look for are sent. */
object Finder {
    private fun get(url: String): String = Http.client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body.string() else throw IOException("HTTP ${r.code}") }

    private val BY = Regex("""(?i)\s+by\s+""")

    suspend fun find(words: String): List<FoundBookDetails> = withContext(Dispatchers.IO) {
        val isbn = Goodreads.isbn(words)
        val url = "https://openlibrary.org/search.json".toHttpUrl().newBuilder()
            .apply { if (isbn != null) addQueryParameter("isbn", isbn) else addQueryParameter("q", words.replace(BY, " ").trim()) }
            .addQueryParameter("limit", "8").addQueryParameter("fields", Catalogue.FIELDS).build().toString()
        // A dropped line is worth another try.
        val answer = try { get(url) } catch (e: IOException) { if (e.message.orEmpty().startsWith("HTTP 4")) return@withContext emptyList() else get(url) }
        // A translated book may come first under its original title: the one called what you typed goes before it.
        val said = BookText.plain(words).split(' ').toSet()
        Catalogue.hits(answer).map { it.book }.sortedByDescending { b -> val t = BookText.plain(b.title + " " + b.author).split(' ').toSet(); said.count { it in t } }.distinctBy { BookLibrary.key(it.title, it.author) }.take(5)
    }

    /** Goodreads' pages are close to a megabyte. */
    private const val MOST = 2_000_000L

    /** Opens a link and reads which book the page is about. Null if it can't be opened. */
    suspend fun open(link: String): SharedBook? = withContext(Dispatchers.IO) {
        runCatching {
            Http.client.newCall(Request.Builder().url(BookPage.address(link)).header("Accept", "text/html").build()).execute().use { r ->
                val to = r.request.url.toString()
                val page = if (r.isSuccessful && r.body.contentType()?.subtype == "html") r.body.source().let { s -> s.request(MOST); s.buffer.snapshot(minOf(s.buffer.size, MOST).toInt()).utf8() } else ""
                BookPage.read(page, to, link)
            }
        }.getOrNull().let { b -> if (b?.author.isNullOrBlank()) runCatching { heard(link) }.getOrNull() ?: b else b }
    }

    /** Some shops don't show their pages to apps: then Audible's catalogue is asked for the words in the link. */
    private fun heard(link: String): SharedBook? {
        val q = BookPage.question(link) ?: return null
        val url = "https://api.audible.com/1.0/catalog/products".toHttpUrl().newBuilder().apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build().toString()
        return BookPage.heard(get(url), link).firstOrNull()
    }
}
