package app.podcastplayer.core

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryPc
import app.podcastplayer.core.books.LibrarySync
import app.podcastplayer.core.books.PhoneChange
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.SeriesBook
import app.podcastplayer.core.books.SeriesFound
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.WatchedSeries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SeriesWatchTest {
    private val today = "2027-01-10"
    private val saga = WatchedSeries("Salt Coast", "Mara Ellison")
    private fun mine(title: String, part: String?, series: String? = "The Salt Coast Series", read: Boolean = true, stars: Int = 5, have: Boolean = true) =
        LibraryBook(title, setOf(title), title, "Mara Ellison", series, part, forms = if (have) setOf(BookForm.KINDLE) else emptySet(), status = if (read) ReadStatus.READ else ReadStatus.UNREAD, stars = stars)
    private fun shop(part: String?, title: String, on: String) = SeriesBook("A$title", title, part, "Mara Ellison", on)
    private val old = listOf(shop("1", "Road", "2019-01-01"), shop("2", "Tide", "2021-01-01"))
    private fun row(books: List<SeriesBook>, vararg mine: LibraryBook, day: String = today) = SeriesWatch.rows(listOf(saga), mapOf(saga.key to SeriesFound("S", "Salt Coast", books)), mine.toList(), day).single()

    @Test fun saysWhatComesAndWhatIsOut() {
        val two = arrayOf(mine("Road", "1"), mine("Tide", "2"))
        assertEquals("Nothing announced yet. The last one: Book 2, Tide, 1 Jan 2021", SeriesWatch.label(row(old, *two), today))
        val coming = old + shop("3", "Storm", "2027-03-14")
        assertEquals("Book 3, Storm: 14 Mar 2027 (in 2 months)", SeriesWatch.label(row(coming, *two), today))
        assertEquals("Book 3, Storm: 14 Mar 2027 (tomorrow)", SeriesWatch.label(row(coming, *two, day = "2027-03-13"), "2027-03-13"))
        val out = row(coming, *two, day = "2027-03-14")
        assertEquals("Book 3, Storm: out since 14 Mar 2027", SeriesWatch.label(out, "2027-03-14"))
        // Bought on Kindle, where nobody says it's in the series.
        assertNull(row(coming, *two, mine("Storm", null, series = null, read = false), day = "2027-03-14").next)
        // Ordered ahead: still waiting.
        assertEquals("Storm", row(coming, *two, mine("Storm", "3", read = false)).next?.title)
    }

    @Test fun missedBooksCountAndOldOnesDoNot() {
        // Book 1 was skipped on purpose or lent; 3 and 4 are after the last one you have. 1 was sold anew last month.
        val r = row(listOf(shop("1", "Road", "2026-12-01"), shop("2", "Tide", "2021-01-01"), shop("3", "Storm", "2022-01-01"), shop("4", "Calm", "2023-01-01")), mine("Tide", "2"))
        assertEquals(emptyList(), r.out)
        assertEquals("Older ones you don't have: Book 3, Storm and 1 more", SeriesWatch.missed(r))
        assertEquals("Nothing announced yet. The last one: Book 4, Calm, 1 Jan 2023", SeriesWatch.label(r, today))
        // A short story in between isn't the one you're waiting for.
        val two = row(old + shop("1.5", "Shell", "2026-11-01") + shop("3", "Storm", "2026-06-01"), mine("Road", "1"), mine("Tide", "2"))
        assertEquals("Book 3, Storm: out since 1 Jun 2026 · 1 more", SeriesWatch.label(two, today))
        // None of it is yours: only what's new.
        assertEquals(emptyList(), row(old).out)
        assertEquals("Book 3, Far: no day known yet", SeriesWatch.label(row(old + shop("3", "Far", "2049-12-31"), mine("Tide", "2")), today))
    }

    @Test fun tellsEachThingOnce() {
        val two = arrayOf(mine("Road", "1"), mine("Tide", "2"))
        fun news(books: List<SeriesBook>, told: Map<String, String>?, day: String = today) = SeriesWatch.news(row(books, *two, day = day), told, day)
        val (none, first) = news(old, null)
        assertTrue(none.isEmpty())
        val (announced, second) = news(old + shop("3", "Storm", "2027-03-14"), first)
        assertEquals(listOf("Announced: Book 3, Storm, 14 Mar 2027"), announced)
        assertTrue(news(old + shop("3", "Storm", "2027-03-14"), second).first.isEmpty())
        val (moved, third) = news(old + shop("3", "Storm", "2027-04-01"), second)
        assertEquals(listOf("New day for Book 3, Storm: 1 Apr 2027"), moved)
        val (out, fourth) = news(old + shop("3", "Storm", "2027-04-01"), third, "2027-04-01")
        assertEquals(listOf("Out now: Book 3, Storm"), out)
        assertTrue(news(old + shop("3", "Storm", "2027-04-01"), fourth, "2027-04-02").first.isEmpty())
        // At the first look it's on the page already.
        assertTrue(news(old + shop("3", "Storm", "2027-03-14"), null).first.isEmpty())
    }

    @Test fun offersSeriesYouLoveAndFinished() {
        val books = listOf(mine("Road", "1"), mine("Tide", "2"), mine("A", "1", "Half"), mine("B", "2", "Half"), mine("C", "3", "Half", read = false), mine("D", "1", "So so", stars = 3), mine("E", "2", "So so", stars = 4), mine("F", "1", "One"))
        assertEquals(listOf("The Salt Coast Series"), SeriesWatch.suggest(books, emptyList()).map { it.title })
        assertEquals(emptyList(), SeriesWatch.suggest(books, listOf(saga)))
    }

    @Test fun knowsASeriesUnderAnotherName() {
        assertEquals(3, SeriesWatch.fits("The Salt Coast", "Salt Coast Saga"))
        assertEquals(2, SeriesWatch.fits("Tuesday Knitting Club", "A Tuesday Knitting Club Mystery"))
        assertEquals(0, SeriesWatch.fits("Salt Coast", "Salt Mines"))
    }

    @Test fun thePhoneCanWaitForASeriesToo() {
        val pc = LibraryPc(watched = listOf(saga), found = mapOf(saga.key to SeriesFound("S")))
        fun change(id: String, w: WatchedSeries, on: Boolean) = PhoneChange(id, id.toLong(), today, PhoneChange.Kind.WATCH, series = w, on = on)
        assertEquals(listOf("Salt Coast", "Half"), LibrarySync.shelf(pc, listOf(change("1", WatchedSeries("Half"), true), change("2", WatchedSeries("The Half"), true))).watched.map { it.title })
        assertEquals(emptyList(), LibrarySync.shelf(LibraryPc.parse(pc.toJson())!!, listOf(change("1", WatchedSeries("The Salt Coast"), false))).watched)
    }
}
