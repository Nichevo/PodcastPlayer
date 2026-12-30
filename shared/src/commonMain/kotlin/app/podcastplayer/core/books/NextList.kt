package app.podcastplayer.core.books

import kotlinx.serialization.Serializable

/** What speaks for a book on the Read next list, to narrow it down by. */
@Serializable
enum class NextWhy(val label: String) { SERIES("Series I rate 4★+"), AUTHOR("Author I rate 4★+"), READERS("Goodreads 4★+"), NOTE("Has a note"), NEW("Added this month") }

@Serializable
enum class NextOrder(val label: String) {
    MINE("My own"), BEST("Best bets first"), READERS("Goodreads rating"), ADDED("Newest on the list"), SHORT("Shortest first"), LONG("Longest first"), YEAR("Newest books first"), TITLE("Title"), AUTHOR("Author"), SERIES("Series"), PRICE("Cheapest first")
}

/** The Read next page as it was left. */
@Serializable
data class NextView(val view: LibraryView = LibraryView(picked = emptyMap()), val why: Set<NextWhy> = emptySet(), val order: NextOrder = NextOrder.MINE, /** The filters at the side are open. */ val open: Boolean = true, /** Only books to buy that are sold without copy protection. */ val drmFree: Boolean = false) {
    val plain: Boolean get() = view.picked.isEmpty() && why.isEmpty() && !drmFree
}

/** A line of the list: what was written down, the book in the library if it's known, and what to expect of it. */
data class NextRow(val line: NextBook, val known: LibraryBook?, val bet: Bet?, val why: Set<NextWhy>, /** What's known about buying it, for one you don't have. */ val buy: Buying? = null) {
    /** The book to filter by. One that nobody knows yet still has a title. */
    val book: LibraryBook = known ?: LibraryBook("next-${line.at}", emptySet(), line.title, line.author)
}

data class NextPage(val rows: List<NextRow>, val facets: Map<Facet, List<FacetOption>>, val why: List<Pair<NextWhy, Int>>, /** How many you can buy without copy protection. */ val drmFree: Int = 0)

object NextList {
    /** The filters that say something about books you've yet to read. */
    val FACETS = listOf(Facet.COPY, Facet.FORM, Facet.STATUS, Facet.SERIES, Facet.LENGTH, Facet.GENRE, Facet.AUTHOR, Facet.PHONE, Facet.SHELF)

    /** [month] is the day a month ago, as 2026-12-29. */
    fun row(line: NextBook, known: LibraryBook?, bets: Bets, month: String, buy: Buying? = null): NextRow {
        val bet = known?.let(bets::of)
        return NextRow(line, known, bet, buildSet {
            if (known != null && bets.series(known).let { it != null && it >= 4 }) add(NextWhy.SERIES)
            if (known != null && bets.author(known).let { it != null && it >= 4 }) add(NextWhy.AUTHOR)
            if ((known?.average ?: 0.0) >= 4) add(NextWhy.READERS)
            if (line.note.isNotBlank()) add(NextWhy.NOTE)
            if (line.addedOn >= month) add(NextWhy.NEW)
        }, buy.takeIf { known?.have != true })
    }

    fun page(rows: List<NextRow>, v: NextView, query: String = "", phone: (LibraryBook) -> String? = { null }): NextPage {
        fun reasons(r: NextRow) = (v.why.isEmpty() || r.why.any { it in v.why }) && (!v.drmFree || r.buy?.drmFree == true)
        fun shown(l: List<NextRow>) = LibraryShelf.page(l.map { it.book }.distinctBy { it.id }, v.view, query, phone = phone)
        val inside = shown(rows).sections.flatMap { it.books }.map { it.id }.toSet()
        val found = rows.filter { it.book.id in inside }
        return NextPage(found.filter(::reasons).sortedWith(order(v.order)), shown(rows.filter(::reasons)).facets, NextWhy.entries.map { w -> w to found.count { w in it.why } }, found.count { it.buy?.drmFree == true })
    }

    /** What isn't known comes last. Sorting keeps your own order among the same. */
    private fun order(o: NextOrder): Comparator<NextRow> = when (o) {
        NextOrder.MINE -> Comparator { _, _ -> 0 }
        NextOrder.BEST -> compareByDescending { it.bet?.stars ?: 0.0 }
        NextOrder.READERS -> compareByDescending { it.book.average ?: 0.0 }
        NextOrder.ADDED -> compareByDescending { it.line.at }
        NextOrder.SHORT -> compareBy { it.book.pages ?: Int.MAX_VALUE }
        NextOrder.LONG -> compareByDescending { it.book.pages ?: 0 }
        NextOrder.YEAR -> compareByDescending { it.book.year.orEmpty() }
        NextOrder.TITLE -> compareBy { BookText.sortKey(it.book.title) }
        NextOrder.AUTHOR -> compareBy<NextRow> { it.book.author.isBlank() }.thenBy { BookText.surname(it.book.author) }.thenBy { BookText.sortKey(it.book.title) }
        NextOrder.PRICE -> compareBy { it.buy?.amount ?: Double.MAX_VALUE }
        NextOrder.SERIES -> compareBy<NextRow> { it.book.series == null }.thenBy { it.book.series?.let(BookText::series).orEmpty() }.thenBy { it.book.seriesPart?.toDoubleOrNull() ?: 0.0 }
    }
}
