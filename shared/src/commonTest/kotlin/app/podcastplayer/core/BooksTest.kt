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

    @Test fun jsonRoundTrips() {
        val pc = BooksPc(states = listOf(BookState("x", 3, marks = listOf(BookMark(1, 2, "n")))), wishes = mapOf("x" to BookWish(true, 3)), server = BookServerInfo(listOf("a"), 1, "s"))
        assertEquals(pc, BooksPc.parse(pc.toJson())); assertNull(BooksPc.parse("nope"))
    }
}
