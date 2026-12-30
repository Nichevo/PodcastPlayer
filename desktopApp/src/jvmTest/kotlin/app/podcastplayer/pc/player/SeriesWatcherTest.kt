package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.WatchedSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Waiting for the next book of a series, against a made-up shop. */
class SeriesWatcherTest {
    private val file = Files.createTempDirectory("watch").resolve("w.json").toFile()
    private var offline = false
    private var asked = 0
    private var storm: String? = null
    private val day = 24 * 3_600_000L

    private fun p(asin: String, title: String, on: String, series: String = "", language: String = "english") =
        """{"asin":"$asin","title":"$title","authors":[{"name":"Mara Ellison"}],"language":"$language","format_type":"unabridged","release_date":"$on","series":[$series]}"""
    private fun s(part: String) = """{"asin":"S","title":"A Salt Coast Mystery","sequence":"$part"}"""

    private fun shop(url: String): String {
        asked++
        if (offline) throw IOException("offline")
        val road = p("A1", "Road", "2019-01-01", s("1")); val tide = p("A2", "Tide", "2021-01-01", s("2"))
        return when {
            "/S?" in url -> """{"product":{"relationships":[${listOf("A1" to "1", "A2" to "2", "D2" to "2").joinToString(",") { (a, n) -> """{"asin":"$a","relationship_to_product":"child","sequence":"$n"}""" }}]}}"""
            "asins=" in url -> """{"products":[$road,$tide,${p("D2", "Gezeiten", "2020-06-01", language = "german")}]}"""
            "author=" in url && "title=" !in url -> """{"products":[${listOfNotNull(storm, p("O", "Another World", "2027-08-01")).joinToString(",")}]}"""
            "title=Road" in url -> """{"products":[$road]}"""
            else -> """{"products":[]}"""
        }
    }

    private val books = listOf(LibraryBook("r", setOf("r"), "Road", "Mara Ellison", "Salt Coast", "1", forms = setOf(BookForm.PAPER), status = ReadStatus.READ), LibraryBook("t", setOf("t"), "Tide", "Mara Ellison", "Salt Coast", "2", forms = setOf(BookForm.PAPER)))
    private val saga = WatchedSeries("Salt Coast", "Mara Ellison")
    private val watcher get() = SeriesWatcher(file, ShopCatalogue(0, ::shop))

    @Test fun findsTheSeriesAndTellsWhenABookIsAnnounced() = runBlocking {
        val w = watcher
        val heard = ArrayList<String>()
        val job = launch(Dispatchers.Unconfined) { w.news.collect { heard += it.series + ": " + it.text } }
        fun look(today: String, at: Long): String { w.refresh(listOf(saga), books, today, at); val rows = SeriesWatch.rows(listOf(saga), w.found.value, books, today); w.tell(rows, today); return SeriesWatch.label(rows[0], today) }
        // The German edition isn't the last one out.
        assertEquals("Nothing announced yet. The last one: Book 2, Tide, 1 Jan 2021", look("2027-01-10", 10 * day))
        assertEquals(listOf("Another World"), w.found.value.getValue(saga.key).also.map { it.title })
        val n = asked
        look("2027-01-10", 10 * day + 3_600_000)
        assertEquals(n, asked, "once a day is enough")
        // Only the author's own list has it so far.
        storm = p("A3", "Storm", "2027-03-14", s("3"))
        assertEquals("Book 3, Storm: 14 Mar 2027 (in 2 months)", look("2027-01-11", 11 * day))
        look("2027-01-12", 12 * day)
        assertEquals(listOf("Salt Coast: Announced: Book 3, Storm, 14 Mar 2027"), heard)
        // The line is down on the day itself: what was known does.
        offline = true
        assertFalse(w.refresh(listOf(saga), books, "2027-03-14", 73 * day))
        assertEquals("Book 3, Storm: out since 14 Mar 2027", look("2027-03-14", 73 * day))
        assertEquals("Salt Coast: Out now: Book 3, Storm", heard.last())
        // Kept over a restart, and forgotten once you stop waiting.
        assertEquals("S", watcher.found.value.getValue(saga.key).id)
        w.refresh(emptyList(), books, "2027-03-14", 73 * day)
        assertTrue(watcher.found.value.isEmpty())
        job.cancel()
    }

    @Test fun aSeriesTheShopDoesNotKnow() {
        val w = watcher
        val other = WatchedSeries("Inland", "Mara Ellison")
        assertTrue(w.refresh(listOf(other), books, "2027-01-10", 10 * day))
        assertNull(w.found.value.getValue(other.key).id)
        assertTrue(SeriesWatch.rows(listOf(other), w.found.value, books, "2027-01-10")[0].let { !it.known && it.also.size == 1 })
    }
}
