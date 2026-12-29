package app.podcastplayer.core

import app.podcastplayer.core.books.*
import app.podcastplayer.core.books.PhoneChange.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibrarySyncTest {
    private fun book(title: String, author: String = "Mara Ellison", series: String? = null, part: String? = null, forms: Set<BookForm> = setOf(BookForm.KINDLE), status: ReadStatus = ReadStatus.UNREAD, isbn: String? = null) =
        BookLibrary.key(title, author).let { LibraryBook(it, setOf(it), title, author, series, part, forms = forms, status = status, isbn = isbn) }

    private val salt = book("The Salt Road", series = "Salt Coast", part = "1", isbn = "9780441172719")
    private val tide = book("The Low Tide: A Novel", series = "Salt Coast", part = "2")
    private val wish = book("Glass Harbour", "Tom Harrow", forms = emptySet())
    private fun line(b: LibraryBook, at: Long, later: Boolean = false) = PhoneNext(NextBook(at, b.title, b.author, later, addedOn = "2026-12-01"), b.id)
    private val pc = LibraryPc(listOf(salt, tide).map { PhoneBook.of(it, null) }, listOf(PhoneBook.of(wish, "found-35")), listOf(line(wish, 1), line(tide, 2), line(salt, 3, later = true)))
    private var n = 0L
    private fun change(kind: Kind, b: LibraryBook? = null, at: Long = ++n) = PhoneChange("c$at", at, "2026-12-29", kind, b?.id, b?.title.orEmpty(), b?.author.orEmpty())
    private fun titles(s: PhoneShelf) = s.next.map { it.first.title }

    @Test fun theLibraryTravels() {
        val b = salt.copy(about = "word ".repeat(600), reads = listOf(Reading("2026-01-01", null)), ebooks = listOf(Ebook("00ff00ff00ff00ff", BookForm.EPUB, "x", bytes = 9)))
        val back = LibraryPc.parse(LibraryPc(listOf(PhoneBook.of(b, "00ff00ff00ff00ff")), next = listOf(line(salt, 3))).toJson())!!
        assertTrue(back.books[0].about!!.length < 1300 && back.books[0].about!!.endsWith("word…"))
        assertEquals(b.copy(about = null, ebooks = emptyList()), back.books[0].book().copy(about = null, ebooks = emptyList()))
        assertEquals("00ff00ff00ff00ff", back.books[0].book().opens?.id)
        // What a newer phone says and this PC doesn't know isn't lost: it's left alone.
        assertEquals(Kind.UNKNOWN, LibraryPhone.parse("""{"changes":[{"id":"a","at":1,"day":"2026-12-29","kind":"PAINT","colour":"red"}]}""")!!.changes[0].kind)
        assertEquals(listOf(3, 0, 15), listOf("found-35", "00ff", "ff00").map(LibrarySyncFiles::bundle))
    }

    @Test fun changesShowAtOnce() {
        assertEquals(listOf("Glass Harbour", "The Low Tide: A Novel", "The Salt Road"), titles(LibrarySync.shelf(pc, emptyList())))
        val read = LibrarySync.shelf(pc, listOf(change(Kind.STATUS, salt).copy(status = ReadStatus.READING), change(Kind.STATUS, salt).copy(status = ReadStatus.READ, day = "2027-01-04"), change(Kind.STARS, salt).copy(stars = 4)))
        val b = read.books.first { it.id == salt.id }
        assertEquals(listOf(Reading("2026-12-29", "2027-01-04")), b.reads)
        assertEquals(listOf(4, 1), listOf(b.stars, b.timesRead))
        // Read: off the list, and the series goes on with the next one.
        assertEquals(listOf("Glass Harbour", "The Low Tide: A Novel"), titles(read))
        assertEquals(setOf(LibraryShelf.STARTED, LibraryShelf.NEXT), read.books.first { it.id == tide.id }.place)
    }

    @Test fun aBoughtBookStaysOnTheListAndComesIntoTheLibrary() {
        val s = LibrarySync.shelf(pc, listOf(change(Kind.FORM, wish).copy(form = BookForm.PAPER)))
        assertEquals(setOf(BookForm.PAPER), s.books.first { it.id == wish.id }.forms)
        assertTrue(s.next[0].second!!.have)
        val new = LibrarySync.shelf(pc, listOf(PhoneChange("x", 9, "2026-12-29", Kind.FORM, title = "Nine Bells", author = "Ann Lee", form = BookForm.PAPER)))
        assertEquals("2026-12-29", new.books.last().addedOn)
        assertEquals("Nine Bells", new.books.last().title)
    }

    @Test fun readNextFromThePhone() {
        val new = NextBook(50, "Nine Bells", "Ann Lee")
        val add = change(Kind.ADD).copy(next = new)
        assertEquals("Nine Bells", titles(LibrarySync.shelf(pc, listOf(add))).last())
        // Twice, or one that's there already: once.
        assertEquals(4, LibrarySync.shelf(pc, listOf(add, add.copy(id = "again", next = new.copy(at = 51)), change(Kind.ADD, tide).copy(next = NextBook(52, tide.title, tide.author)))).next.size)
        fun after(c: PhoneChange) = titles(LibrarySync.shelf(pc, listOf(c)))
        assertEquals(listOf("The Low Tide: A Novel", "Glass Harbour", "The Salt Road"), after(change(Kind.MOVE).copy(next = NextBook(2, ""), before = 1)))
        assertEquals(listOf("The Low Tide: A Novel", "Glass Harbour", "The Salt Road"), after(change(Kind.MOVE).copy(next = NextBook(1, ""))))
        assertEquals(listOf("The Low Tide: A Novel", "The Salt Road"), after(change(Kind.OFF).copy(next = NextBook(1, ""))))
        val later = LibrarySync.shelf(pc, listOf(change(Kind.CHANGE).copy(next = NextBook(1, "", later = true, note = "from Sam"))))
        assertEquals(NextBook(1, "Glass Harbour", "Tom Harrow", true, note = "from Sam", addedOn = "2026-12-01"), later.next[0].first)
    }

    @Test fun doIHaveIt() {
        val books = listOf(salt, tide, wish, book("Saltwater", "Ann Lee"))
        fun found(q: String, author: String = "") = LibraryCheck.find(q, books, author).found.map { it.title }
        assertEquals(listOf("The Salt Road"), found("salt road"))
        assertEquals(listOf("The Salt Road"), found("The Salt Road by Mara Ellison"))
        assertEquals(listOf("The Salt Road"), found("978-0-441-17271-9"))
        assertEquals(listOf("The Salt Road"), found("The Salt Road (Salt Coast Book 1)", "Ellison, Mara"))
        assertEquals(emptyList(), found("The Salt Road", "Somebody Else"))
        assertEquals(emptyList(), found("9780000000002"))
        val maybe = LibraryCheck.find("salt", books)
        assertEquals(emptyList(), maybe.found)
        // The series counts too: that's how you may remember it.
        assertEquals(listOf("The Low Tide: A Novel", "The Salt Road", "Saltwater"), maybe.maybe.map { it.title })
        assertEquals(listOf("The Low Tide: A Novel"), LibraryCheck.alsoBy("Mara Ellison", salt.id, books).map { it.title })
    }

    @Test fun whatOtherAppsShare() {
        fun p(text: String, subject: String? = null) = SharedBook.parse(text, subject)
        assertEquals("Project Hail Mary", p("Check out this book on Goodreads: Project Hail Mary https://www.goodreads.com/book/show/54493401-project-hail-mary").title?.replaceFirstChar { it.uppercase() }?.let { t -> t.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } })
        assertEquals(SharedBook("The Way of Kings: Book One", null, "https://a.co/d/abc123"), p("The Way of Kings: Book One https://a.co/d/abc123"))
        assertEquals("9780441172719", p("https://www.amazon.com/Dune-Frank-Herbert/dp/0441172717?ref=x").isbn)
        assertEquals("The Way of Kings", p("“The Way of Kings” by Brandon Sanderson"). title)
        assertEquals("What a book", p("https://www.reddit.com/r/books/comments/1abc/some_words/", "What a book").title)
        assertEquals("Dune", p("I'm reading this: Dune on Kindle https://a.co/x").title)
        assertNull(p("https://a.co/d/abc123").title)
        assertEquals("Reading by Starlight", p("Reading by Starlight").title)
    }
}
