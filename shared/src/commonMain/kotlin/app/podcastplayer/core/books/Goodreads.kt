package app.podcastplayer.core.books

/** One line of a Goodreads library export. */
data class GoodreadsBook(
    val title: String,
    val authors: List<String>,
    /** "read", "currently-reading", "to-read" or one of the reader's own. */
    val shelf: String,
    /** yyyy/MM/dd as Goodreads writes it, if a date was given. */
    val dateRead: String? = null,
)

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
        return rows.drop(1).mapNotNull { r ->
            val t = r.getOrNull(title)?.trim().orEmpty()
            if (t.isEmpty()) return@mapNotNull null
            GoodreadsBook(
                title = t,
                authors = (listOfNotNull(r.getOrNull(author)) + r.getOrNull(more).orEmpty().split(',')).map { it.trim() }.filter { it.isNotEmpty() },
                shelf = r.getOrNull(shelf)?.trim().orEmpty(),
                dateRead = r.getOrNull(date)?.trim()?.ifEmpty { null },
            )
        }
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

    /** "The Way of Kings (The Stormlight Archive, #1)": the main title and the rest after a colon. */
    private class Title(raw: String) {
        private val bare = raw.replace(Regex("""\s*[(\[][^()\[\]]*[)\]]\s*$"""), "").ifBlank { raw }
        val main = BookText.sortKey(bare.substringBefore(':'))
        val rest = BookText.plain(bare.substringAfter(':', ""))
        val full = BookText.sortKey(bare)
    }

    fun match(library: List<Book>, goodreads: List<GoodreadsBook>): List<GoodreadsMatch> {
        val read = goodreads.filter { it.shelf == "read" }.map { it to Title(it.title) }
        val byMain = read.groupBy { it.second.main }
        val libraryTitles = library.associate { b -> b.id to Title(b.title) }
        val sameTitle = library.groupingBy { libraryTitles.getValue(it.id).main }.eachCount()
        return library.mapNotNull { b ->
            val mine = libraryTitles.getValue(b.id)
            val subtitle = b.subtitle?.let(BookText::plain).orEmpty().ifEmpty { mine.rest }
            val names = b.author.split(',', ';', '&').map(BookText::surname).filter { it.isNotEmpty() }.toSet()
            // The library may have the whole title in one, "Alien: Out of the Shadows", or the subtitle apart.
            val found = (byMain[mine.main].orEmpty() + read.filter { it.second.full == mine.full })
                .distinct()
                .filter { (g, _) -> g.authors.any { BookText.surname(it) in names } }
            val best = found.maxByOrNull { (g, t) ->
                (if (t.full == mine.full || (t.rest.isNotEmpty() && t.rest == subtitle)) 2 else 0) + (if (g.dateRead != null) 1 else 0)
            } ?: return@mapNotNull null
            val t = best.second
            val exact = t.full == mine.full || (t.rest.isNotEmpty() && t.rest == subtitle)
            // One of them without a subtitle is the usual case. Two different subtitles can be two books of a series.
            val fits = exact || t.rest.isEmpty() || subtitle.isEmpty() || t.rest.startsWith(subtitle) || subtitle.startsWith(t.rest)
            val alone = exact && t.rest.isNotEmpty() || sameTitle[mine.main] == 1
            GoodreadsMatch(b, best.first, sure = fits && alone)
        }.sortedWith(compareByDescending<GoodreadsMatch> { it.sure }.thenBy { BookText.sortKey(it.book.title) })
    }
}
