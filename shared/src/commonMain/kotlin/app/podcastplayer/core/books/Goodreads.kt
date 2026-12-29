package app.podcastplayer.core.books

import kotlinx.serialization.Serializable

/** One line of a Goodreads library export, with everything it says. */
@Serializable
data class GoodreadsBook(
    val title: String,
    val authors: List<String>,
    /** "read", "currently-reading", "to-read" or one of the reader's own. */
    val shelf: String,
    /** yyyy/MM/dd as Goodreads writes it, if a date was given. */
    val dateRead: String? = null,
    /** The edition on the shelf: "Hardcover", "Kindle Edition". */
    val binding: String? = null,
    /** How many copies the reader says they own. */
    val owned: Int = 0,
    /** Goodreads' own number for the edition. */
    val id: String = "",
    /** The long number if there is one, else the short one. */
    val isbn: String? = null,
    /** Your stars, 1 to 5; 0 if you gave none. */
    val stars: Int = 0,
    /** Everyone's stars. */
    val average: Double? = null,
    val publisher: String? = null,
    val pages: Int? = null,
    /** When this edition came out, and the book itself. */
    val year: String? = null,
    val firstYear: String? = null,
    val dateAdded: String? = null,
    /** Your own shelves, without the one every book is on. */
    val shelves: List<String> = emptyList(),
    val review: String? = null,
    val privateNotes: String? = null,
    /** How many times you've read it. */
    val timesRead: Int = 0,
) {
    /** "The Way of Kings (The Stormlight Archive, #1)": the series and the place in it are in the title. */
    val inSeries: Pair<String, String?>? get() = IN_SERIES.find(title)?.let { it.groupValues[1].trim().trimEnd(',').trim() to it.groupValues[2].ifEmpty { null } }?.takeIf { it.first.isNotEmpty() }
    val bareTitle: String get() = title.replace(IN_SERIES, "").trim().ifEmpty { title }

    val onPaper: Boolean get() = binding.orEmpty().let { b -> listOf("hardcover", "paperback", "board book").any { it in b.lowercase() } }
}

private val IN_SERIES = Regex("""\s*\(([^()]*?),?\s*#(\d+(?:\.\d+)?)?[^()]*\)\s*$""")

data class GoodreadsMatch(val book: Book, val read: GoodreadsBook, /** Title and author agree, and nothing else in the library fits as well. */ val sure: Boolean)

/** Finds which audiobooks are on a Goodreads "read" shelf. Goodreads closed its API, so this works from its "Export Library" file. */
object Goodreads {
    /** Null if this isn't a Goodreads export. */
    fun parse(csv: String): List<GoodreadsBook>? {
        val rows = rows(csv.removePrefix("\uFEFF"))
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return null
        fun col(name: String) = head.indexOf(name)
        val title = col("title")
        val author = col("author")
        val shelf = col("exclusive shelf")
        if (title < 0 || author < 0 || shelf < 0) return null
        val more = col("additional authors")
        val date = col("date read")
        val binding = col("binding")
        val owned = col("owned copies")
        val exclusive = setOf("read", "currently-reading", "to-read")
        fun List<String>.text(name: String): String? = getOrNull(col(name))?.trim()?.ifEmpty { null }
        // Goodreads has written stars as "5" and as "5.0".
        fun List<String>.whole(name: String): Int? = text(name)?.toDoubleOrNull()?.toInt()
        return rows.drop(1).mapNotNull { r ->
            val t = r.getOrNull(title)?.trim().orEmpty()
            if (t.isEmpty()) return@mapNotNull null
            GoodreadsBook(
                title = t,
                authors = (listOfNotNull(r.getOrNull(author)) + r.getOrNull(more).orEmpty().split(',')).map { it.trim() }.filter { it.isNotEmpty() },
                shelf = r.getOrNull(shelf)?.trim().orEmpty(),
                dateRead = r.getOrNull(date)?.trim()?.ifEmpty { null },
                binding = r.getOrNull(binding)?.trim()?.ifEmpty { null },
                owned = r.getOrNull(owned)?.trim()?.toIntOrNull() ?: 0,
                id = r.text("book id").orEmpty(),
                isbn = isbn(r.text("isbn13")) ?: isbn(r.text("isbn")),
                stars = r.whole("my rating") ?: 0,
                average = r.text("average rating")?.toDoubleOrNull()?.takeIf { it > 0 },
                publisher = r.text("publisher"),
                pages = r.whole("number of pages")?.takeIf { it > 0 },
                year = r.text("year published"),
                firstYear = r.text("original publication year"),
                dateAdded = r.text("date added"),
                shelves = r.text("bookshelves").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() && it !in exclusive },
                review = r.text("my review")?.replace(Regex("<br\\s*/?>"), "\n"),
                privateNotes = r.text("private notes"),
                timesRead = r.whole("read count") ?: 0,
            )
        }
    }

    /** The digits of an ISBN, however it's written (Goodreads writes ="0441172717"); null if it isn't one. */
    fun isbn(s: String?): String? = s?.uppercase()?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 }?.let(::isbn13)

    /** The short and the long number of one edition are the same but for the front and the check digit. */
    private fun isbn13(s: String): String {
        if (s.length == 13) return s
        val core = "978" + s.take(9)
        if (!core.all { it.isDigit() }) return s
        val sum = core.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        return core + (10 - sum % 10) % 10
    }

    /**
     * The books of yours that are finished and, as far as [goodreads] tells, not on the "read" shelf
     * there. Without an export to compare with, that's every finished one.
     */
    fun missing(library: List<Book>, states: Map<String, BookState>, goodreads: List<GoodreadsBook>): List<Book> {
        val there = match(library, goodreads).map { it.book.id }.toSet()
        return library.filter { states[it.id]?.status == BookStatus.FINISHED && it.id !in there }.distinctBy { BookText.sortKey(it.title) + "|" + BookText.surname(it.author) }
    }

    /** A file for Goodreads' "Import books", with [day] giving yyyy/MM/dd for a time. */
    fun export(books: List<Book>, states: Map<String, BookState>, day: (Long) -> String): String {
        fun cell(s: String) = "\"" + s.replace("\"", "\"\"").replace('\n', ' ') + "\""
        val rows = books.map { b ->
            val authors = BookText.authors(b.author)
            listOf(b.title, authors.firstOrNull().orEmpty(), authors.drop(1).joinToString(", "), "", "", "Audiobook", b.year?.take(4).orEmpty(), states[b.id]?.finishedAt?.let(day).orEmpty(), "read", "read")
        }
        val head = listOf("Title", "Author", "Additional Authors", "ISBN", "ISBN13", "Binding", "Year Published", "Date Read", "Bookshelves", "Exclusive Shelf")
        return (listOf(head) + rows).joinToString("\r\n", postfix = "\r\n") { row -> row.joinToString(",") { cell(it) } }
    }

    /** Comma-separated values with quotes, which may hold commas, line breaks and doubled quotes. */
    internal fun rows(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() { row.add(cell.toString()); cell.clear() }
        fun endRow() { endCell(); if (row.any { it.isNotBlank() }) out.add(row); row = ArrayList() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> cell.append(c)
                c == ',' -> endCell()
                c == '\n' -> endRow()
                c != '\r' -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return out
    }

    private val BRACKETS = Regex("""\s*[(\[][^()\[\]]*[)\]]\s*$""")
    private val VOLUME = Regex("""[,:]?\s+(?:book|volume|vol\.?)\s+(\d+)\s*$""", RegexOption.IGNORE_CASE)

    /**
     * "The Way of Kings (The Stormlight Archive, #1)" taken apart. Shops write the same book in
     * several ways: "Saga: The Second Tale, Volume 2", "The Second Tale", "Saga 2", "Saga, Book 2".
     */
    internal class Title(raw: String) {
        private val bare = raw.replace(BRACKETS, "").ifBlank { raw }
        private val number = VOLUME.find(bare)?.groupValues?.get(1)
        private val named = bare.replace(VOLUME, "").ifBlank { bare }

        /** Before the colon, and after it. */
        val main = BookText.sortKey(named.substringBefore(':')).let { if (number != null && ':' !in named && number != "1") "$it $number" else it }
        val rest = BookText.sortKey(named.substringAfter(':', ""))
        val full = if (rest.isEmpty()) main else "$main $rest"

        /** Every name this book may go by. "We Are Few (We Are Tom)" has part of its title in brackets. */
        val names = setOf(full, BookText.sortKey(bare.replace(BRACKETS, "").ifBlank { bare }))
    }

    private fun alike(a: String, b: String) = a == b || a.startsWith("$b ") || b.startsWith("$a ")

    /** How well they fit: 4 the same with its own subtitle, 3 the same title, 2 the same but for a series name or subtitle, 1 maybe, 0 another book. */
    internal fun fit(mine: Title, subtitle: String, theirs: Title): Int = when {
        mine.names.any { it in theirs.names } -> 3
        // "Saga: The Second Tale" and "The Second Tale", either way round.
        mine.rest.isNotEmpty() && theirs.rest.isEmpty() && mine.rest == theirs.main -> 2
        theirs.rest.isNotEmpty() && mine.rest.isEmpty() && theirs.rest == mine.main -> 2
        mine.main != theirs.main -> 0
        // "Saga: One" and "Saga: Two" are two books.
        mine.rest.isNotEmpty() && theirs.rest.isNotEmpty() -> if (alike(mine.rest, theirs.rest)) 2 else 0
        mine.rest.isNotEmpty() -> 1
        theirs.rest.isEmpty() -> 3
        subtitle.isNotEmpty() && alike(subtitle, theirs.rest) -> 4
        // Theirs has more to its title than mine: the same book, or another of its series.
        else -> 1
    }

    /** What to say beside books and missing series books, by [Book.id] or [SeriesBook.asin]. Only sure matches. */
    fun notes(library: List<Book>, series: List<BookSeries>, goodreads: List<GoodreadsBook>): Map<String, ReadNote> {
        val others = series.flatMap { it.books }.distinctBy { it.asin }
            .map { Book(id = it.asin, title = it.title, author = it.author, series = "x", seriesPart = it.asin) }
        // A book on another shelf ("to-read") can still be one you own.
        val any = goodreads.map { it.copy(shelf = "read") }
        val shelf = goodreads.associateBy({ it.copy(shelf = "read") }, { it.shelf })
        return (match(library, any) + match(others, any)).filter { it.sure }.mapNotNull { m ->
            val read = shelf[m.read] == "read"
            val note = ReadNote(read, m.read.dateRead?.take(4)?.takeIf { read }, m.read.binding?.takeIf { it != "Unknown Binding" }, m.read.onPaper, m.read.owned > 0)
            if (read || note.owned) m.book.id to note else null
        }.toMap()
    }

    fun match(library: List<Book>, goodreads: List<GoodreadsBook>): List<GoodreadsMatch> {
        val read = goodreads.filter { it.shelf == "read" }.map { it to Title(it.title) }
        val byAuthor = HashMap<String, MutableList<Pair<GoodreadsBook, Title>>>()
        for (r in read) r.first.authors.map(BookText::surname).toSet().forEach { byAuthor.getOrPut(it) { ArrayList() }.add(r) }
        val titles = library.associate { b -> b.id to Title(b.title) }
        // Two editions of one book are both read; two books that only share a title are not.
        val sameTitle = library.groupBy { titles.getValue(it.id).full }.mapValues { (_, all) ->
            all.map { b -> if (b.series != null && b.seriesPart != null) "${BookText.surname(b.author)} ${BookText.plain(b.series)} ${b.seriesPart}" else b.id }.distinct().size
        }
        return library.mapNotNull { b ->
            val mine = titles.getValue(b.id)
            val subtitle = b.subtitle?.let(BookText::sortKey).orEmpty()
            val names = b.author.split(',', ';', '&').map(BookText::surname).filter { it.isNotEmpty() }.toSet()
            val best = names.flatMap { byAuthor[it].orEmpty() }.distinct()
                .map { (g, t) -> g to fit(mine, subtitle, t) }.filter { it.second > 0 }
                .maxByOrNull { (g, n) -> n * 2 + (if (g.dateRead != null) 1 else 0) } ?: return@mapNotNull null
            GoodreadsMatch(b, best.first, sure = best.second == 4 || best.second >= 2 && sameTitle[mine.full] == 1)
        }.sortedWith(compareByDescending<GoodreadsMatch> { it.sure }.thenBy { BookText.sortKey(it.book.title) })
    }
}
