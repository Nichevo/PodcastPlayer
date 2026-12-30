package app.podcastplayer.core.books

import kotlinx.serialization.Serializable

/** A book of a series, whether it's in the library or not. [releasedOn] is yyyy-MM-dd. */
@Serializable
data class SeriesBook(val asin: String, val title: String, val part: String? = null, val author: String = "", val releasedOn: String = "")

@Serializable
data class BookSeries(val id: String, val title: String, val books: List<SeriesBook> = emptyList())

/** "I have it on paper", ticked by hand on either device; the newer one counts. */
@Serializable
data class PaperMark(val on: Boolean, val at: Long)

/** What the Goodreads export says about a book. */
@Serializable
data class ReadNote(val read: Boolean = false, val year: String? = null, val edition: String? = null, val onPaper: Boolean = false, val owned: Boolean = false) {
    /** "Read 2021, Hardcover", as Goodreads has it. */
    val label: String get() = listOfNotNull(if (read) "Read" + (year?.let { " $it" } ?: "") else null, edition).joinToString(", ")
}

/** A book as the shop's catalogue lists it. */
@Serializable
data class ShopBook(
    val asin: String,
    val title: String = "",
    val part: String? = null,
    val author: String = "",
    val releasedOn: String = "",
    val language: String = "",
    val abridged: Boolean = false,
    /** "Saga, book 2", in an author's list, where the books aren't all of one series. */
    val inSeries: String? = null,
)

/** One line of a series: a book you have, or one you don't. */
data class SeriesRow(
    val part: String?,
    val title: String,
    /** In the library, if it is. */
    val book: Book? = null,
    val shop: SeriesBook? = null,
    /** An old book that's sold anew: its date says nothing. */
    val reissue: Boolean = false,
    /** "Saga, book 2", in an author's list. */
    val inSeries: String? = null,
) {
    /** What a paper mark or a note is kept under. */
    val key: String get() = book?.id ?: shop?.asin.orEmpty()
}

enum class SeriesNews { COMING, NEW }

data class SeriesView(val id: String, val title: String, val rows: List<SeriesRow>) {
    val have: List<SeriesRow> get() = rows.filter { it.book != null }
}

object Series {
    private val BRACKETS = Regex("""\s*[(\[][^()\[\]]*[)\]]\s*$""")
    private val DRAMA = Regex("""dramati[sz]ed adaptation|\(\d+ of \d+\)""", RegexOption.IGNORE_CASE)

    private fun key(title: String) = BookText.sortKey(title.replace(BRACKETS, "").ifBlank { title })
    private fun number(part: String?): Double? = part?.trim()?.toDoubleOrNull()

    /** One book, whatever each side calls it. */
    internal fun same(aPart: String?, aTitle: String, bPart: String?, bTitle: String): Boolean {
        val p = number(aPart)
        val q = number(bPart)
        if (p != null && q != null && p != q) return false
        val a = key(aTitle)
        val b = key(bTitle)
        // "Second Tale" and "Second Tale: Saga Book 2" are one book when they're both number 2.
        return a == b || (p != null && p == q && (a.startsWith("$b ") || b.startsWith("$a ") || close(a, b)))
    }

    /** "Ann's Code of Honor" and "Ann Code of Honour": most words the same. Only asked about books with the same number. */
    private fun close(a: String, b: String): Boolean {
        val x = a.split(' ').map { it.trimEnd('s') }.toSet()
        val y = b.split(' ').map { it.trimEnd('s') }.toSet()
        return (x intersect y).size >= 2 && (x intersect y).size * 10 >= (x union y).size * 6
    }

    /**
     * What a shop's list of a series comes down to: one line per book. The shop lists every
     * edition, translation and dramatisation, sets of several books, and books it doesn't sell.
     * Of the editions of one book, one that's in [mine] stays, else the first.
     */
    fun tidy(all: List<ShopBook>, language: String, mine: Set<String> = emptySet()): List<SeriesBook> {
        val out = ArrayList<SeriesBook>()
        for (b in all.sortedWith(compareBy({ it.asin !in mine }, { it.releasedOn }))) {
            if (b.title.isBlank() || b.abridged || DRAMA.containsMatchIn(b.title)) continue
            if (language.isNotEmpty() && b.language.isNotEmpty() && b.language != language) continue
            // A set: "1-3".
            if (!b.part.isNullOrBlank() && number(b.part) == null) continue
            // 2200 is the shop's way of saying it has no such audiobook.
            if (b.releasedOn.isEmpty() || b.releasedOn >= "2100") continue
            if (out.any { same(it.part, it.title, b.part, b.title) }) continue
            out += SeriesBook(b.asin, b.title.trim(), b.part?.trim()?.ifEmpty { null }, b.author, b.releasedOn)
        }
        return out
    }

    /** The series with your books put in their places. A book of yours the shop doesn't list is there too. */
    fun view(s: BookSeries, library: List<Book>): SeriesView {
        val mine = library.filter { b -> b.series != null && key(b.series) == key(s.title) || s.books.any { it.asin == b.asin } }.toMutableList()
        val rows = s.books.map { e ->
            val b = mine.firstOrNull { it.asin == e.asin } ?: mine.firstOrNull { same(it.seriesPart, it.title, e.part, e.title) }
            if (b != null) mine.removeAll { it.id == b.id || same(it.seriesPart, it.title, e.part, e.title) }
            SeriesRow(e.part, b?.title ?: e.title, b, e)
        } + mine.map { SeriesRow(it.seriesPart, it.title, it) }
        return SeriesView(s.id, s.title, rows.map { if (reissued(it, rows)) it.copy(reissue = true) else it }.sortedWith(compareBy({ number(it.part) ?: Double.MAX_VALUE }, { it.shop?.releasedOn ?: "" }, { key(it.title) })))
    }

    /**
     * Everything by an author: the shop's list, one line per book, with yours put in it, newest
     * first. [mine] are the books of yours by that author.
     */
    fun byAuthor(shop: List<ShopBook>, language: String, mine: List<Book>): List<SeriesRow> {
        val named = shop.associate { it.asin to it.inSeries }
        val left = mine.toMutableList()
        // Without the numbers: one book can be 7 of a saga and 4 of a part of it.
        val rows = tidy(shop.map { it.copy(part = null) }, language, mine.mapNotNull { it.asin }.toSet()).map { e ->
            val b = left.firstOrNull { it.asin == e.asin } ?: left.firstOrNull { key(it.title) == key(e.title) }
            if (b != null) left.removeAll { it.id == b.id || it.asin == e.asin || key(it.title) == key(e.title) }
            SeriesRow(null, b?.title ?: e.title, b, e, inSeries = b?.seriesLabel ?: named[e.asin])
        } + left.map { SeriesRow(null, it.title, it, inSeries = it.seriesLabel) }
        return rows.sortedWith(compareByDescending<SeriesRow> { it.shop?.releasedOn ?: it.book?.year.orEmpty() }.thenBy { key(it.title) })
    }

    /** Old books sold anew: book 3 can't be new when book 7 has been out for longer. A new "2.5" can. */
    private fun reissued(r: SeriesRow, rows: List<SeriesRow>): Boolean = reissued(r.part, r.shop?.releasedOn ?: return false, rows.mapNotNull { o -> o.shop?.let { o.part to it.releasedOn } })

    /** [all] are the numbers and days of the whole series. */
    internal fun reissued(part: String?, on: String, all: List<Pair<String?, String>>): Boolean {
        val n = number(part)?.takeIf { it >= 1 && it % 1.0 == 0.0 } ?: return false
        return all.any { (p, day) -> (number(p) ?: 0.0) > n && day < on }
    }

    /** Coming, or out in the last twelve months, and not in the library. [today] is yyyy-MM-dd. */
    fun news(r: SeriesRow, today: String): SeriesNews? {
        val on = r.shop?.releasedOn ?: return null
        if (r.book != null || r.reissue) return null
        val yearAgo = (today.take(4).toInt() - 1).toString() + today.drop(4)
        return if (on > today) SeriesNews.COMING else if (on > yearAgo) SeriesNews.NEW else null
    }

    /** Every series, the ones with something new first. */
    fun views(series: List<BookSeries>, library: List<Book>, notes: Map<String, ReadNote>, today: String): List<SeriesView> =
        series.map { view(it, library) }.filter { it.have.isNotEmpty() }
            .sortedWith(compareBy<SeriesView> { v -> v.rows.none { isNews(it, notes, today) } }.thenBy { BookText.sortKey(it.title) })

    /** Something new you haven't read in another edition either. */
    fun isNews(r: SeriesRow, notes: Map<String, ReadNote>, today: String): Boolean = news(r, today) != null && notes[r.key]?.read != true

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "14 Mar 2027" from 2027-03-14. */
    fun day(on: String): String = on.split('-').let { d ->
        val month = d.getOrNull(1)?.toIntOrNull()?.let { MONTHS.getOrNull(it - 1) }
        val day = d.getOrNull(2)?.take(2)?.toIntOrNull()
        if (month == null || day == null) on else "$day $month ${d[0]}"
    }

    /** The line under a book of a series. */
    fun label(r: SeriesRow, states: Map<String, BookState>, paper: Map<String, PaperMark>, notes: Map<String, ReadNote>, today: String): String {
        val finished = r.book != null && states[r.book.id]?.status == BookStatus.FINISHED
        val first = when {
            r.book != null -> (states[r.book.id]?.status ?: BookStatus.NOT_STARTED).label
            news(r, today) == SeriesNews.COMING -> "Coming ${day(r.shop!!.releasedOn)}"
            news(r, today) == SeriesNews.NEW -> "New, out ${day(r.shop!!.releasedOn)}"
            else -> "Not in your library"
        }
        val note = notes[r.key]?.takeIf { it.read && !finished }?.let { "Goodreads: ${it.label}" }
        return listOfNotNull(first, note, if (onPaper(r.key, paper, notes)) "On paper" else null).joinToString(" · ")
    }

    fun matches(v: SeriesView, query: String): Boolean {
        val text = BookText.plain(v.title + " " + v.rows.joinToString(" ") { "${it.title} ${it.book?.author ?: it.shop?.author.orEmpty()}" })
        return BookText.plain(query).split(' ').all { it in text }
    }

    /** "5 of 6 books, 3 finished" */
    fun summary(v: SeriesView, states: Map<String, BookState>): String {
        val done = v.have.count { states[it.book!!.id]?.status == BookStatus.FINISHED }
        return "${v.have.size} of ${v.rows.size} ${if (v.rows.size == 1) "book" else "books"}" + if (done > 0) ", $done finished" else ""
    }

    /** The lines of a long series worth showing at first: your books and what's new. */
    fun short(v: SeriesView, notes: Map<String, ReadNote>, today: String, whole: Boolean): List<SeriesRow> {
        val few = v.rows.filter { it.book != null || isNews(it, notes, today) }
        return if (whole || v.rows.size <= 8 || v.rows.size - few.size <= 3) v.rows else few
    }

    /** On paper: what you ticked, else what Goodreads says you own. An edition you only logged as read isn't proof. */
    fun onPaper(key: String, paper: Map<String, PaperMark>, notes: Map<String, ReadNote>): Boolean =
        paper[key]?.on ?: notes[key]?.let { it.owned && it.onPaper } ?: false
}
