package app.podcastplayer.pc.player

import app.podcastplayer.core.books.Book
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Looking up series, against a made-up shop. */
class SeriesFinderTest {
    private val file = Files.createTempDirectory("series").resolve("s.json").toFile()
    private val asked = ArrayList<String>()
    private var offline = false

    private fun product(asin: String, title: String, on: String, series: String = "[]") =
        """{"asin":"$asin","title":"$title","authors":[{"name":"Ann Lee"}],"language":"english","format_type":"unabridged","release_date":"$on","series":$series}"""

    private val universe = """{"asin":"U","title":"The Universe","sequence":""}"""
    private fun shop(url: String): String {
        asked += url
        if (offline) throw IOException("offline")
        return when {
            "/S?" in url -> """{"product":{"asin":"S","relationships":[{"asin":"A1","relationship_to_product":"child","sequence":"1"},{"asin":"A2","relationship_to_product":"child","sequence":"2"},{"asin":"P","relationship_to_product":"parent"}]}}"""
            "title=" in url -> """{"products":[${product("X", "Another", "2001-01-01")},${product("A2", "Second Tale", "2011-01-01", """[{"asin":"S","title":"Saga","sequence":"2"}]""")}]}"""
            "contributors" in url -> """{"products":[${product("A1", "First Tale", "2010-01-01")},${product("A2", "Second Tale", "2011-01-01")}]}"""
            else -> """{"products":[${product("A1", "First Tale", "2010-01-01", """[$universe,{"asin":"S","title":"Saga","sequence":"1"}]""")},{"asin":"GONE"}]}"""
        }
    }

    private val books = listOf(
        Book("1", "First Tale", author = "Ann Lee", series = "The Universe", asin = "A1"),
        Book("2", "Second Tale", author = "Ann Lee"),
        Book("3", "Gone Tale", author = "Ann Lee", series = "Saga", seriesPart = "3", asin = "GONE"),
    )

    @Test fun listsAnAuthorsBooks() {
        fun p(asin: String, title: String, on: String, by: String = "Ann Lee", series: String = "[]", more: String = "") =
            """{"asin":"$asin","title":"$title","authors":[{"name":"Bo Ray"},{"name":"$by"}],"language":"english","format_type":"unabridged","release_date":"$on","series":$series$more}"""
        val saga = """[{"title":"The Universe","sequence":""},{"title":"Saga","sequence":"2"}]"""
        val urls = ArrayList<String>()
        val f = SeriesFinder(file, 0) { url ->
            urls += url
            val list = if ("page=0" in url) listOf(
                p("N", "Newest", "2026-05-01"), p("A2", "Second Tale", "2011-01-01", series = saga), p("R", "Second Tale", "2020-01-01"),
                p("F", "Zweite", "2019-01-01").replace("english", "german"), p("Z", "Not Hers", "2018-01-01", by = "Anne Leeds"),
                p("B", "Saga Box", "2017-01-01", series = """[{"title":"Saga","sequence":"1-3"}]"""), p("C", "Chat", "2016-01-01", more = ""","content_delivery_type":"PodcastParent""""),
            ) + List(43) { p("X$it", "Other", "2001-01-01", by = "Somebody") } else listOf(p("O", "Oldest", "1999-01-01", by = "ANN LEE"))
            """{"products":[${list.joinToString(",")}]}"""
        }
        val list = f.author("Ann Lee", 1_000_000_000_000)
        assertEquals(2, urls.size); assertEquals(list, f.author("ann lee", 1_000_000_000_001)); assertEquals(2, urls.size)
        assertEquals(list, SeriesFinder(file, 0) { throw IOException("offline") }.knownAuthor("Ann Lee"))
        val mine = listOf(Book("1", "Second Tale", author = "Ann Lee", asin = "R"), Book("2", "Only Here", author = "Ann Lee", year = "2005"))
        val rows = app.podcastplayer.core.books.Series.byAuthor(list, "english", mine)
        assertEquals(listOf("Newest" to null, "Second Tale" to "1", "Only Here" to "2", "Oldest" to null), rows.map { it.title to it.book?.id })
        val without = app.podcastplayer.core.books.Series.byAuthor(list, "english", emptyList())
        assertEquals("Saga, book 2", without.single { it.title == "Second Tale" }.inSeries)
        assertEquals(listOf("Ann Lee, Jr.", "Bo Ray"), app.podcastplayer.core.books.BookText.authors("Ann Lee, Jr., Bo Ray, Cy Day - translator"))
    }

    @Test fun findsSeriesAndKeepsThem() {
        val f = SeriesFinder(file, 0, ::shop)
        assertTrue(f.due(books, 1_000_000_000_000)); assertTrue(f.refresh(books, 1_000_000_000_000))
        val (named, series) = f.apply(books)
        // The series with a number beats the one that only names the world it's set in.
        assertEquals(listOf("Saga" to "1", "Saga" to "2", "Saga" to "3"), named.map { it.series to it.seriesPart })
        assertEquals(listOf("A1", "A2"), series.single().books.map { it.asin })
        assertFalse(f.due(books, 1_000_000_100_000))
        // Nothing is asked again the next day but what's a week old; and it's all there after a restart, offline.
        asked.clear(); offline = true
        val again = SeriesFinder(file, 0, ::shop)
        assertFalse(again.refresh(books, 1_000_100_000_000)); assertEquals(0, asked.size)
        assertTrue(runCatching { again.refresh(books, 1_001_000_000_000) }.isFailure)
        assertEquals(series, SeriesFinder(file, 0, ::shop).apply(books).second)
    }
}
