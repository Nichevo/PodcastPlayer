package app.podcastplayer.core.books

enum class BookFilter(val label: String) { ALL("All"), PLAYING("Playing"), NOT_STARTED("Not started"), FINISHED("Finished"), ON_PHONE("On phone") }

enum class BookSort(val label: String) { TITLE("Title"), AUTHOR("Author"), SERIES("Series"), ADDED("Recently added"), LENGTH("Longest") }

data class BookSection(val title: String?, val books: List<Book>)

/** Puts the books in the order a page shows them. */
object BookShelf {
    fun status(id: String, states: Map<String, BookState>): BookStatus = states[id]?.status ?: BookStatus.NOT_STARTED

    fun fits(b: Book, filter: BookFilter, states: Map<String, BookState>, onPhone: Set<String>): Boolean = when (filter) {
        BookFilter.ALL -> true
        BookFilter.PLAYING -> status(b.id, states) == BookStatus.PLAYING
        BookFilter.NOT_STARTED -> status(b.id, states) == BookStatus.NOT_STARTED
        BookFilter.FINISHED -> status(b.id, states) == BookStatus.FINISHED
        BookFilter.ON_PHONE -> b.id in onPhone
    }

    /** Every word of [query] somewhere in the title, author, narrator or series. */
    fun matches(b: Book, query: String): Boolean {
        val words = BookText.plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val text = BookText.plain(listOfNotNull(b.title, b.subtitle, b.author, b.narrator, b.series).joinToString(" "))
        return words.all { it in text }
    }

    fun arrange(
        books: List<Book>,
        states: Map<String, BookState>,
        filter: BookFilter = BookFilter.ALL,
        sort: BookSort = BookSort.TITLE,
        query: String = "",
        onPhone: Set<String> = emptySet(),
    ): List<BookSection> {
        val shown = books.filter { fits(it, filter, states, onPhone) && matches(it, query) }
        if (shown.isEmpty()) return emptyList()
        val out = ArrayList<BookSection>()
        // What you're in the middle of comes first, last heard on top.
        val playing = if (filter == BookFilter.ALL || filter == BookFilter.PLAYING) {
            shown.filter { status(it.id, states) == BookStatus.PLAYING }.sortedByDescending { states[it.id]?.lastPlayedAt ?: 0L }
        } else emptyList()
        if (playing.isNotEmpty()) out += BookSection("Playing now", playing)
        val rest = shown - playing.toSet()
        val byTitle = compareBy<Book> { BookText.sortKey(it.title) }
        when (sort) {
            BookSort.TITLE -> out.addAll(section(rest.sortedWith(byTitle), playing.isNotEmpty()))
            BookSort.ADDED -> out.addAll(section(rest.sortedWith(compareByDescending<Book> { it.addedAt }.then(byTitle)), playing.isNotEmpty()))
            BookSort.LENGTH -> out.addAll(section(rest.sortedByDescending { it.durationMs }, playing.isNotEmpty()))
            BookSort.AUTHOR -> rest.groupBy { it.author.ifBlank { "Unknown author" } }.entries
                .sortedBy { BookText.sortKey(BookText.surname(it.key)) + " " + BookText.plain(it.key) }
                .forEach { (author, list) -> out += BookSection(author, list.sortedWith(compareBy<Book> { it.series?.let(BookText::sortKey) ?: "" }.thenBy { partNumber(it) }.then(byTitle))) }
            BookSort.SERIES -> {
                rest.filter { it.series != null }.groupBy { BookText.sortKey(it.series.orEmpty()) }.entries.sortedBy { it.key }
                    .forEach { (_, list) -> out += BookSection(list.first().series, list.sortedWith(compareBy<Book> { partNumber(it) }.then(byTitle))) }
                rest.filter { it.series == null }.takeIf { it.isNotEmpty() }?.let { out += BookSection("Not in a series", it.sortedWith(byTitle)) }
            }
        }
        return out
    }

    private fun section(list: List<Book>, titled: Boolean) = if (list.isEmpty()) emptyList() else listOf(BookSection(if (titled) "The rest of the library" else null, list))

    private fun partNumber(b: Book): Double = b.seriesPart?.let { Regex("""\d+(\.\d+)?""").find(it)?.value?.toDoubleOrNull() } ?: Double.MAX_VALUE
}
