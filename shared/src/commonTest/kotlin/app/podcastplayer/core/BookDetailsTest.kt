package app.podcastplayer.core

import app.podcastplayer.core.books.*
import kotlin.test.*

class BookDetailsTest {
    private fun doc(title: String, author: String, pages: Int? = 300, editions: Int = 5, more: String = "") =
        """{"title":"$title","author_name":["$author"],"edition_count":$editions${pages?.let { ",\"number_of_pages_median\":$it" }.orEmpty()}$more}"""
    private fun answer(vararg docs: String) = """{"docs":[${docs.joinToString(",")}]}"""
    private fun look(w: LookFor, vararg docs: String, known: Set<String> = emptySet()) = Catalogue.look(w, known, 5) { answer(*docs) }

    @Test fun shopTitles() {
        assertEquals(ShopTitle("Golden Son", "Red Rising", "2"), ShopTitle.of("Golden Son (Red Rising Series Book 2)"))
        assertEquals(ShopTitle("Iron Gold", "Red Rising", "4"), ShopTitle.of("Iron Gold (Red Rising Series 4)"))
        assertEquals(ShopTitle("Infinity", "First Colony", "13"), ShopTitle.of("Infinity (First Colony Book 13)"))
        assertEquals(ShopTitle("The Occupation", "Occupy Earth", "2"), ShopTitle.of("The Occupation (Occupy Earth Trilogy Book 2)"))
        assertEquals(ShopTitle("Renegade", "Spiral Wars", "1"), ShopTitle.of("Renegade: (The Spiral Wars Book 1)"))
        for (t in listOf("Saturn's Legacy (Books 1-4)", "Emma (Penguin Classics)", "Clean Code (2nd Edition)", "Plain")) assertEquals(ShopTitle(t), ShopTitle.of(t))
    }

    @Test fun fillsInWhenTitleAndAuthorFit() {
        val r = look(LookFor("The Salt Road (Harbour Tales Book 1)", "Ann Lee"), doc("Salt Road", "Bo Ray"), doc("The Salt Road", "Ann Lee", 412, more = ""","cover_i":77,"first_publish_year":1999,"subject":["Fiction, fantasy, epic","award:x"],"series_name":["Harbour Tales"],"series_position":["1"]"""))
        val f = assertNotNull(r.found)
        assertEquals(listOf<Any?>(412, "1999", 77L, listOf("Fantasy"), "Harbour Tales", "1"), listOf(f.pages, f.year, f.cover, f.genres, f.series, f.part))
        // Another book of the same author, a set with it in, and one that only starts the same are not it.
        for (t in listOf("The Salt Mill", "The Salt Road box set", "The Salt Road: The Second Tale")) assertNull(look(LookFor("The Salt Road", "Ann Lee"), doc(t, "Ann Lee")).found, t)
        // A name in other letters is known by its other spellings.
        assertNotNull(look(LookFor("Three Suns", "Ann Lee"), doc("Three Suns", "李安", more = ""","author_alternative_name":["Ann Lee"]""")).found)
    }

    @Test fun anAuthorIsOnlyTakenWhenSomethingBearsItOut() {
        val two = arrayOf(doc("Home", "Ann Lee", editions = 3), doc("Home", "Bo Ray", editions = 15))
        val open = look(LookFor("Home"), *two)
        assertNull(open.found)
        assertEquals(listOf("Bo Ray", "Ann Lee"), open.maybe.map { it.author })
        assertEquals("Ann Lee", look(LookFor("Home", hints = "D:/Books/Ann Lee/home.pdf"), *two).found?.author)
        assertEquals("Bo Ray", look(LookFor("Home"), *two, known = setOf("bo ray")).found?.author)
        // One book with a long title is it; one with a short title might not be.
        assertEquals("Ann Lee", look(LookFor("The Last Lamp of Summer"), doc("The Last Lamp of Summer", "Ann Lee")).found?.author)
        assertEquals(1, look(LookFor("Lamps"), doc("Lamps", "Ann Lee")).maybe.size)
        // A classic, and something small of the same name.
        assertEquals("Bo Ray", look(LookFor("Home"), two[0], doc("Home", "Bo Ray", editions = 60)).found?.author)
        // The number printed in the file.
        val r = Catalogue.look(LookFor("Home", isbns = listOf("9780000000002")), emptySet(), 5) { q -> assertEquals(mapOf("isbn" to "9780000000002"), q); answer(two[0]) }
        assertEquals("Ann Lee", r.found?.author)
    }

    @Test fun genresAreGenres() {
        assertEquals(listOf("Science fiction", "Space opera"), Catalogue.genres(listOf("Fiction, science fiction, space opera", "Science Fiction", "New York Times bestseller", "Politics and government", "Large type books")))
        assertEquals(listOf("Psychology", "Business"), Catalogue.genres(listOf("Psychology", "Management", "Cognitive psychology", "nyt:advice")))
        assertEquals(emptyList(), Catalogue.genres(listOf("Fiction", "History", "Accessible book")))
    }

    @Test fun detailsOnlyFillHoles() {
        val file = Ebook("e1", BookForm.PDF, "home", year = "2001")
        val key = BookLibrary.key("home", "")
        val found = FoundBookDetails("Home", "Ann Lee", "1990", 250, listOf("Fantasy"), "Houses", "2", "About it", 9)
        val b = BookLibrary.build(LibrarySources(ebooks = listOf(file), details = mapOf(key to found), notes = mapOf(key to BookNotes(stars = 4)))).books.single()
        assertEquals(listOf<Any?>("home", "Ann Lee", "2001", 250, "Houses, book 2", listOf("Fantasy"), 4, 9L), listOf(b.title, b.author, b.year, b.pages, b.seriesLabel, b.genres, b.stars, b.cover))
        assertTrue(b.filledIn)
        // Now that it has an author, it's the one on Goodreads.
        val g = GoodreadsBook("Home (Houses, #2)", listOf("Ann Lee"), "read", pages = 260)
        val joined = BookLibrary.build(LibrarySources(ebooks = listOf(file), goodreads = listOf(g), details = mapOf(key to found))).books.single()
        assertEquals(260, joined.pages)
        assertEquals(ReadStatus.READ, joined.status)
    }

    @Test fun yourOwnWordGoesFirst() {
        val file = Ebook("e1", BookForm.PDF, "scan_004", "Scanner")
        val key = BookLibrary.key("scan_004", "Scanner")
        val named = mapOf(key to BookName("The Salt Road (Notes)", "Ann Lee"))
        val new = BookLibrary.key("The Salt Road (Notes)", "Ann Lee")
        val b = BookLibrary.build(LibrarySources(ebooks = listOf(file), named = named, notes = mapOf(new to BookNotes(series = "Harbour", part = "3", year = "1980", pages = 99)))).books.single()
        assertEquals(listOf<Any?>("The Salt Road (Notes)", "Ann Lee", "Harbour, book 3", "1980", 99), listOf(b.title, b.author, b.seriesLabel, b.year, b.pages))
        assertEquals(setOf(key, new), b.keys)
        // What was said under the old name still holds.
        val other = ListedBook("Something else", "Ann Lee", BookForm.PAPER)
        val q = BookLibrary.question(key, BookLibrary.key(other.title, other.author))
        assertEquals(1, BookLibrary.build(LibrarySources(ebooks = listOf(file), listed = listOf(other), named = named, same = mapOf(q to true))).books.size)
        val none = BookLibrary.build(LibrarySources(goodreads = listOf(GoodreadsBook("Home (Houses, #2)", listOf("Ann Lee"), "read", pages = 7)), notes = mapOf(BookLibrary.key("Home", "Ann Lee") to BookNotes(series = "", pages = 0)))).books.single()
        assertNull(none.series)
        assertNull(none.pages)
    }

    @Test fun missingDetailsCanBeListed() {
        val books = BookLibrary.build(LibrarySources(ebooks = listOf(Ebook("a", BookForm.PDF, "One"), Ebook("b", BookForm.EPUB, "Two", "Ann Lee", year = "1990", genres = listOf("Fantasy"), pages = 200)))).books
        val page = LibraryShelf.page(books, LibraryView(picked = mapOf(Facet.MISSING to setOf("author"))))
        assertEquals("One", page.sections.single().books.single().title)
        assertEquals(listOf("No author" to 1, "No page count" to 1, "No year" to 1, "No genre" to 1), page.facets.getValue(Facet.MISSING).map { it.label to it.count })
    }

    @Test fun savedAmazonPages() {
        val kindle = """<html><body><ul><li><div id="library-item-B000000001"><div id="title-B000000001" class="x"><p>
            Tom &amp; Ann (Sea Book 2)</p></div><div id="author-B000000001"><p>Lee, Ann:Ray, Bo:</p></div></div></li>
            <li><div id="title-B000000002"><p>Home</p></div><div id="author-B000000002"><p></p></div></li></ul><script>var a='<div id="title-B000000009"><p>No</p>'</script></body></html>"""
        val k = assertNotNull(AmazonPage.parse(kindle))
        assertTrue(k.kindle)
        assertEquals(listOf(AmazonBook("Tom & Ann (Sea Book 2)", "Ann Lee, Bo Ray", "B000000001", null), AmazonBook("Home", "", "B000000002", null)), k.books)
        val wish = """<h2><a class="a-link-normal" id="itemName_I1" title="The Salt Road" href="/dp/B000000003/?coliid=I1">The Salt R…</a></h2><span id="item-byline-I1" class="a-size-base"> by Ann Lee (Kindle Edition) </span>
            <h2><span id="itemName_I2">Garden Hose</span></h2><span id="item-byline-I2"> by Hoses Ltd </span>
            <h2><a id="itemName_I3" title="Home" href="https://www.amazon.com/dp/0000000019?x=1">Home</a></h2><span id="item-byline-I3">by Bo Ray (Paperback)</span>"""
        val w = assertNotNull(AmazonPage.parse(wish))
        assertEquals(false to 1, w.kindle to w.others)
        assertEquals(listOf("The Salt Road|Ann Lee|https://www.amazon.com/dp/B000000003", "Home|Bo Ray|https://www.amazon.com/dp/0000000019"), w.books.map { "${it.title}|${it.author}|${it.link}" })
        assertNull(AmazonPage.parse("<html><p id=\"nav\">Sign in</p></html>"))
    }

    @Test fun listsForReadNext() {
        val l = assertNotNull(LibraryFiles.wanted("Title,Author,When,Note,Link\nHome,Ann Lee,Later,From Bo,\n,,Next,,https://www.amazon.com/dp/B000000001\n,,,,https://www.amazon.com/Salt-Road-ebook/dp/B000000002\n,,,,\n"))
        assertEquals(listOf("Home|true|From Bo", "|false|", "Salt Road|false|"), l.map { "${it.title}|${it.later}|${it.note}" })
        assertEquals("2024-01-02", LibraryFiles.list("ASIN,Product Name,OrderDate\nB000000001,Home,2024-01-02T10:00:00Z", BookForm.KINDLE)?.single()?.gotOn)
    }
}
