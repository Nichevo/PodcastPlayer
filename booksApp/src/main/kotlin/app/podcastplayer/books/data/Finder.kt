package app.podcastplayer.books.data

import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Catalogue
import app.podcastplayer.core.books.FoundBookDetails
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.SharedBook
import app.podcastplayer.core.export.HtmlText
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

    private val TITLE = listOf(Regex("""(?is)<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']{2,300})["']"""), Regex("""(?is)<title[^>]*>(.{2,300}?)</title>"""))

    private val ISBN = Regex("""(?<!\d)97[89]\d{10}(?!\d)""")
    /** Pages that came instead of the book's own. */
    private val WALL = Regex("""(?i)^(verify\b.*|just a moment.*|robot check|access denied.*|attention required.*|(sorry|page not found|not found|error|404)\b.*|amazon(\.\w+)*|sign in.*|reddit.*)$""")

    /** The book in the name of a shop's page: "Dune: Herbert, Frank: 9780441172719: Amazon.com: Books". */
    internal fun page(name: String, to: String, link: String): SharedBook {
        val bare = name.trim().replace(Regex("""(?i)^amazon[\w.]*:\s+"""), "").split(Regex("""(?i)\s+e?book\s*:|\s+:\s""")).first()
        val s = SharedBook.parse(if (WALL.matches(bare)) to else "$bare $to")
        return s.copy(isbn = s.isbn ?: ISBN.find(name)?.value, link = link)
    }

    /** Opens a link that doesn't say which book it is, and reads the name of the page. */
    suspend fun open(link: String): SharedBook? = withContext(Dispatchers.IO) {
        runCatching {
            Http.client.newCall(Request.Builder().url(link).header("Accept", "text/html").build()).execute().use { r ->
                val to = r.request.url.toString()
                val page = if (r.isSuccessful && r.body.contentType()?.subtype == "html") r.body.source().let { s -> s.request(400_000); s.buffer.snapshot(minOf(s.buffer.size, 400_000).toInt()).utf8() } else ""
                val name = TITLE.firstNotNullOfOrNull { it.find(page)?.groupValues?.get(1) }?.let { HtmlText.toMarkdown(it) }
                page(name.orEmpty(), to, link)
            }
        }.getOrNull()
    }
}
