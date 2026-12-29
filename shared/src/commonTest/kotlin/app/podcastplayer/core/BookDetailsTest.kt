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

    @Test fun titlesOnAKindle() {
        fun t(s: String) = ShopTitle.of(s).let { "${it.title}|${it.series}|${it.part}" }
        assertEquals("Salt|Sea|7", t("Salt: Sea Book 7"))
        assertEquals("Salt|Sea|3", t("Salt: Sea Book 3 (Sea Series)"))
        assertEquals("Salt|Sea|2", t("Salt: Book Two of the Sea Trilogy"))
        assertEquals("Salt|Sea Files|1", t("Salt: Book 1 in The Sea Files"))
        assertEquals("Salt|Sea|1", t("Salt: Book One: Sea Series"))
        assertEquals("Salt|Fleet Command|1", t("Salt: The Fleet Command Saga – Book 1"))
        assertEquals("Salt|Salt|1", t("Salt: Book 1"))
        assertEquals("Salt|Red Sea|1", t("Salt: Book 1 (Red Sea)"))
        assertEquals("Salt: A Story|Sea|2", t("Salt (Sea, Book 2): A Story"))
        assertEquals("Salt|null|null", t("Salt (Gateway Essentials Book 217)"))
        assertEquals("Salt: Book 2|null|null", t("Salt: Book 2"))
        assertEquals("Salt|null|null", t("Salt: 10th Anniversary Edition"))
        assertEquals("Salt|Sea|2", t("Salt: the unputdownable second book in the bestselling series SEA (Sea Series 2)"))
        assertEquals("Salt: A History of the World|null|null", t("Salt: A History of the World"))
        // A series is named after its first book: the others aren't that book.
        val list = listOf("Salt: Book 1", "Reef: Salt Book 2", "Tide: Salt Book 3 (Salt Series)").map { ListedBook(it, "Ann Lee", BookForm.KINDLE) }
        assertEquals(listOf("Salt 1", "Reef 2", "Tide 3"), BookLibrary.build(LibrarySources(listed = list)).books.map { "${it.title} ${it.seriesPart}" })
        // A receipt without an author tells when the book on the page was bought.
        val one = LibraryFiles.add(listOf(ListedBook("Salt", form = BookForm.KINDLE, gotOn = "2025-01-02"), ListedBook("Dune", form = BookForm.KINDLE)), listOf(ListedBook("Salt: Sea Book 1", "Ann Lee", BookForm.KINDLE)))
        assertEquals(listOf("Dune||null", "Salt: Sea Book 1|Ann Lee|2025-01-02"), one.map { "${it.title}|${it.author}|${it.gotOn}" })
    }

    @Test fun savedAmazonPages() {
        val kindle = """<html><body><ul><li><div id="library-item-B000000001"><div id="title-B000000001" class="x"><p>
            Tom &amp; Ann (Sea Book 2)</p></div><div id="author-B000000001"><p>Lee, Ann:Ray, Bo:</p></div></div></li>
            <li><div id="title-B000000002"><p>Home</p></div><div id="author-B000000002"><p></p></div></li></ul><script>var a='<div id="title-B000000009"><p>No</p>'</script></body></html>"""
        val k = assertNotNull(AmazonPage.parse(kindle))
        assertTrue(k.kindle)
        assertEquals(listOf(AmazonBook("Tom & Ann (Sea Book 2)", "Ann Lee, Bo Ray", "B000000001", null), AmazonBook("Home", "", "B000000002", null)), k.books)
        // The page as it is in December 2026: one name is back to front too, and samples stand among the books.
        fun item(asin: String, title: String, by: String, sample: Boolean = false) = """<li id="library-item-option-${if (sample) "sample-main-" else ""}$asin"><div id="${if (sample) "sample-cover" else "coverContainer"}-$asin"><div aria-hidden="true">$title</div></div><div id="title-$asin"><p>$title</p></div><div id="author-$asin"><p>$by</p></div></li>"""
        val now = assertNotNull(AmazonPage.parse(item("B000000001", "Tom", "Lee, Ann") + item("B000000004", "Reef", "Ray, Bo; Ray, Bo") + item("B000000005", "Two", "Ray, Bo; Lee, Ann; Ray, Bo; Lee, Ann") + item("B000000006", "Taste", "Oh, Cy", true) + item("B000000007", "Old", "C. S. Oak")))
        assertEquals(listOf("Tom|Ann Lee", "Reef|Bo Ray", "Two|Bo Ray, Ann Lee", "Old|C. S. Oak"), now.books.map { "${it.title}|${it.author}" })
        assertEquals(setOf("B000000006"), now.samples)
        val had = listOf(ListedBook("Tom", "Lee, Ann", BookForm.KINDLE, asin = "B000000001"), ListedBook("Taste", "Oh, Cy", BookForm.KINDLE, asin = "B000000006"), ListedBook("Reef", "Bo Ray", BookForm.KINDLE, gotOn = "2025-01-02"), ListedBook("Tom", "Ann Lee", BookForm.PAPER))
        assertEquals(listOf("Tom|PAPER|null", "Tom|KINDLE|null", "Reef|KINDLE|2025-01-02", "Two|KINDLE|null", "Old|KINDLE|null"), LibraryFiles.addKindle(had, now).map { "${it.title}|${it.form}|${it.gotOn}" })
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

    @Test fun coversFromYourKindlePage() {
        val page = """<div><img id="cover-B000000001" draggable="false" class="x" src="Kindle_files/41ncU83DmmL._SY400__lxk1.avif" alt="Tom"><div id="title-B000000001"><p>Tom</p></div></div>
            <div><img id="cover-B000000002" src="https://m.media-amazon.com/images/I/81a+b%2Bc.jpg"><div id="title-B000000002"><p>Reef</p></div></div>"""
        val list = LibraryFiles.addKindle(listOf(ListedBook("Tom", "", BookForm.KINDLE, asin = "B000000001", gotOn = "2020-01-01")), AmazonPage.parse(page)!!)
        assertEquals(listOf("41ncU83DmmL" to "2020-01-01", "81a+b%2Bc" to null), list.map { it.picture to it.gotOn })
        val b = BookLibrary.build(LibrarySources(listed = list)).books.single { it.title == "Tom" }
        assertEquals(listOf("https://m.media-amazon.com/images/I/41ncU83DmmL._SY600_.jpg", "https://m.media-amazon.com/images/P/B000000001.01._SCLZZZZZZZ_.jpg"), Covers.places(b).map { it.url })
        assertEquals(listOf("0141439513", "043942089X", null, "0141439513"), listOf("9780141439518", "9780439420891", "9791034567890", "0141439513").map(Covers::isbn10))
    }

    @Test fun audiblesCatalogue() {
        fun item(t: String, a: String, n: String) = """{"title":"$t","subtitle":"x","authors":[{"name":"$a"},{"name":"Cy Orr"}],"series":[{"title":"The World of It"},{"title":"Sea","sequence":"$n"}],"release_date":"2015-01-06","language":"${if (n == "7") "german" else "english"}","publisher_summary":"<p><b>One</b>, <i>two</i>.</p><p>Three.</p>",
            "category_ladders":[{"ladder":[{"name":"Science Fiction & Fantasy"},{"name":"Fantasy"}]}],"product_images":{"500":"https://p.example/a.jpg"}}"""
        val answer = """{"products":[${item("Red Sea Rising", "Ann Lee", "3")},${item("Red Sea", "Bo Ray", "9")},${item("Red Sea (Part 1 of 2) (Dramatized Adaptation)", "Ann Lee", "5")},${item("Red Sea", "Ann Lee", "7")},${item("Red Sea", "Ann Lee", "1")}]}"""
        val b = assertNotNull(Catalogue.heard(LookFor("Red Sea", "Lee, Ann"), answer) ?: Catalogue.heard(LookFor("Red Sea", "Ann Lee"), answer))
        assertEquals(listOf<Any?>("Ann Lee, Cy Orr", "Sea", "1", null, "https://p.example/a.jpg"), listOf(b.author, b.series, b.part, b.year, b.picture))
        assertTrue("Fantasy" in b.genres, "${b.genres}")
        assertNull(Catalogue.heard(LookFor("Red Sea", ""), answer)); assertNull(Catalogue.heard(LookFor("Blue Sea", "Ann Lee"), answer))
        assertEquals("One, two.\n\nThree.", b.about)
        assertEquals(listOf("Red Sea: A Tale", "Red Sea"), Catalogue.audible(LookFor("Red Sea: A Tale", "Ann Lee")).map { it["title"] })
        // The first catalogue's own word goes first.
        val both = FoundBookDetails("Red Sea", series = "Tides", part = null).plus(b)
        assertEquals(listOf<Any?>("Tides", null, b.about), listOf(both.series, both.part, both.about))
    }

    @Test fun seriesWithoutANumber() {
        assertEquals(ShopTitle("Tales", "Harbour Chronicles"), ShopTitle.of("Tales (The Harbour Chronicles)"))
        assertEquals(ShopTitle("Tales", "Harbour"), ShopTitle.of("Tales (Harbour Series)"))
        assertEquals(ShopTitle("Tales (Illustrated)"), ShopTitle.of("Tales (Illustrated)"))
    }
}
