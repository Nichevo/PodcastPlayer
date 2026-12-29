package app.podcastplayer.core

import app.podcastplayer.core.books.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BooksTest {
    private fun file(path: String, tags: Map<String, String> = emptyMap(), ms: Long = 1000, chapters: List<BookChapter> = emptyList()) =
        ProbedFile(path, 10, 5, ms, tags, chapters)

    private fun book(id: String, title: String, author: String = "Ann Lee", subtitle: String? = null, series: String? = null, part: String? = null) =
        Book(id, title, subtitle, author, series = series, seriesPart = part, durationMs = 1000)

    @Test fun oneM4bIsOneBook() {
        val g = BookBuilder.group(listOf(file("A/a.m4b", mapOf("album" to "Same")), file("A/b.m4b", mapOf("album" to "Same"))))
        assertEquals(2, g.size)
    }

    @Test fun discsAndTracksMakeOneBook() {
        val names = listOf("Book/CD 2/01.mp3", "Book/CD 1/02.mp3", "Book/CD 10/01.mp3", "Book/CD 1/01.mp3")
        val g = BookBuilder.group(names.map { file(it, mapOf("track" to it.takeLast(6).take(2), "album" to "Tale (Disc ${it.substringAfter("CD ").substringBefore('/')})")) })
        assertEquals(listOf(listOf("Book/CD 1/01.mp3", "Book/CD 1/02.mp3", "Book/CD 2/01.mp3", "Book/CD 10/01.mp3")), g.map { f -> f.map { it.path } })
        val b = BookBuilder.build(g[0])
        assertEquals("Tale", b.title)
        assertEquals(listOf(0L, 1000L, 2000L, 3000L), b.chapters.map { it.startMs })
        assertEquals(2 to 500L, b.partAt(2500))
        assertEquals(3 to 9000L, b.partAt(12000))
    }

    @Test fun looseFilesAndAlbumsApart() {
        assertEquals(2, BookBuilder.group(listOf(file("one.mp3"), file("two.mp3"))).size)
        assertEquals(2, BookBuilder.group(listOf(file("Lee/x.mp3", mapOf("album" to "One")), file("Lee/y.mp3", mapOf("album" to "Two")))).size)
    }

    @Test fun tagsOfAStoreFile() {
        val b = BookBuilder.build(listOf(file("T [B0]/T_ sub [B0].m4b", mapOf("title" to "Tale", "album" to "Tale (Unabridged)", "artist" to "Ann Lee",
            "composer" to "Bo Ray", "series" to "Tales", "part" to "2", "audible_asin" to "B0", "date" to "2010", "comment" to "About"),
            chapters = listOf(BookChapter("Credits", 0), BookChapter("One", 400)))))
        assertEquals("Tale", b.title); assertEquals("Bo Ray", b.narrator); assertEquals("Tales, book 2", b.seriesLabel); assertEquals("About", b.about)
        assertEquals(1, b.chapterAt(500)); assertEquals(1000, b.chapterEnd(1))
        // Its files moved and named differently: still the same book.
        assertEquals(b.id, BookBuilder.build(listOf(file("other.m4b", mapOf("title" to "Tale!", "audible_asin" to "B0")))).id)
        assertTrue(BookFiles.ID.matches(b.id))
    }

    @Test fun untaggedFileIsNamedAfterItself() = assertEquals("Some Book", BookBuilder.build(listOf(file("Some_Book [B01].mp3"))).title)

    @Test fun mergeKeepsTheNewerPlaceTheNewerSpeedAndAllBookmarks() {
        val pc = BookState("x", 100, BookStatus.PLAYING, updatedAt = 10, speed = 2f, speedAt = 30, marks = listOf(BookMark(1, 5), BookMark(2, 6)))
        val phone = BookState("x", 900, BookStatus.PLAYING, updatedAt = 20, speed = 1f, speedAt = 5, marks = listOf(BookMark(1, 5, deleted = true, changedAt = 9), BookMark(3, 7)))
        val m = BookSync.merge(pc, phone)
        assertEquals(900, m.positionMs); assertEquals(2f, m.speed)
        assertEquals(listOf(6L, 7L), m.bookmarks.map { it.positionMs })
        assertEquals(m, BookSync.merge(phone, pc))
    }

    @Test fun newerWishWins() {
        val m = BookSync.mergeWishes(mapOf("a" to BookWish(true, 5), "b" to BookWish(true, 5)), mapOf("a" to BookWish(false, 6), "b" to BookWish(false, 4)))
        assertFalse(m.getValue("a").onPhone); assertTrue(m.getValue("b").onPhone)
    }

    @Test fun statuses() {
        val s = BookState("x").heard(500, 1000, "pc", 7)
        assertEquals(BookStatus.PLAYING, s.status)
        assertEquals(0, s.finished(8).positionMs)
        assertEquals(500, s.with(BookStatus.PLAYING, 9).positionMs)
        assertTrue(BookSync.nearEnd(3_600_000 - 30_000, 3_600_000)); assertFalse(BookSync.nearEnd(3_000_000, 3_600_000)); assertFalse(BookSync.nearEnd(50_000, 60_000))
    }

    @Test fun markedByHandHasNoDateUnlessYouWereInIt() {
        assertEquals(null, BookState("x").with(BookStatus.FINISHED, 9).finishedAt)
        assertEquals(9, BookState("x").heard(500, 1000, "pc", 7).with(BookStatus.FINISHED, 9).finishedAt)
    }

    @Test fun listeningIsCounted() {
        val m = BookMeter()
        assertEquals(listOf(0L, 10_000L, 4_000L, 0L, 0L, 0L), listOf(m.beat(true, 100), m.beat(true, 10_100), m.beat(false, 14_100), m.beat(false, 90_000), m.beat(true, 95_000), m.beat(true, 9_000_000)))
        val d = BookDays.add(BookDays.add(BookDays.add(emptyList(), 5, "a", 10, 20), 5, "a", 1, 2), 6, "a", 3, 3)
        assertEquals(listOf(BookDay(5, "a", 11, 22), BookDay(6, "a", 3, 3)), d)
        // A phone that was set up anew doesn't take away what it said before.
        assertEquals(d, BookDays.keep(d, listOf(BookDay(6, "a", 1, 1))))
    }

    @Test fun bookStats() {
        val day = 86_400_000L
        val today = 20_454L // 1 January 2026
        val books = listOf(book("1", "One"), book("2", "Two"), book("3", "Three"))
        val states = listOf(BookState("1", status = BookStatus.FINISHED, finishedAt = today * day), BookState("2", status = BookStatus.FINISHED), BookState("3", 5, BookStatus.PLAYING)).associateBy { it.id }
        val h = BookHistory(books, states, listOf(BookDay(today - 1, "3", 100, 200), BookDay(today, "3", 50, 50), BookDay(today, "1", 60, 60)))
        val zone = app.podcastplayer.core.util.ZoneOffsets.UTC
        fun of(k: app.podcastplayer.core.stats.PeriodKind, at: Int = 0) = BookStats.report(h, app.podcastplayer.core.stats.Periods.of(k, at, today), zone)
        val year = of(app.podcastplayer.core.stats.PeriodKind.YEAR)
        assertEquals(110L to listOf("1"), year.listenedMs to year.finished.map { it.id }); assertEquals(listOf("1", "3"), year.books.map { it.id })
        val all = of(app.podcastplayer.core.stats.PeriodKind.ALL)
        assertEquals(210L to listOf("1", "2"), all.listenedMs to all.finished.map { it.id }); assertEquals(2, all.daysListened)
        assertEquals(listOf(100L, 110L), BookStats.months(h, today, 2).map { it.listenedMs })
        assertTrue(of(app.podcastplayer.core.stats.PeriodKind.YEAR, -2).isEmpty)
    }

    @Test fun fileForGoodreads() {
        val books = listOf(book("1", "The \"One\", Again").copy(author = "Ann Lee, Bo Ray", year = "2010"), book("2", "Two"), book("3", "Three"))
        val states = books.associate { it.id to BookState(it.id, status = BookStatus.FINISHED, finishedAt = 5) } + ("3" to BookState("3"))
        val there = Goodreads.parse("Title,Author,Exclusive Shelf\nTwo,${books[1].author},read\n")!!
        assertEquals(listOf("1"), Goodreads.missing(books, states, there).map { it.id }); assertEquals(listOf("1", "2"), Goodreads.missing(books, states, emptyList()).map { it.id })
        val back = Goodreads.parse(Goodreads.export(books.take(1), states) { "2026/01/02" })!!.single()
        assertEquals(GoodreadsBook("The \"One\", Again", listOf("Ann Lee", "Bo Ray"), "read", "2026/01/02", "Audiobook", year = "2010"), back)
    }

    @Test fun shelf() {
        val books = listOf(book("1", "The Zebra", series = "S", part = "10"), book("2", "Apple", series = "S", part = "2"), book("3", "Middle"))
        val states = mapOf("3" to BookState("3", 5, BookStatus.PLAYING, lastPlayedAt = 4))
        val a = BookShelf.arrange(books, states)
        assertEquals(listOf("Playing now", "The rest of the library"), a.map { it.title })
        assertEquals(listOf("2", "1"), a[1].books.map { it.id })
        assertEquals(listOf("2", "1"), BookShelf.arrange(books, emptyMap(), sort = BookSort.SERIES)[0].books.map { it.id })
        assertEquals(1, BookShelf.arrange(books, states, query = "zebra lee").sumOf { it.books.size })
        assertEquals(listOf("1"), BookShelf.arrange(books, states, BookFilter.ON_PHONE, onPhone = setOf("1")).flatMap { it.books }.map { it.id })
    }

    private val csv = "Book Id,Title,Author,Author l-f,Additional Authors,Date Read,Exclusive Shelf,My Review\r\n" +
        "1,\"The Way of Things (The Archive, #1)\",Ann Lee,\"Lee, Ann\",,2020/03/04,read,\"Long, with \"\"quotes\"\"\nand lines\"\r\n" +
        "2,Alien: Out There,Tim Bo,\"Bo, Tim\",,,read,\r\n3,Later,Ann Lee,\"Lee, Ann\",,,to-read,\r\n4,Alien: Down Here,Tim Bo,,,,read,\r\n5,Shared Title,Someone Else,,,,read,\r\n"

    @Test fun goodreads() {
        val g = Goodreads.parse(csv)!!
        assertEquals(5, g.size); assertEquals("2020/03/04", g[0].dateRead)
        assertNull(Goodreads.parse("a,b\n1,2"))
        val lib = listOf(book("w", "The Way of Things", "Ann Lée"), book("l", "Later"), book("o", "Alien", "Tim Bo", "Out There"),
            book("n", "Alien", "Tim Bo", "New Story"), book("s", "Shared Title", "Ann Lee"))
        val m = Goodreads.match(lib, g).associateBy { it.book.id }
        assertEquals(setOf("w", "o", "n"), m.keys)
        assertTrue(m.getValue("w").sure); assertTrue(m.getValue("o").sure); assertFalse(m.getValue("n").sure)
    }

    /** The ways shops and readers write one title, all found; and other books of the same series, at most as a maybe. */
    @Test fun goodreadsTitlesWrittenDifferently() {
        fun g(title: String) = GoodreadsBook(title, listOf("Ann Lee"), "read")
        val read = listOf(g("The Second Tale (Saga #2)"), g("Saga (Saga #1)"), g("Saga: War and Peace"), g("Few of Us (All of Us) (Few, #1)"),
            g("Shops 3 (Shops, #3)"), g("Dreams: Endless Nights"), g("One-Way Road (Roads, #1)"), g("Twice (Twins, #3)"))
        val lib = listOf(book("2", "Saga: The Second Tale, Volume 2", "Ann Lee"), book("1", "Saga, Volume 1", "Ann Lee"), book("9", "Saga: Last Days", "Ann Lee", "Saga, Volume 9"),
            book("f", "Few of Us (All of Us)", "Ann Lee", "Few, Book 1"), book("s", "Shops, Book 3", "Ann Lee", "Shops, Book 3"), book("s2", "Shops, Book 2", "Ann Lee"),
            book("d", "Dreams", "Ann Lee"), book("r", "Roads: One Way Road", "Ann Lee"),
            book("t", "Twice", "Ann Lee").copy(series = "Twins", seriesPart = "3"), book("u", "Twice", "Ann Lee", "Twins, Book 3").copy(series = "Twins", seriesPart = "3"))
        val m = Goodreads.match(lib, read).associate { it.book.id to it.sure }
        assertEquals(mapOf("2" to true, "1" to true, "f" to true, "s" to true, "d" to false, "9" to false, "r" to true, "t" to true, "u" to true), m)
    }

    private fun shop(asin: String, title: String, part: String?, on: String, language: String = "english", abridged: Boolean = false) = ShopBook(asin, title, part, "Ann Lee", on, language, abridged)

    @Test fun seriesTidied() {
        val s = Series.tidy(listOf(
            shop("a1", "First Tale", "1", "2010-01-01"), shop("a2", "First Tale (Saga, Book One)", "1", "2012-01-01"), shop("a3", "First Tale: Saga Book 1", "1", "2024-01-01"),
            shop("b", "Second Tale", "2", "2011-01-01"), shop("x", "Zweite", "2", "2011-02-01", "german"), shop("d", "Second Tale [Dramatized Adaptation]", "2", "2015-01-01"),
            shop("set", "Saga: Books 1-2", "1-2", "2016-01-01"), shop("no", "Third Tale", "3", "2200-01-01"), shop("ab", "Second Tale", "2", "2009-01-01", abridged = true),
            shop("e", "A Side Tale", null, "2020-01-01"), shop("gone", "", "4", ""), shop("n", "Prequel", "1", "2027-05-06"),
        ), "english")
        assertEquals(listOf("a1", "b", "e", "n"), s.map { it.asin })
    }

    /** Old volumes sold again aren't news, and neither is another spelling a second book. */
    @Test fun seriesReissues() {
        val s = Series.tidy(listOf(shop("a", "First Tale", "1", "2010-01-01"), shop("b", "Second Tale", "2", "2026-06-01"), shop("c", "Ann Code of Honor", "3", "2015-01-01"),
            shop("c2", "Ann's Code of Honour", "3", "2015-01-02"), shop("h", "Between Tales", "2.5", "2026-06-01"), shop("d", "Fourth Tale", "4", "2026-07-01")), "english")
        assertEquals(listOf("a", "c", "b", "h", "d"), s.map { it.asin })
        assertEquals(listOf("y"), Series.tidy(listOf(shop("x", "Tale", "1", "2010-01-01"), shop("y", "Tale", "1", "2012-01-01")), "", setOf("y")).map { it.asin })
        val v = Series.view(BookSeries("S", "Saga", s), listOf(book("1", "First Tale", "Ann Lee", series = "Saga", part = "1")))
        assertEquals(listOf("h", "d"), v.rows.filter { Series.news(it, "2026-12-29") != null }.map { it.key })
    }

    @Test fun seriesView() {
        val s = BookSeries("S", "Saga", listOf(SeriesBook("a", "First Tale", "1", "Ann Lee", "2010-01-01"), SeriesBook("b", "Second Tale", "2", "Ann Lee", "2026-03-01"),
            SeriesBook("c", "Third Tale", "3", "Ann Lee", "2027-03-14"), SeriesBook("z", "Old Tale", "0.5", "Ann Lee", "2001-01-01")))
        // The library's copy of the first is another edition, and it has one the shop doesn't list.
        val lib = listOf(book("1", "First Tale: Saga, Book 1", "Ann Lee", series = "Saga", part = "1"), book("9", "Lost Tale", "Ann Lee", series = "Saga"), book("q", "Other"))
        val v = Series.view(s, lib)
        assertEquals(listOf("z", "1", "b", "c", "9"), v.rows.map { it.key })
        val today = "2026-12-29"
        assertEquals(listOf(null, null, SeriesNews.NEW, SeriesNews.COMING, null), v.rows.map { Series.news(it, today) })
        assertEquals("2 of 5 books, 1 finished", Series.summary(v, mapOf("1" to BookState("1", status = BookStatus.FINISHED))))
        val notes = Goodreads.notes(lib, listOf(s), listOf(GoodreadsBook("Second Tale (Saga, #2)", listOf("Ann Lee"), "read", "2026/04/01", "Hardcover"),
            GoodreadsBook("Third Tale (Saga, #3)", listOf("Ann Lee"), "to-read", null, "Hardcover"), GoodreadsBook("Old Tale", listOf("Ann Lee"), "to-read", null, "Paperback", 1)))
        assertEquals(setOf("b", "z"), notes.keys)
        assertEquals("New, out 1 Mar 2026 · Goodreads: Read 2026, Hardcover", Series.label(v.rows[2], emptyMap(), emptyMap(), notes, today))
        assertFalse(Series.isNews(v.rows[2], notes, today)); assertTrue(Series.isNews(v.rows[3], notes, today))
        assertEquals("Coming 14 Mar 2027 · On paper", Series.label(v.rows[3], emptyMap(), mapOf("c" to PaperMark(true, 1)), notes, today))
        assertTrue(Series.onPaper("z", emptyMap(), notes)); assertFalse(Series.onPaper("z", mapOf("z" to PaperMark(false, 1)), notes)); assertFalse(Series.onPaper("b", emptyMap(), notes))
        assertEquals(listOf("S"), Series.views(listOf(s, BookSeries("N", "None")), lib, notes, today).map { it.id })
    }

    @Test fun jsonRoundTrips() {
        val pc = BooksPc(states = listOf(BookState("x", 3, marks = listOf(BookMark(1, 2, "n")))), wishes = mapOf("x" to BookWish(true, 3)), server = BookServerInfo(listOf("a"), 1, "s"))
        assertEquals(pc, BooksPc.parse(pc.toJson())); assertNull(BooksPc.parse("nope"))
    }
}
