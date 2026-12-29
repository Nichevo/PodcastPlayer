package app.podcastplayer.core

import app.podcastplayer.core.books.*
import kotlin.test.*

class BookLibraryTest {
    private fun ebook(title: String, author: String, form: BookForm = BookForm.EPUB, series: String? = null, part: String? = null, isbn: String? = null, id: String = "$title$form") =
        Ebook(id, form, title, author, series, part, isbn = isbn)
    private fun read(title: String, author: String, shelf: String = "read", date: String? = null, stars: Int = 0) = GoodreadsBook(title, listOf(author), shelf, date, stars = stars)
    private fun build(s: LibrarySources) = BookLibrary.build(s)

    @Test fun oneBookInSeveralFormsIsOneLine() {
        val r = build(LibrarySources(
            ebooks = listOf(ebook("The Salt Road", "Mara Ellison"), ebook("The Salt Road", "Ellison, Mara", BookForm.PDF)),
            audio = listOf(Book("a1", "The Salt Road", author = "Mara Ellison")),
            listed = listOf(ListedBook("The Salt Road (Salt Coast Book 1)", "Mara Ellison", BookForm.KINDLE)),
            goodreads = listOf(read("The Salt Road (Salt Coast, #1)", "Mara Ellison", date = "2025/08/14", stars = 4)),
        ))
        val b = r.books.single()
        assertEquals(setOf(BookForm.EPUB, BookForm.PDF, BookForm.AUDIO, BookForm.KINDLE), b.forms)
        assertEquals("Salt Coast" to "1", b.series to b.seriesPart)
        assertEquals(ReadStatus.READ, b.status)
        assertEquals("2025-08-14", b.finishedOn)
        assertEquals(4, b.stars)
        assertTrue(r.asks.isEmpty())
    }

    @Test fun goodreadsBooksWithoutACopyAreThere() {
        val r = build(LibrarySources(goodreads = listOf(read("Clockwise", "Aidan Roy"), read("Cold Station", "Hana Whitlock", "to-read"))))
        assertEquals(2, r.books.size)
        assertTrue(r.books.none { it.have })
        assertTrue(r.books.first { it.title == "Cold Station" }.wanted)
        assertEquals(0, LibraryShelf.page(r.books, LibraryView()).shown)
        assertEquals(listOf(0, 2), LibraryShelf.page(r.books, LibraryView()).facets.getValue(Facet.COPY).map { it.count })
    }

    @Test fun subtitlesJoinUnlessThereAreTwo() {
        val one = build(LibrarySources(ebooks = listOf(ebook("Hail Mary: A Novel", "Ann Lee")), goodreads = listOf(read("Hail Mary", "Ann Lee"))))
        assertEquals(1, one.books.size)
        val two = build(LibrarySources(ebooks = listOf(ebook("Saga: One Night", "Ann Lee"), ebook("Saga: Two Days", "Ann Lee")), goodreads = listOf(read("Saga", "Ann Lee"))))
        assertEquals(3, two.books.size)
        assertEquals(2, two.asks.size)
        val q = two.asks.first { it.a.title.contains("One") || it.b.title.contains("One") }
        val yes = build(LibrarySources(ebooks = listOf(ebook("Saga: One Night", "Ann Lee"), ebook("Saga: Two Days", "Ann Lee")), goodreads = listOf(read("Saga", "Ann Lee")), same = mapOf(q.question to true)))
        assertEquals(2, yes.books.size)
    }

    @Test fun differentBooksStayApart() {
        val r = build(LibrarySources(ebooks = listOf(ebook("Home", "Ann Lee"), ebook("Home", "Bo Ray"), ebook("Saga", "Ann Lee", series = "Saga", part = "1"), ebook("Saga 2", "Ann Lee", series = "Saga", part = "2"))))
        assertEquals(4, r.books.size)
        val no = LibrarySources(ebooks = listOf(ebook("Rain", "Ann Lee", isbn = "9780000000001"), ebook("Rain: A Story", "Ann Lee", isbn = "9780000000001")))
        assertEquals(1, build(no).books.size)
        val q = BookLibrary.question(BookLibrary.key("Rain", "Ann Lee"), BookLibrary.key("Rain: A Story", "Ann Lee"))
        assertEquals(2, build(no.copy(same = mapOf(q to false))).books.size)
    }

    @Test fun aTitleWithoutAnAuthorIsAskedAbout() {
        val r = build(LibrarySources(ebooks = listOf(ebook("Quiet Machines", "", BookForm.PDF), ebook("Quiet Machines", "Ruth Adair"))))
        assertEquals(2, r.books.size)
        assertEquals(1, r.asks.size)
    }

    @Test fun startAndEndAreKept() {
        val s = LibrarySources(ebooks = listOf(ebook("Home", "Ann Lee")))
        val b0 = build(s).books.single()
        val n1 = BookLibrary.with(BookNotes(), b0, ReadStatus.READING, 1, "2026-12-01")
        val b1 = build(s.copy(notes = mapOf(b0.id to n1))).books.single()
        assertEquals(ReadStatus.READING, b1.status)
        assertEquals("2026-12-01", b1.startedOn)
        val n2 = BookLibrary.with(n1, b1, ReadStatus.READ, 2, "2026-12-20")
        val b2 = build(s.copy(notes = mapOf(b0.id to n2))).books.single()
        assertEquals(listOf(Reading("2026-12-01", "2026-12-20")), b2.reads)
        assertEquals(1, b2.timesRead)
        // Goodreads says it a few days later: that's the same reading. A year later it's another.
        val g = build(s.copy(notes = mapOf(b0.id to n2), goodreads = listOf(read("Home", "Ann Lee", date = "2026/12/23")))).books.single()
        assertEquals(1, g.reads.size)
        val again = build(s.copy(notes = mapOf(b0.id to n2), goodreads = listOf(read("Home", "Ann Lee", date = "2027/12/23")))).books.single()
        assertEquals(2, again.reads.size)
        // A reading again keeps the first one.
        val n3 = BookLibrary.with(n2, b2, ReadStatus.READING, 3, "2027-02-01")
        val b3 = build(s.copy(notes = mapOf(b0.id to n3))).books.single()
        assertEquals(listOf(Reading("2026-12-01", "2026-12-20"), Reading("2027-02-01")), b3.reads)
        assertEquals("2027-02-01", b3.startedOn)
    }

    @Test fun readWithoutBeingStartedHasNoDay() {
        val b = build(LibrarySources(ebooks = listOf(ebook("Home", "Ann Lee")))).books.single()
        val n = BookLibrary.with(BookNotes(), b, ReadStatus.READ, 1, "2026-12-01")
        assertEquals(null, n.reads)
        assertEquals(1, build(LibrarySources(ebooks = listOf(ebook("Home", "Ann Lee")), notes = mapOf(b.id to n))).books.single().timesRead)
    }

    @Test fun theAudiobookCounts() {
        val day = 86_400_000L
        val s = LibrarySources(
            audio = listOf(Book("a1", "Home", author = "Ann Lee")),
            states = mapOf("a1" to BookState("a1", status = BookStatus.FINISHED, finishedAt = 20 * day, updatedAt = 20 * day)), firstHeard = mapOf("a1" to "1970-01-05"),
        )
        val b = build(s).books.single()
        assertEquals(listOf(Reading("1970-01-05", "1970-01-21")), b.reads)
        // Said before the audiobook was finished: the newer word counts.
        assertEquals(ReadStatus.READ, build(s.copy(notes = mapOf(b.id to BookNotes(status = ReadStatus.UNREAD, statusAt = 5)))).books.single().status)
        assertEquals(ReadStatus.UNREAD, build(s.copy(notes = mapOf(b.id to BookNotes(status = ReadStatus.UNREAD, statusAt = 21 * day)))).books.single().status)
    }

    @Test fun copiesTickedByHand() {
        val s = LibrarySources(goodreads = listOf(read("Clockwise", "Aidan Roy")))
        val id = build(s).books.single().id
        assertEquals(setOf(BookForm.PAPER), build(s.copy(notes = mapOf(id to BookNotes(mapOf(BookForm.PAPER to true))))).books.single().forms)
        // A file can't be said away.
        val f = LibrarySources(ebooks = listOf(ebook("Clockwise", "Aidan Roy")), notes = mapOf(id to BookNotes(mapOf(BookForm.EPUB to false))))
        assertTrue(build(f).books.single().have)
    }

    @Test fun boughtBooksStayOnTheListUntilTheyAreRead() {
        val n = NextBook(5, "Cold Station", "Hana Whitlock", addedOn = "2026-12-01")
        val wanted = build(LibrarySources(next = listOf(n)))
        assertTrue(wanted.books.isEmpty())
        assertFalse(wanted.next.getValue(5).have)
        val bought = build(LibrarySources(next = listOf(n), ebooks = listOf(ebook("Cold Station", "Hana Whitlock"))))
        assertTrue(bought.next.getValue(5).have)
        assertFalse(BookLibrary.finished(n, bought.next[5]))
        val done = build(LibrarySources(next = listOf(n), goodreads = listOf(read("Cold Station", "Hana Whitlock", date = "2026/12/20"))))
        assertTrue(BookLibrary.finished(n, done.next[5]))
        assertFalse(BookLibrary.finished(n.copy(again = true, addedOn = "2026-12-24"), done.next[5]))
    }

    @Test fun filtersCountWhatTheyWouldShow() {
        val books = build(LibrarySources(
            ebooks = listOf(ebook("One", "Ann Lee", series = "Saga", part = "1"), ebook("Two", "Ann Lee", series = "Saga", part = "2"), ebook("Three", "Ann Lee", series = "Saga", part = "3"), ebook("Rain", "Bo Ray", BookForm.PDF)),
            goodreads = listOf(read("One", "Ann Lee")),
        )).books
        val all = LibraryShelf.page(books, LibraryView())
        assertEquals(4, all.shown)
        assertEquals(listOf(3, 1), all.facets.getValue(Facet.STATUS).map { it.count })
        val pdf = LibraryShelf.page(books, LibraryView().toggle(Facet.FORM, "PDF"))
        assertEquals(1, pdf.shown)
        // Ticking EPUB as well would show 3 more.
        assertEquals(listOf(3, 1), pdf.facets.getValue(Facet.FORM).map { it.count })
        assertEquals(listOf(1), pdf.facets.getValue(Facet.STATUS).map { it.count })
        assertEquals("Two", LibraryShelf.page(books, LibraryView().toggle(Facet.SERIES, LibraryShelf.NEXT)).sections.single().books.single().title)
        val phone = LibraryShelf.page(books, LibraryView().toggle(Facet.PHONE, LibraryShelf.THERE), phone = { if (it.title == "Two") LibraryShelf.THERE else LibraryShelf.READY })
        assertEquals("Two", phone.sections.single().books.single().title); assertEquals("On the phone", phone.facets.getValue(Facet.PHONE).first().label)
        val series = LibraryShelf.page(books, LibraryView(group = LibraryGroup.SERIES)).sections
        assertEquals(listOf("Saga", "Not in a series"), series.map { it.title })
        assertEquals(listOf("One", "Two", "Three"), series[0].books.map { it.title })
    }

    @Test fun unknownComesLastBothWays() {
        val books = build(LibrarySources(ebooks = listOf(ebook("A", "Ann Lee").copy(pages = 100), ebook("B", "Ann Lee"), ebook("C", "Ann Lee").copy(pages = 300)))).books
        fun titles(v: LibraryView) = LibraryShelf.page(books, v).sections.single().books.map { it.title }
        assertEquals(listOf("A", "C", "B"), titles(LibraryView(sort = LibrarySort.PAGES)))
        assertEquals(listOf("C", "A", "B"), titles(LibraryView(sort = LibrarySort.PAGES, down = true)))
    }

    @Test fun everythingInTheExportIsRead() {
        val csv = "Book Id,Title,Author,Author l-f,Additional Authors,ISBN,ISBN13,My Rating,Average Rating,Publisher,Binding,Number of Pages,Year Published,Original Publication Year,Date Read,Date Added,Bookshelves,Bookshelves with positions,Exclusive Shelf,My Review,Spoiler,Private Notes,Read Count,Owned Copies\n" +
            "7,\"The Salt Road (Salt Coast, #1)\",Mara Ellison,\"Ellison, Mara\",,\"=\"\"0441172717\"\"\",\"=\"\"\"\"\",5,4.21,Made Up Press,Paperback,412,2011,2010,2025/08/14,2025/01/02,\"favourites, sea\",\"favourites (#1)\",read,\"Good.<br/>Very.\",,Lent to Bo,2,1\n"
        val g = Goodreads.parse(csv)!!.single()
        assertEquals("9780441172719", g.isbn)
        assertEquals(listOf(5, 412, 2, 1), listOf(g.stars, g.pages, g.timesRead, g.owned))
        assertEquals(4.21, g.average)
        assertEquals(5, Goodreads.parse(csv.replace(",5,4.21,", ",5.0,4.21,"))!!.single().stars)
        assertEquals(listOf("favourites", "sea"), g.shelves)
        assertEquals("Good.\nVery.", g.review)
        assertEquals("Lent to Bo", g.privateNotes)
        assertEquals("The Salt Road", g.bareTitle)
        assertEquals("Salt Coast" to "1", g.inSeries)
        val b = build(LibrarySources(goodreads = listOf(g))).books.single()
        assertEquals(setOf(BookForm.PAPER), b.forms)
        assertEquals(2, b.timesRead)
        assertEquals("2025-01-02", b.addedOn)
        assertEquals("2010", b.year)
    }

    @Test fun listsOfBooks() {
        val l = LibraryFiles.list("Title,Author,Format,Bought\nHome,Ann Lee,Kindle Edition,4 May 2025\nRain,Bo Ray,Paperback,2025-02-30\nMist,,,\n", BookForm.KINDLE)!!
        assertEquals(listOf(BookForm.KINDLE, BookForm.PAPER, BookForm.KINDLE), l.map { it.form })
        assertEquals(listOf("2025-05-04", null, null), l.map { it.gotOn })
        assertEquals(null, LibraryFiles.list("a,b\n1,2", BookForm.PAPER))
        assertEquals(3, LibraryFiles.add(l, l).size)
    }

    @Test fun spreadsheetCells() {
        val out = LibraryFiles.export(build(LibrarySources(ebooks = listOf(ebook("=Sum \"x\"", "Ann Lee")))).books)
        assertTrue("\"'=Sum \"\"x\"\"\"" in out)
    }

    @Test fun links() {
        assertEquals("the way of kings", BookLink.parse("https://www.goodreads.com/book/show/7235533-the-way-of-kings?from=x").title)
        assertEquals("The Way of Kings", BookLink.parse("https://www.goodreads.com/book/show/7235533.The_Way_of_Kings").title)
        val a = BookLink.parse("https://www.amazon.com/Cold-Station-Hana-Whitlock-ebook/dp/B0ABCDEFGH/ref=sr_1_1?q=1")
        assertEquals("Cold Station Hana Whitlock", a.title)
        assertEquals("B0ABCDEFGH", a.asin)
        assertEquals("9780441172719", BookLink.parse("https://www.amazon.com/dp/0441172717").isbn)
        assertEquals("9780441172719", BookLink.parse("https://shop.example/books/9780441172719/home").isbn)
        assertFalse(BookLink.isLink("cold station"))
    }
}
