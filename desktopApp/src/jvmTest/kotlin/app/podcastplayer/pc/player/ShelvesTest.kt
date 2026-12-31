package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.LibraryPc
import app.podcastplayer.core.books.LibraryPcHead
import app.podcastplayer.core.books.LibraryPhone
import app.podcastplayer.core.books.LibrarySyncFiles
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.PhoneChange
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShelvesTest {
    private val dir = kotlin.io.path.createTempDirectory("ebooks").toFile().also { it.deleteOnExit() }

    private fun picture() = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(900, 1400, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

    private fun epub(name: String, meta: String, more: Map<String, String> = emptyMap(), cover: Boolean = false): File = File(dir, name).also { f ->
        f.parentFile.mkdirs()
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("META-INF/container.xml", """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""".toByteArray())
            put("OEBPS/book.opf", """<?xml version="1.0" encoding="utf-8"?><!DOCTYPE package PUBLIC "x" "http://nowhere.invalid/x.dtd"><package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf"><metadata>$meta</metadata><manifest><item id="c" href="../img/my%20cover.jpg" media-type="image/jpeg" properties="cover-image"/></manifest></package>""".toByteArray())
            if (cover) put("img/my cover.jpg", picture())
            more.forEach { (n, t) -> put(n, t.toByteArray()) }
        }
    }

    @Test fun anEpubSaysWhatItIs() {
        val f = epub("a.epub", """<dc:title>The Salt Road</dc:title><dc:creator opf:role="aut">Ellison, Mara</dc:creator><dc:creator opf:role="ill">Someone Else</dc:creator><dc:language>en</dc:language>
            <dc:identifier opf:scheme="ISBN">978-0-441-17271-9</dc:identifier><dc:date>2010-05-01</dc:date><dc:subject>FICTION / Science Fiction / General</dc:subject><dc:subject>sea stories</dc:subject>
            <dc:description>&lt;p&gt;A &lt;b&gt;road&lt;/b&gt;.&lt;/p&gt;</dc:description><meta name="calibre:series" content="Salt Coast"/><meta name="calibre:series_index" content="1.0"/>""", cover = true)
        val b = assertNotNull(EbookScan.read(f))
        assertEquals(listOf("The Salt Road", "Mara Ellison", "Salt Coast", "1", "2010", "9780441172719"), listOf(b.title, b.author, b.series, b.seriesPart, b.year, b.isbn))
        assertEquals(listOf("Science Fiction", "Sea stories"), b.genres)
        assertFalse(b.locked)
        val big = File(dir, "big.jpg"); val small = File(dir, "small.jpg")
        assertTrue(EbookScan.cover(f, big, small))
        assertEquals(240, ImageIO.read(small).height)
    }

    @Test fun epubThree() {
        val b = EbookScan.read(epub("b.epub", """<dc:title id="t2">A Subtitle</dc:title><dc:title id="t1">Home</dc:title><meta refines="#t1" property="title-type">main</meta><dc:creator id="a">Ann Lee</dc:creator><dc:creator id="b">Bo Ray</dc:creator>
            <meta property="belongs-to-collection" id="s">Saga</meta><meta refines="#s" property="group-position">2</meta>"""))!!
        assertEquals(listOf("Home", "Ann Lee, Bo Ray", "Saga", "2"), listOf(b.title, b.author, b.series, b.seriesPart))
    }

    @Test fun lockedPagesButNotFonts() {
        fun enc(uri: String) = mapOf("META-INF/encryption.xml" to """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData xmlns="http://www.w3.org/2001/04/xmlenc#"><CipherData><CipherReference URI="$uri"/></CipherData></EncryptedData></encryption>""")
        assertTrue(EbookScan.read(epub("c.epub", "<dc:title>X</dc:title>", enc("OEBPS/one.xhtml")))!!.locked)
        assertFalse(EbookScan.read(epub("d.epub", "<dc:title>X</dc:title>", enc("OEBPS/font.otf")))!!.locked)
    }

    @Test fun oddFilesGoByTheirName() {
        val pdf = File(dir, "Ruth Adair/Quiet Machines - Ruth Adair.pdf").also { it.parentFile.mkdirs(); it.writeText("%PDF") }
        assertEquals("Quiet Machines" to "Ruth Adair", EbookScan.read(pdf)!!.let { it.title to it.author })
        assertEquals("Home" to "Ann Lee", EbookScan.read(File(dir, "Ann Lee - Home (2019).pdf").also { it.writeText("%PDF") })!!.let { it.title to it.author })
        assertEquals("The Last Orchard" to "Clara Dunmore", EbookScan.read(File(dir, "The Last Orchard - Clara Dunmore.pdf").also { it.writeText("%PDF") })!!.let { it.title to it.author })
        assertEquals("broken", EbookScan.read(File(dir, "broken.epub").also { it.writeText("no zip") })!!.title)
        assertNull(EbookScan.read(File(dir, "x.txt").also { it.writeText("x") }))
    }

    @Test fun kindleFiles() {
        fun exth(n: Int, s: String) = s.toByteArray().let { ByteBuffer.allocate(8 + it.size).putInt(n).putInt(8 + it.size).put(it).array() }
        fun file(name: String, locked: Int): File {
            val facts = listOf(exth(503, "Nine Winters"), exth(100, "Arden, J. K."), exth(113, "B0ABCDEFGH"), exth(106, "2018-01-01")).reduce(ByteArray::plus)
            val head = ByteBuffer.allocate(16 + 232)
            head.putShort(12, locked.toShort()); head.position(16); head.put("MOBI".toByteArray()); head.putInt(20, 232); head.putInt(28, 65001); head.putInt(128, 0x40)
            val top = ByteBuffer.allocate(90); top.position(60); top.put("BOOKMOBI".toByteArray()); top.putInt(78, 90)
            return File(dir, name).also { it.writeBytes(top.array() + head.array() + "EXTH".toByteArray() + ByteBuffer.allocate(8).putInt(12 + facts.size).putInt(4).array() + facts) }
        }
        val b = EbookScan.read(file("n.azw3", 0))!!
        assertEquals(listOf("Nine Winters", "J. K. Arden", "B0ABCDEFGH", "2018"), listOf(b.title, b.author, b.asin, b.year))
        assertEquals(BookForm.KINDLE, b.form)
        assertFalse(b.locked)
        assertTrue(EbookScan.read(file("m.azw", 2))!!.locked)
        assertEquals("cut", EbookScan.read(File(dir, "cut.mobi").also { it.writeBytes(ByteArray(120)) })!!.title)
    }

    @Test fun calibresWordGoesFirst() {
        val f = epub("Ann Lee/Home (12)/home.epub", "<dc:title>home_final</dc:title><dc:creator>Unknown</dc:creator>")
        File(f.parentFile, "metadata.opf").writeText("""<package xmlns="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Home</dc:title><dc:creator>Ann Lee</dc:creator><dc:subject>Fantasy</dc:subject><meta name="calibre:series" content="Saga"/><meta name="calibre:series_index" content="2.5"/></metadata></package>""")
        val b = EbookScan.read(f)!!
        assertEquals(listOf("Home", "Ann Lee", "Saga", "2.5"), listOf(b.title, b.author, b.series, b.seriesPart))
        assertEquals(listOf("Fantasy"), b.genres)
        assertEquals(1, EbookScan.files(f.parentFile).size)
    }

    /** An EPUB as many programs make them: everything at the top of the zip. */
    private fun plain(folder: File, title: String, author: String) {
        folder.mkdirs()
        ZipOutputStream(File(folder, "$title.epub").outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("META-INF/container.xml", """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""".toByteArray())
            put("book.opf", """<package xmlns="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>$title</dc:title><dc:creator>$author</dc:creator></metadata><manifest><item id="cover" href="c.jpg" media-type="image/jpeg"/></manifest></package>""".toByteArray())
            put("c.jpg", picture())
        }
    }

    /** The whole way: folders to books, what you say about them, and all of it still there the next time. */
    @Test fun theLibraryKeepsWhatYouSay() {
        // Gradle points the app's folder at a place of its own for tests.
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        AppFiles.dir.deleteRecursively()
        AppFiles.dir.mkdirs()
        val one = File(dir, "one"); val two = File(dir, "one two")
        plain(one, "The Salt Road", "Mara Ellison"); plain(two, "Quiet Machines", "Ruth Adair")
        File(two, "Home - Mara Ellison.pdf").writeText("%PDF")
        Prefs.change { it.copy(bookFolders = listOf(one.path, two.path)) }
        val books = Books()
        books.keepGoodreads(Goodreads.parse("Title,Author,Exclusive Shelf,My Rating,Date Read\nThe Salt Road,Mara Ellison,read,4,2024/05/06\nNine Winters,J. K. Arden,to-read,0,\n")!!)
        val asked = ArrayList<String>()
        val scope = CoroutineScope(Dispatchers.Default)
        fun open() = Shelves(books, { asked += it; """{"docs":[{"title":"Cold Station","author_name":["Leo Strand"],"first_publish_year":2020},{"title":"Nine Winters","author_name":["J. K. Arden"]}]}""" }, today = { LocalDate.of(2026, 12, 29) }).also { it.start(scope) }
        fun Shelves.until(what: String, ok: (ShelvesData) -> Boolean): ShelvesData {
            repeat(200) { if (ok(data.value)) return data.value; Thread.sleep(25) }
            throw AssertionError("$what: ${data.value}")
        }
        try {
            var s = open()
            s.scan()
            var d = s.until("three books and one without a copy") { it.have == 3 && it.books.size == 4 }
            assertEquals(listOf(1, 2), listOf(one, two).map { d.folders.getValue(it.path).ebooks })
            assertEquals(0, d.fresh)
            fun book(t: String) = s.data.value.books.single { it.title == t }
            assertEquals("Mara Ellison", book("Home").author)
            assertEquals(listOf(ReadStatus.READ, 4, "2024-05-06"), book("The Salt Road").let { listOf(it.status, it.stars, it.finishedOn) })
            assertTrue(s.covers(book("The Salt Road"), small = true).single().exists())

            // One more in a folder is marked as new.
            Thread.sleep(5)
            plain(one, "Copper Tide", "Peter Voss")
            s.scan()
            assertEquals(1, s.until("a new one") { it.have == 4 }.folders.getValue(one.path).fresh)
            s.looked()
            s.until("seen") { it.fresh == 0 }

            s.setStatus(listOf(book("Quiet Machines")), ReadStatus.READING)
            s.until("reading") { x -> x.books.any { it.startedOn == "2026-12-29" } }
            s.setStars(book("Quiet Machines"), 5)
            s.setReview(book("Quiet Machines"), "Good")

            // To buy, bought, read.
            assertEquals(listOf("Cold Station" to false, "Nine Winters" to true), s.lookUp("cold st").map { it.title to (it.book != null) })
            assertEquals("https://openlibrary.org/search.json?q=cold+st&limit=8&fields=title,author_name,first_publish_year", asked.single())
            s.addNext(listOf(FoundBook("Cold Station", "Leo Strand"), FoundBook("", "", book = book("Nine Winters"))), later = false)
            d = s.until("two to read") { it.next.size == 2 }
            assertEquals(listOf("Cold Station", "Nine Winters"), d.next.map { it.first.title })
            s.moveNext(d.next[1].first.at, -1)
            s.until("moved") { it.next.first().first.title == "Nine Winters" }
            s.moveNextTo(d.next[1].first.at, top = false)
            s.until("moved to the end") { it.next.last().first.title == "Nine Winters" }
            s.moveNextTo(d.next[1].first.at, top = true)
            s.until("moved to the top") { it.next.first().first.title == "Nine Winters" }
            s.setForm(listOf(book("Nine Winters")), BookForm.KINDLE, true)
            assertEquals(2, s.until("bought, and still there") { it.next.first().second?.have == true }.next.size)

            // A folder that's gone for now keeps its books; the next start has everything.
            assertTrue(two.renameTo(File(dir, "away")))
            s.scan()
            s = open()
            d = s.until("all there again") { it.have == 5 && it.next.size == 2 }
            assertEquals(listOf(5, "Good", ReadStatus.READING), book("Quiet Machines").let { listOf(it.stars, it.review, it.status) })
            s.setStatus(listOf(book("Nine Winters")), ReadStatus.READ)
            assertEquals("Cold Station", s.until("read, so off the list") { it.next.size == 1 }.next.single().first.title)

            // One that no folder or list knows of is in the library once you have it, also when it's off the list.
            val cold = s.data.value.next.single()
            assertTrue(s.data.value.books.none { it.title == "Cold Station" })
            s.setForm(listOf(cold.second!!), BookForm.PAPER, true)
            s.until("in the library") { x -> x.books.any { it.title == "Cold Station" && it.have } }
            s.setStatus(listOf(cold.second!!), ReadStatus.READ)
            s.removeNext(cold.first.at)
            d = s.until("off the list") { it.next.isEmpty() }
            assertEquals(ReadStatus.READ, d.books.single { it.title == "Cold Station" }.status)
        } finally {
            scope.cancel()
        }
    }

    @Test fun aFileTellsMoreThanItsName() {
        val f = epub("Ann Lee/Home/x.epub", "<dc:title>Home</dc:title>", mapOf("OEBPS/a1.xhtml" to "<html><head><title>978-0-00-000000-2</title></head><body><p>By <b>Ann</b> Lee</p><p>ISBN 978-0-441-17271-9, phone 978 123 456 7890</p></body></html>"))
        val h = EbookScan.hints(f)
        assertEquals(listOf("9780441172719"), h.isbns)
        assertTrue("Ann Lee" in h.words)
        // Nor is it one inside a longer number, such as this test's own folder can have.
        assertEquals(emptyList(), EbookScan.hints(epub("ebooks5597804411727193/y.epub", "<dc:title>Y</dc:title>")).isbns.filter { it == "9780441172719" })
        val pdf = File(dir, "final2.pdf").also { it.writeText("%PDF-1.4\n1 0 obj <</Author (Bo \\(B.\\) Ray) /Title (Harbour)>>\n<dc:creator><rdf:Seq><rdf:li>Bo Ray</rdf:li></rdf:Seq></dc:creator>") }
        assertTrue("Bo Ray" in EbookScan.hints(pdf).words && "Harbour" in EbookScan.hints(pdf).words)
    }

    /** What the files don't say is looked up once, asked about when it isn't sure, and yours to change. */
    @Test fun missingDetailsAreFilledIn() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        AppFiles.dir.deleteRecursively()
        AppFiles.dir.mkdirs()
        val folder = File(dir, "loose").also { it.mkdirs() }
        listOf("Ann Lee/Home.pdf", "Lamps.pdf", "Tides.pdf", "The Long Way Over Water.pdf").forEach { n -> File(folder, n).also { it.parentFile.mkdirs(); it.writeText("%PDF $n") } }
        Prefs.change { it.copy(bookFolders = listOf(folder.path)) }
        val books = Books()
        fun doc(t: String, a: String, n: Int, p: Int, cover: Int) = """{"key":"/works/OL${cover}W","title":"$t","author_name":["$a"],"edition_count":$n,"number_of_pages_median":$p,"cover_i":$cover,"first_publish_year":1990,"subject":["Fantasy"]}"""
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        var down = true
        val shelves = Shelves(books, { u ->
            asked += u
            if (down) throw java.io.IOException("HTTP 503")
            when {
                "audible" in u && "Water" in u -> """{"products":[{"title":"The Long Way Over Water","authors":[{"name":"Dee Fox"}],"publisher_summary":"<p>Wet</p>","series":[{"title":"Rivers","sequence":"2"}],"product_images":{"500":"https://pics.example/w.jpg"}}]}"""
                "audible" in u -> """{"products":[]}"""
                "title=Home&" in u -> """{"docs":[${doc("Home", "Ann Lee", 3, 210, 1)},${doc("Home", "Bo Ray", 9, 400, 2)}]}"""
                "title=Lamps&" in u -> """{"docs":[${doc("Lamps", "Ann Lee", 3, 99, 3)},${doc("Lamps", "Cy Orr", 9, 88, 4)}]}"""
                "title=Tides&" in u -> throw java.io.IOException("HTTP 422")
                "Water" in u -> """{"docs":[${doc("The Long Way Over Water", "Dee Fox", 3, 321, 5)}]}"""
                "/works/" in u -> """{"description":{"value":"About it"}}"""
                else -> "{}"
            }
        }, getBytes = { if ("/id/5-" in it) throw java.io.IOException("HTTP 404") else picture() }, pause = 0)
        val scope = CoroutineScope(Dispatchers.Default)
        fun until(what: String, ok: (ShelvesData) -> Boolean): ShelvesData {
            repeat(200) { if (ok(shelves.data.value)) return shelves.data.value; Thread.sleep(25) }
            throw AssertionError("$what: ${shelves.data.value}")
        }
        fun book(t: String) = shelves.data.value.books.single { it.title == t }
        try {
            shelves.start(scope)
            shelves.scan()
            until("four files") { it.have == 4 }
            // The catalogue is away: nothing is taken as an answer.
            assertFalse(shelves.fillIn())
            assertEquals(3, asked.size)
            down = false
            assertTrue(shelves.fillIn())
            until("filled in") { x -> x.books.any { it.author == "Dee Fox" } && x.unsure.size == 1 }
            assertEquals(listOf<Any?>("Ann Lee", 210, "1990", listOf("Fantasy"), "About it"), book("Home").let { listOf(it.author, it.pages, it.year, it.genres, it.about) })
            assertTrue(shelves.covers(book("Home"), small = true).any { it.exists() })
            assertEquals("", book("Tides").author)
            // Its cover and series aren't in the first catalogue, but in the second.
            until("series") { x -> x.books.any { it.seriesLabel == "Rivers, book 2" } }
            assertTrue(shelves.covers(book("The Long Way Over Water"), small = true).any { it.exists() && "found-s" in it.name })
            // Looked up once.
            asked.clear()
            shelves.fillIn()
            assertEquals(emptyList(), asked.toList())

            val (lamps, maybe) = shelves.data.value.unsure.single()
            shelves.setStars(lamps, 4)
            shelves.take(lamps, maybe.first())
            until("the one you said") { it.unsure.isEmpty() && it.books.any { b -> b.author == "Cy Orr" } }
            assertEquals(listOf<Any?>(4, 88), book("Lamps").let { listOf(it.stars, it.pages) })

            shelves.fix(book("Tides"), "Tides of Home", "Eli Moss", "Harbour", "2", "1970", "")
            until("put right") { x -> x.books.any { it.title == "Tides of Home" } }
            assertEquals(listOf<Any?>("Eli Moss", "Harbour, book 2", "1970", null), book("Tides of Home").let { listOf(it.author, it.seriesLabel, it.year, it.pages) })
            // Only its name was kept from Home's pages, not a new page count.
            shelves.fix(book("Home"), "Home", "Ann Lee", "", "", "1990", "215")
            until("pages") { x -> x.books.any { it.pages == 215 } }
            assertEquals("Ann Lee", book("Home").author)

            // A list for Read next: one you've read isn't put on, a link waits for its name.
            shelves.setStatus(listOf(book("Lamps")), ReadStatus.READ)
            until("read") { x -> x.books.any { it.status == ReadStatus.READ } }
            val list = app.podcastplayer.core.books.LibraryFiles.wanted("Title,Author,When,Link\nLamps,Cy Orr,,\nHome,Ann Lee,Later,\n,,,https://www.amazon.com/dp/B000000001\n")!!
            assertEquals(3, shelves.addWanted(list))
            assertEquals(0, shelves.addWanted(list))
            val d = until("two on it") { it.next.size == 2 }
            assertEquals(listOf("Home" to true, "" to false), d.next.map { (n, l) -> n.title to (l?.have == true) })
            shelves.nameNext(d.next.last().first.at, "Lanterns")
            until("named") { it.next.last().second?.title == "Lanterns" }
            assertEquals("1 book on the wish list, 1 new on Read next.", shelves.addAmazon("""<a id="itemName_1" title="Moss" href="/dp/B000000002/">Moss</a><span id="item-byline-1">by Eli Moss (Kindle Edition)</span>"""))
            assertEquals("1 book read from your Kindle library.", shelves.addAmazon("""<div id="title-B000000003"><p>Harbour Lights</p></div><div id="author-B000000003"><p>Eli Moss</p></div>"""))
            until("on the Kindle") { x -> x.books.any { it.title == "Harbour Lights" && BookForm.KINDLE in it.forms } }
            assertNull(shelves.addAmazon("<html></html>"))
        } finally {
            scope.cancel()
        }
    }

    @Test fun thePhoneGetsTheLibraryAndSendsChanges() {
        AppFiles.dir.deleteRecursively()
        AppFiles.dir.mkdirs()
        val one = File(dir, "phone")
        epub("phone/a.epub", "<dc:title>The Salt Road</dc:title><dc:creator>Mara Ellison</dc:creator>", cover = true)
        Prefs.change { it.copy(bookFolders = listOf(one.path)) }
        val books = Books()
        books.keepGoodreads(Goodreads.parse("Title,Author,Exclusive Shelf,My Rating,Date Read\nNine Winters,J. K. Arden,to-read,0,\n")!!)
        val scope = CoroutineScope(Dispatchers.Default)
        val box = HashMap<String, ByteArray>()
        val written = ArrayList<String>()
        fun put(vararg c: PhoneChange) { box[LibrarySyncFiles.PHONE] = LibraryPhone(c.toList()).toJson().toByteArray() }
        fun library() = LibraryPc.parse(box[LibrarySyncFiles.LIBRARY]?.decodeToString())!!
        fun head() = LibraryPcHead.parse(box[LibrarySyncFiles.PC]?.decodeToString())!!
        try {
            var s = Shelves(books, { "{}" }, today = { LocalDate.of(2026, 12, 29) }).also { it.start(scope) }
            fun sync() { written.clear(); s.sync({ box[it]?.decodeToString() }, { p, b -> written += p; box[p] = b }) }
            fun until(ok: () -> Boolean) { repeat(200) { if (ok()) return; Thread.sleep(25) }; throw AssertionError("${s.data.value}") }
            s.scan()
            until { s.data.value.books.size == 2 && s.data.value.scanning != null }
            // Without the books app there's nobody to send to.
            sync()
            assertTrue(box.isEmpty())
            s.rescan()
            until { s.data.value.scanning == null }
            put()
            sync()
            assertEquals(3, written.size)
            val salt = library().books.first { it.title == "The Salt Road" }
            val nine = library().books.first { it.title == "Nine Winters" }
            assertEquals(ExportManifest.hash(box.getValue(LibrarySyncFiles.LIBRARY).decodeToString()), head().library)
            val zip = java.util.zip.ZipInputStream(box.getValue(LibrarySyncFiles.covers(LibrarySyncFiles.bundle(salt.picture!!))).inputStream())
            assertEquals(salt.picture + ".jpg", zip.nextEntry.name)
            sync()
            assertEquals(emptyList(), written)

            val add = PhoneChange("a", 100, "2027-01-02", PhoneChange.Kind.ADD, nine.id, next = NextBook(100, nine.title, nine.author, note = "from Sam", addedOn = "2027-01-02"))
            val new = PhoneChange("b", 101, "2027-01-02", PhoneChange.Kind.ADD, title = "Glass Harbour", author = "Tom Harrow", next = NextBook(101, "Glass Harbour", "Tom Harrow"))
            val move = PhoneChange("c", 102, "2027-01-02", PhoneChange.Kind.MOVE, next = NextBook(101, ""), before = 100)
            val got = PhoneChange("d", 103, "2027-01-03", PhoneChange.Kind.FORM, title = "Glass Harbour", author = "Tom Harrow", form = BookForm.PAPER)
            val start = PhoneChange("e", 104, "2027-01-03", PhoneChange.Kind.STATUS, salt.id, status = ReadStatus.READING)
            val end = PhoneChange("f", 105, "2027-01-09", PhoneChange.Kind.STATUS, salt.id, status = ReadStatus.READ)
            val stars = PhoneChange("g", 106, "2027-01-09", PhoneChange.Kind.STARS, salt.id, stars = 5)
            val odd = PhoneChange("h", 107, "2027-01-09", PhoneChange.Kind.UNKNOWN)
            put(add, new, move, got, start, end, stars, odd)
            sync()
            assertEquals(setOf("a", "b", "c", "d", "e", "f", "g"), head().done)
            assertEquals(listOf("Glass Harbour", "Nine Winters"), library().next.map { it.next.title })
            assertEquals("from Sam", library().next[1].next.note)
            library().books.first { it.title == "Glass Harbour" }.let { assertEquals(setOf(BookForm.PAPER), it.forms); assertEquals("2027-01-03", it.addedOn) }
            library().books.first { it.id == salt.id }.let { assertEquals(listOf(5, 1), listOf(it.stars, it.timesRead)); assertEquals("2027-01-03 2027-01-09", it.reads.single().run { "$startedOn $finishedOn" }) }

            // Sent again, also after a restart: nothing happens twice. Forgotten once the phone is done with them.
            s = Shelves(books, { "{}" }, today = { LocalDate.of(2026, 12, 29) }).also { it.start(scope) }
            until { s.data.value.ready }
            sync()
            assertEquals(listOf(LibrarySyncFiles.PC), written)
            assertEquals(2, library().next.size)
            put(PhoneChange("i", 200, "2027-01-10", PhoneChange.Kind.OFF, next = NextBook(101, "")))
            sync()
            assertEquals(setOf("i"), head().done)
            assertEquals(listOf("Nine Winters"), library().next.map { it.next.title })
            put(PhoneChange("j", 201, "2027-01-10", PhoneChange.Kind.ADD, title = "Glass Harbour", author = "Tom Harrow", next = NextBook(201, "Glass Harbour", "Tom Harrow")))
            sync()
            assertEquals(2, library().next.size)
        } finally { scope.cancel() }
    }
}
