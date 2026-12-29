package app.podcastplayer.core.books

import kotlinx.serialization.Serializable

/** What the library can be narrowed down by. */
@Serializable
enum class Facet(val label: String) {
    COPY("Copy"), STATUS("Status"), FORM("Form"), PHONE("Phone"), SERIES("Series"), LENGTH("Length"), STARS("Your stars"),
    GENRE("Genre"), SHELF("Goodreads shelf"), AUTHOR("Author"), YEAR_READ("Year read"), FOLDER("Folder"),
    MISSING("Details missing"),
}

@Serializable
enum class LibrarySort(val label: String, /** The way round that's asked for most. */ val down: Boolean = false) {
    TITLE("Title"), AUTHOR("Author"), SERIES("Series"), ADDED("Added", true), READ("Last read", true), STARS("Your stars", true),
    AVERAGE("Goodreads rating", true), PAGES("Pages"), YEAR("Year", true),
}

@Serializable
enum class LibraryGroup(val label: String) { NONE("No groups"), SERIES("Series"), AUTHOR("Author"), GENRE("Genre"), YEAR_READ("Year read"), STATUS("Status") }

/** The filters, order and groups of the library page. Saved views are these with a name. */
@Serializable
data class LibraryView(
    val picked: Map<Facet, Set<String>> = mapOf(Facet.COPY to setOf(LibraryShelf.HAVE)),
    val sort: LibrarySort = LibrarySort.TITLE,
    val down: Boolean = false,
    /** Puts books in order that are the same in [sort]. */
    val then: LibrarySort? = null,
    val group: LibraryGroup = LibraryGroup.NONE,
) {
    fun toggle(f: Facet, key: String): LibraryView {
        val now = picked[f].orEmpty().let { if (key in it) it - key else it + key }
        return copy(picked = if (now.isEmpty()) picked - f else picked + (f to now))
    }

    fun sortBy(s: LibrarySort): LibraryView = if (s == sort) copy(down = !down) else copy(sort = s, down = s.down, then = then.takeIf { it != s })
}

@Serializable data class SavedView(val name: String, val view: LibraryView)

data class FacetOption(val key: String, val label: String, val count: Int, val on: Boolean)

data class LibrarySection(val title: String?, val books: List<LibraryBook>)

data class LibraryPageData(val sections: List<LibrarySection>, val facets: Map<Facet, List<FacetOption>>, val shown: Int)

object LibraryShelf {
    const val HAVE = "have"
    const val UNKNOWN = "unknown"
    const val NEXT = "next"
    const val STARTED = "started"
    const val ALONE = "alone"
    const val THERE = "there"
    const val COMING = "coming"
    const val READY = "ready"

    private val COPY = mapOf(HAVE to "I have it", UNKNOWN to "No copy known")
    private val PLACE = mapOf(NEXT to "Next one to read", STARTED to "Series I've started", ALONE to "Not in a series")
    private val PHONE = linkedMapOf(THERE to "On the phone", COMING to "On its way there", READY to "Not sent yet")
    private val MISSING = linkedMapOf("author" to "No author", "pages" to "No page count", "year" to "No year", "genre" to "No genre")
    private val LENGTH = linkedMapOf("s" to "Under 300 pages", "m" to "300 to 500", "l" to "Over 500", "" to "Not known")

    /** The options of [f] that [b] falls under. [folders] gives the folders its files are in, [phone] if it's on the phone. */
    fun values(b: LibraryBook, f: Facet, folders: (LibraryBook) -> Set<String>, phone: (LibraryBook) -> String? = { null }): Set<String> = when (f) {
        Facet.COPY -> setOf(if (b.have) HAVE else UNKNOWN)
        Facet.STATUS -> setOf(b.status.name)
        Facet.FORM -> b.forms.map { it.name }.toSet()
        Facet.SERIES -> b.place
        Facet.LENGTH -> setOf(when (val p = b.pages) { null -> ""; in 0..299 -> "s"; in 300..500 -> "m"; else -> "l" })
        Facet.STARS -> setOf(b.stars.toString())
        Facet.GENRE -> b.genres.map(BookText::plain).toSet().ifEmpty { setOf("") }
        Facet.SHELF -> b.shelves.toSet()
        Facet.AUTHOR -> BookText.authors(b.author).toSet()
        Facet.YEAR_READ -> b.reads.mapNotNull { it.finishedOn?.take(4) }.toSet().ifEmpty { if (b.status == ReadStatus.READ) setOf("") else emptySet() }
        Facet.FOLDER -> folders(b)
        Facet.PHONE -> setOfNotNull(phone(b))
        // An audiobook has no pages to miss.
        Facet.MISSING -> setOfNotNull(
            "author".takeIf { b.author.isBlank() }, "pages".takeIf { b.pages == null && b.forms != setOf(BookForm.AUDIO) }, "year".takeIf { b.year == null }, "genre".takeIf { b.genres.isEmpty() },
        )
    }

    private fun label(f: Facet, key: String, genres: Map<String, String>): String = when (f) {
        Facet.COPY -> COPY[key]
        Facet.STATUS -> ReadStatus.entries.firstOrNull { it.name == key }?.label
        Facet.FORM -> BookForm.entries.firstOrNull { it.name == key }?.label
        Facet.SERIES -> PLACE[key]
        Facet.LENGTH -> LENGTH[key]
        Facet.MISSING -> MISSING[key]
        Facet.PHONE -> PHONE[key]
        Facet.STARS -> if (key == "0") "None given" else "★".repeat(key.toIntOrNull() ?: 0)
        Facet.GENRE -> genres[key]
        Facet.FOLDER -> key.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { key }
        else -> null
    } ?: key.ifEmpty { "Not known" }

    fun label(f: Facet, key: String, books: List<LibraryBook>): String = label(f, key, if (f == Facet.GENRE) genreNames(books) else emptyMap())

    private fun genreNames(books: List<LibraryBook>): Map<String, String> = HashMap<String, String>().also { m -> books.forEach { b -> b.genres.forEach { m.getOrPut(BookText.plain(it)) { it } } } }

    /** The order the options are listed in: a fixed one, or the ones with most books first. */
    private fun order(f: Facet): Comparator<FacetOption> = when (f) {
        Facet.COPY -> compareBy { COPY.keys.indexOf(it.key) }
        Facet.STATUS -> compareBy { o -> ReadStatus.entries.indexOfFirst { it.name == o.key } }
        Facet.FORM -> compareBy { o -> BookForm.entries.indexOfFirst { it.name == o.key } }
        Facet.SERIES -> compareBy { PLACE.keys.indexOf(it.key) }
        Facet.LENGTH -> compareBy { LENGTH.keys.indexOf(it.key) }
        Facet.PHONE -> compareBy { PHONE.keys.indexOf(it.key) }
        Facet.MISSING -> compareBy { MISSING.keys.indexOf(it.key) }
        Facet.STARS, Facet.YEAR_READ -> compareByDescending { it.key }
        else -> compareBy<FacetOption> { it.key.isEmpty() }.thenByDescending { it.count }.thenBy { it.label.lowercase() }
    }

    /** Every word of [query] somewhere in the title, author, series, narrator or ISBN. */
    fun matches(b: LibraryBook, query: String): Boolean {
        val words = BookText.plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        Goodreads.isbn(query)?.let { if (it == b.isbn || b.ebooks.any { e -> e.isbn == it }) return true }
        val text = BookText.plain((listOfNotNull(b.title, b.author, b.series) + b.audio.map { it.narrator + " " + it.title } + b.ebooks.map { it.title }).joinToString(" "))
        return words.all { it in text }
    }

    fun page(books: List<LibraryBook>, view: LibraryView, query: String = "", folders: (LibraryBook) -> Set<String> = { emptySet() }, phone: (LibraryBook) -> String? = { null }): LibraryPageData {
        val counts = Facet.entries.associateWith { HashMap<String, Int>() }
        val shown = ArrayList<LibraryBook>()
        val active = view.picked.filterValues { it.isNotEmpty() }
        for (b in books) {
            if (!matches(b, query)) continue
            val values = Facet.entries.associateWith { values(b, it, folders, phone) }
            val fails = active.filter { (f, keys) -> values.getValue(f).none { it in keys } }.keys
            if (fails.isEmpty()) shown += b
            // An option's number is what you'd see by ticking it: the other filters count, its own list doesn't.
            if (fails.size <= 1) for (f in Facet.entries) if (fails.isEmpty() || f in fails) values.getValue(f).forEach { counts.getValue(f)[it] = (counts.getValue(f)[it] ?: 0) + 1 }
        }
        val genres = genreNames(books)
        val facets = Facet.entries.associateWith { f ->
            val on = view.picked[f].orEmpty()
            val n = counts.getValue(f)
            (n.keys + on).map { FacetOption(it, label(f, it, genres), n[it] ?: 0, it in on) }.sortedWith(order(f))
        }
        return LibraryPageData(sections(shown, view, genres), facets, shown.size)
    }

    private fun part(b: LibraryBook): Double = b.seriesPart?.let { Regex("""\d+(\.\d+)?""").find(it)?.value?.toDoubleOrNull() } ?: Double.MAX_VALUE

    /** Books that have nothing to go by come last, whichever way round. */
    private fun <T : Comparable<T>> by(down: Boolean, key: (LibraryBook) -> T?): Comparator<LibraryBook> = Comparator { a, b ->
        val x = key(a)
        val y = key(b)
        when {
            x == null || y == null -> (if (x == null) 1 else 0) - (if (y == null) 1 else 0)
            else -> if (down) y.compareTo(x) else x.compareTo(y)
        }
    }

    private fun order(s: LibrarySort, down: Boolean): Comparator<LibraryBook> = when (s) {
        LibrarySort.TITLE -> by(down) { BookText.sortKey(it.title) }
        LibrarySort.AUTHOR -> by(down) { b -> b.author.ifBlank { null }?.let { BookText.surname(it) + " " + BookText.plain(it) } }
        LibrarySort.SERIES -> by(down) { b: LibraryBook -> b.series?.let(BookText::series) }.then(by(false) { part(it) })
        LibrarySort.ADDED -> by(down) { it.addedOn }
        LibrarySort.READ -> by(down) { it.finishedOn }
        LibrarySort.STARS -> by(down) { b -> b.stars.takeIf { it > 0 } }
        LibrarySort.AVERAGE -> by(down) { it.average }
        LibrarySort.PAGES -> by(down) { it.pages }
        LibrarySort.YEAR -> by(down) { it.year }
    }

    private fun sections(books: List<LibraryBook>, view: LibraryView, genres: Map<String, String>): List<LibrarySection> {
        if (books.isEmpty()) return emptyList()
        var order = order(view.sort, view.down)
        view.then?.let { order = order.then(order(it, it.down)) }
        order = order.then(order(LibrarySort.TITLE, false))
        val sorted = books.sortedWith(order)
        fun grouped(none: String, down: Boolean = false, key: (LibraryBook) -> List<Pair<String, String>>): List<LibrarySection> {
            val all = LinkedHashMap<String, Pair<String, MutableList<LibraryBook>>>()
            val rest = ArrayList<LibraryBook>()
            for (b in sorted) { val k = key(b); if (k.isEmpty()) rest += b; k.forEach { (id, name) -> all.getOrPut(id) { name to ArrayList() }.second += b } }
            val named = all.entries.sortedBy { it.key }.let { if (down) it.reversed() else it }.map { LibrarySection(it.value.first, it.value.second) }
            return if (rest.isEmpty()) named else named + LibrarySection(none, rest)
        }
        return when (view.group) {
            LibraryGroup.NONE -> listOf(LibrarySection(null, sorted))
            LibraryGroup.SERIES -> grouped("Not in a series") { b -> listOfNotNull(b.series?.let { BookText.series(it) to it }) }
                // A series reads in its own order, unless you asked for another one.
                .map { s -> if (view.sort == LibrarySort.TITLE && s.books.any { it.series != null }) s.copy(books = s.books.sortedBy(::part)) else s }
            LibraryGroup.AUTHOR -> grouped("Unknown author") { b -> listOfNotNull(BookText.authors(b.author).firstOrNull()?.let { BookText.surname(it) + " " + BookText.plain(it) to it }) }
            LibraryGroup.GENRE -> grouped("No genre known") { b -> b.genres.map { BookText.plain(it) to (genres[BookText.plain(it)] ?: it) } }
            LibraryGroup.YEAR_READ -> grouped("No date read", down = true) { b -> listOfNotNull(b.finishedOn?.take(4)?.let { it to "Read in $it" }) }
            LibraryGroup.STATUS -> ReadStatus.entries.mapNotNull { st -> sorted.filter { it.status == st }.takeIf { it.isNotEmpty() }?.let { LibrarySection(st.label, it) } }
        }
    }
}

/** Reading lists of books, and writing the library out for a spreadsheet. */
object LibraryFiles {
    private fun form(s: String): BookForm? = s.lowercase().let { f ->
        when {
            "kindle" in f || "ebook" in f || "e-book" in f -> BookForm.KINDLE
            "audio" in f || "audible" in f -> BookForm.AUDIO
            "epub" in f -> BookForm.EPUB
            "pdf" in f -> BookForm.PDF
            listOf("paper", "print", "hard", "book").any { it in f } -> BookForm.PAPER
            else -> null
        }
    }

    /** A day written as 2026-12-29, 2026/12/29 or 29 Dec 2026; null for anything that could be read two ways. */
    fun day(s: String?): String? {
        val t = s?.trim()?.take(20) ?: return null
        Regex("""^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""").find(t)?.let { m ->
            val (y, mo, d) = m.destructured
            return day(y.toInt(), mo.toInt(), d.toInt())
        }
        Regex("""^(\d{1,2})\s+([A-Za-z]{3})[a-z]*\.?,?\s+(\d{4})""").find(t)?.let { m ->
            val month = MONTHS.indexOf(m.groupValues[2].lowercase()) + 1
            return day(m.groupValues[3].toInt(), month, m.groupValues[1].toInt())
        }
        return null
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun day(y: Int, m: Int, d: Int): String? {
        val longest = when (m) { 2 -> if (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0)) 29 else 28; 4, 6, 9, 11 -> 30; in 1..12 -> 31; else -> 0 }
        return if (d in 1..longest && y in 1000..9999) "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}" else null
    }

    /** The rows of a list by the names of its columns, however those are written: "Order Date", "OrderDate". */
    private class Table(private val head: List<String>, val rows: List<List<String>>) {
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 } } ?: -1
    }

    private fun table(csv: String): Table? {
        val rows = Goodreads.rows(csv.removePrefix("\uFEFF"))
        return Table(rows.firstOrNull()?.map { h -> h.lowercase().filter { it.isLetterOrDigit() } } ?: return null, rows.drop(1))
    }

    private fun List<String>.at(i: Int) = getOrNull(i)?.trim()?.ifEmpty { null }

    /** A list with a "Title" column. [form] is what the books are when the list doesn't say. Null if it isn't such a list. */
    fun list(csv: String, form: BookForm): List<ListedBook>? {
        val t = table(csv) ?: return null
        val title = t.col("title", "book", "booktitle", "name", "productname")
        if (title < 0) return null
        val author = t.col("author", "authors", "writer")
        val kind = t.col("form", "format", "type", "binding")
        val got = t.col("bought", "purchased", "datebought", "purchasedate", "orderdate", "date")
        val isbn = t.col("isbn13", "isbn")
        val asin = t.col("asin")
        return t.rows.mapNotNull { r ->
            ListedBook(r.at(title) ?: return@mapNotNull null, r.at(author).orEmpty(), r.at(kind)?.let(::form) ?: form, Goodreads.isbn(r.at(isbn)), r.at(asin), day(r.at(got)))
        }.distinct()
    }

    /** A list of books to read. One line may be only a link: its title stays empty, for you to fill in. Null if it isn't such a list. */
    fun wanted(csv: String): List<NextBook>? {
        val t = table(csv) ?: return null
        val title = t.col("title", "book", "booktitle", "name")
        if (title < 0) return null
        val author = t.col("author", "authors", "writer")
        val later = t.col("when", "list", "priority")
        val note = t.col("note", "notes", "why")
        val isbn = t.col("isbn13", "isbn")
        val link = t.col("link", "url")
        return t.rows.mapNotNull { r ->
            val url = r.at(link)?.takeIf { BookLink.isLink(it) }
            val name = r.at(title) ?: url?.let { BookLink.parse(it).title }.orEmpty()
            if (name.isEmpty() && url == null) null
            else NextBook(0, name, r.at(author).orEmpty(), r.at(later)?.lowercase() in setOf("later", "maybe", "someday", "consider"), Goodreads.isbn(r.at(isbn)) ?: url?.let { BookLink.parse(it).isbn }, url, r.at(note).orEmpty())
        }
    }

    /** Adds a list to the ones before: a book that's in both is kept once, with the newer word on it. */
    fun add(old: List<ListedBook>, new: List<ListedBook>): List<ListedBook> {
        fun key(b: ListedBook) = BookLibrary.key(b.title, b.author) + b.form
        val before = old.associateBy(::key)
        val names = new.map(::key).toSet()
        val all = old.filter { key(it) !in names } + new.map { n -> before[key(n)]?.let { fill(n, it) } ?: n }
        // A line without an author is the same book as the only one of that name.
        fun name(b: ListedBook) = BookText.sortKey(ShopTitle.of(b.title).title) + b.form
        val written = all.withIndex().filter { it.value.author.isNotBlank() }.groupBy { name(it.value) }
        val into = all.withIndex().filter { it.value.author.isBlank() }.mapNotNull { (i, b) -> written[name(b)]?.singleOrNull()?.let { i to it.index } }.toMap()
        val more = into.entries.groupBy({ it.value }, { all[it.key] })
        return all.mapIndexedNotNull { i, b -> if (i in into) null else more[i]?.fold(b, ::fill) ?: b }
    }

    private fun fill(b: ListedBook, from: ListedBook) = b.copy(isbn = b.isbn ?: from.isbn, asin = b.asin ?: from.asin, gotOn = b.gotOn ?: from.gotOn, picture = b.picture ?: from.picture)

    /** The same for a page of your Kindle library. Samples an older version took for books go. */
    fun addKindle(old: List<ListedBook>, page: AmazonList): List<ListedBook> {
        val again = page.books.associateBy { it.asin }
        val left = old.filter { it.form != BookForm.KINDLE || it.asin == null || it.asin !in page.samples && it.asin !in again }
        val got = old.filter { it.asin != null && it.gotOn != null }.associate { it.asin to it.gotOn }
        return add(left, page.books.map { ListedBook(it.title, it.author, BookForm.KINDLE, asin = it.asin, gotOn = got[it.asin], picture = it.picture) })
    }

    /** The whole library, for a spreadsheet. */
    fun export(books: List<LibraryBook>): String {
        fun cell(s: String): String {
            // A title that starts like a formula would be run as one.
            val safe = if (s.isNotEmpty() && s[0] in "=+-@") "'$s" else s
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
        val head = listOf(
            "Title", "Author", "Series", "Number", "Have it as", "Status", "Started", "Finished", "Times read", "All readings", "My stars", "Goodreads rating",
            "Pages", "Year", "ISBN", "ASIN", "Goodreads shelves", "Genres", "Added", "Review",
        )
        val rows = books.map { b ->
            listOf(
                b.title, b.author, b.series.orEmpty(), b.seriesPart.orEmpty(), b.forms.sorted().joinToString(", ") { it.label }.ifEmpty { "No copy known" },
                if (b.wanted) "Want to read" else b.status.label, b.startedOn.orEmpty(), b.finishedOn.orEmpty(), b.timesRead.takeIf { it > 0 }?.toString().orEmpty(),
                b.reads.joinToString("; ") { "${it.startedOn ?: "?"} to ${it.finishedOn ?: "?"}" }, b.stars.takeIf { it > 0 }?.toString().orEmpty(), b.average?.toString().orEmpty(),
                b.pages?.toString().orEmpty(), b.year.orEmpty(), b.isbn.orEmpty(), b.asin.orEmpty(), b.shelves.joinToString(", "), b.genres.joinToString(", "), b.addedOn.orEmpty(), b.review.orEmpty(),
            )
        }
        return "\uFEFF" + (listOf(head) + rows).joinToString("\r\n", postfix = "\r\n") { row -> row.joinToString(",") { cell(it) } }
    }
}

/** What a link to a book says without opening it. */
data class BookLink(val title: String? = null, val isbn: String? = null, val asin: String? = null) {
    companion object {
        private val ISBN = Regex("""(?<!\d)97[89]\d{10}(?!\d)""")
        private val AMAZON = Regex("""/(?:dp|gp/product|gp/aw/d)/([A-Z0-9]{10})""")
        private val NOT_TITLES = setOf("dp", "gp", "product", "book", "books", "show", "title", "ebook", "p", "en", "index", "details", "store", "audiobook", "work", "works")

        fun isLink(s: String): Boolean = Regex("""^https?://\S+$""", RegexOption.IGNORE_CASE).matches(s.trim())

        fun parse(url: String): BookLink {
            val path = url.trim().substringAfter("://").substringBefore('#').substringBefore('?').substringAfter('/', "")
            val code = AMAZON.find("/$path")?.groupValues?.get(1)
            val words = path.split('/').map { part ->
                part.removeSuffix(".html").removeSuffix(".htm").replace(Regex("""%[0-9A-Fa-f]{2}"""), " ")
                    // "7235533-the-way-of-kings", and the shop's own additions.
                    .replace(Regex("""^\d+[-._]"""), "").replace(Regex("""[-_.+]+"""), " ").replace(Regex("""\b97[89]\d{10}\b"""), "")
                    .replace(Regex("""\s+(ebook|audiobook|paperback|hardcover)$""", RegexOption.IGNORE_CASE), "").trim()
            }
            val title = words.filter { w -> w.any { it.isLetter() } && w.lowercase() !in NOT_TITLES && w != code && !w.startsWith("ref=") && w.length > 1 }
                .maxByOrNull { w -> w.count { it == ' ' } * 100 + w.length }
            return BookLink(title, ISBN.find(url)?.value ?: code?.takeIf { it[0].isDigit() }?.let(Goodreads::isbn), code?.takeIf { !it[0].isDigit() })
        }
    }
}
