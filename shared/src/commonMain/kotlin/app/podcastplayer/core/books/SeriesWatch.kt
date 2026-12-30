package app.podcastplayer.core.books

import kotlinx.serialization.Serializable

/** A series you're waiting for the next book of. */
@Serializable
data class WatchedSeries(val title: String, val author: String = "", val at: Long = 0, /** Its number in the catalogue, if it was chosen from there. */ val id: String? = null) {
    val key: String get() = BookText.series(title)
}

/** What the catalogue has of a watched series: one line per book, the ones that are announced too. */
@Serializable
data class SeriesFound(
    /** Null if the catalogue doesn't know the series. */
    val id: String? = null,
    val title: String = "",
    val books: List<SeriesBook> = emptyList(),
    /** Announced books by the same author that aren't in this series, or that nobody has put in it yet. */
    val also: List<SeriesBook> = emptyList(),
    /** When it was last asked. */
    val at: Long = 0,
)

/** A series you're waiting for, as it is today. */
data class WatchRow(
    val series: WatchedSeries,
    /** Out in the last twelve months and not yours. The next whole number comes before a story in between. */
    val out: List<SeriesBook> = emptyList(),
    /** Older ones after the last one you have, in order. */
    val missed: List<SeriesBook> = emptyList(),
    /** Announced, the first to come first. */
    val coming: List<SeriesBook> = emptyList(),
    /** The newest that's out. */
    val last: SeriesBook? = null,
    val also: List<SeriesBook> = emptyList(),
    /** Your newest book of the series, for its picture. */
    val mine: LibraryBook? = null,
    val asked: Boolean = false,
    /** The catalogue knows the series. */
    val known: Boolean = false,
) {
    /** What the row is about first. */
    val next: SeriesBook? get() = out.firstOrNull() ?: coming.firstOrNull()
}

object SeriesWatch {
    private const val OUT = "out"

    /** The ones with a new book first, then by the day the next one comes, then the ones without news. [today] is yyyy-MM-dd. */
    fun rows(watched: List<WatchedSeries>, found: Map<String, SeriesFound>, books: List<LibraryBook>, today: String): List<WatchRow> {
        val bySeries = books.filter { it.series != null }.groupBy { BookText.series(it.series!!) }
        return watched.map { w -> row(w, found[w.key], bySeries[w.key].orEmpty(), books, today) }
            .sortedWith(compareBy<WatchRow> { if (it.out.isNotEmpty()) 0 else if (it.coming.isNotEmpty()) 1 else 2 }.thenBy { it.next?.releasedOn.orEmpty() }.thenBy { BookText.sortKey(it.series.title) })
    }

    private fun row(w: WatchedSeries, f: SeriesFound?, series: List<LibraryBook>, books: List<LibraryBook>, today: String): WatchRow {
        val mine = series.filter { it.have || it.status != ReadStatus.UNREAD }
        val newest = mine.maxByOrNull { number(it.seriesPart) ?: -1.0 } ?: series.firstOrNull()
        if (f == null) return WatchRow(w, mine = newest)
        val surname = BookText.surname(w.author.ifBlank { f.books.firstOrNull()?.author.orEmpty() })
        // The catalogue and your library may not have a book in the same series, or with the same number.
        val others = books.filter { b -> (b.have || b.status != ReadStatus.UNREAD) && surname.isNotEmpty() && BookText.authors(b.author).any { BookText.surname(it) == surname } }
        fun same(b: SeriesBook, l: LibraryBook) = Series.same(l.seriesPart.takeIf { l in mine }, l.title, b.part, b.title)
        fun mine(b: SeriesBook) = mine.any { same(b, it) } || others.any { same(b, it) }
        val top = mine.mapNotNull { number(it.seriesPart) }.maxOrNull()
        val fresh = f.books.filter { b -> !Series.reissued(b.part, b.releasedOn, f.books.map { it.part to it.releasedOn }) }
        val yearAgo = (today.take(4).toInt() - 1).toString() + today.drop(4)
        val (coming, there) = fresh.partition { it.releasedOn > today }
        return WatchRow(
            w,
            out = there.filter { b -> b.releasedOn > yearAgo && !mine(b) }.sortedWith(compareBy<SeriesBook> { (number(it.part) ?: .5) % 1.0 != 0.0 }.thenByDescending { it.releasedOn }),
            missed = there.filter { b -> b.releasedOn <= yearAgo && top != null && (number(b.part) ?: 0.0) > top && !mine(b) }.sortedBy { number(it.part) },
            // A copy ordered ahead is still one to wait for.
            coming = coming.filter { b -> (mine + others).none { it.status != ReadStatus.UNREAD && same(b, it) } }.sortedBy { it.releasedOn },
            last = there.maxByOrNull { it.releasedOn },
            also = f.also.filter { b -> b.releasedOn > today && !mine(b) }.sortedBy { it.releasedOn }.take(3), mine = newest, asked = true, known = f.id != null,
        )
    }

    private fun number(part: String?): Double? = part?.trim()?.toDoubleOrNull()

    /** "Book 8, Home", or only the title. */
    fun name(b: SeriesBook): String = (b.part?.let { "Book $it, " } ?: "") + b.title

    /** The day a book comes. Some shops put a day far away when there's none yet. */
    fun day(b: SeriesBook, today: String): String = if (b.releasedOn.take(4).toInt() - today.take(4).toInt() > 4) "no day known yet" else Series.day(b.releasedOn)

    /** What a row says about the series, in one line. */
    fun label(r: WatchRow, today: String): String = when {
        !r.asked -> "Not looked up yet"
        r.out.isNotEmpty() -> name(r.out[0]) + ": out since ${Series.day(r.out[0].releasedOn)}" + if (r.out.size > 1) " · ${r.out.size - 1} more" else ""
        r.coming.isNotEmpty() -> name(r.coming[0]) + ": " + day(r.coming[0], today) + (days(r.coming[0].releasedOn, today)?.let { " ($it)" } ?: "")
        !r.known -> "The catalogue doesn't know this series. Only the author's new books are looked for."
        r.last != null -> "Nothing announced yet. The last one: ${name(r.last)}, ${Series.day(r.last.releasedOn)}"
        else -> "Nothing announced yet"
    }

    /** Older books you don't have, or null: "Older ones you don't have: Book 3, Home and 2 more" */
    fun missed(r: WatchRow): String? = r.missed.firstOrNull()?.let { "Older ones you don't have: ${name(it)}" + if (r.missed.size > 1) " and ${r.missed.size - 1} more" else "" }

    /** "in 12 days", "in 4 months" */
    private fun days(on: String, today: String): String? {
        // Days since a fixed one, with the year starting in March so that a leap day comes last.
        fun count(d: String): Int? = d.split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 }?.let { (y, m, day) ->
            val year = if (m <= 2) y - 1 else y
            365 * year + year / 4 - year / 100 + year / 400 + (153 * ((m + 9) % 12) + 2) / 5 + day
        }
        val n = (count(on) ?: return null) - (count(today) ?: return null)
        return when { n <= 0 -> null; n == 1 -> "tomorrow"; n < 60 -> "in $n days"; n < 365 * 2 -> "in ${(n + 15) / 30} months"; else -> null }
    }

    /**
     * What's new since [told]: a book that was announced, has another day, or is out. [told] is null
     * at the first look: what's known then is on the page already. Also gives what's told now.
     */
    fun news(r: WatchRow, told: Map<String, String>?, today: String): Pair<List<String>, Map<String, String>> {
        val texts = ArrayList<String>()
        val now = HashMap(told.orEmpty())
        // By number, not by the shop's own: that's another one for each edition.
        fun id(b: SeriesBook) = b.part ?: BookText.sortKey(b.title)
        for (b in r.coming) {
            val old = now.put(id(b), b.releasedOn)
            if (told == null || old == b.releasedOn || old == OUT) continue
            texts += if (old == null) "Announced: ${name(b)}, ${day(b, today)}" else "New day for ${name(b)}: ${day(b, today)}"
        }
        for (b in r.out) if (now.put(id(b), OUT) != OUT && told != null) texts += "Out now: ${name(b)}"
        return texts to now
    }

    /** Series you may want to wait for: read to the last one you know of, and rated highly, the latest first. */
    fun suggest(books: List<LibraryBook>, watched: List<WatchedSeries>): List<WatchedSeries> {
        val on = watched.map { it.key }.toSet()
        return books.filter { it.series != null }.groupBy { BookText.series(it.series!!) }.filterKeys { it !in on }.values.mapNotNull { l ->
            val read = l.filter { it.status == ReadStatus.READ }
            val stars = read.map { it.stars }.filter { it > 0 }
            if (read.size < 2 || stars.isEmpty() || stars.average() < 4.5) return@mapNotNull null
            val top = read.maxOf { number(it.seriesPart) ?: 0.0 }
            if (l.any { it.status == ReadStatus.UNREAD && (number(it.seriesPart) ?: 0.0) > top }) return@mapNotNull null
            of(read.maxBy { number(it.seriesPart) ?: 0.0 })!! to read.mapNotNull { it.finishedOn }.maxOrNull().orEmpty()
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** The series of [b], to wait for. */
    fun of(b: LibraryBook, at: Long = 0): WatchedSeries? = b.series?.takeIf { it.isNotBlank() }?.let { WatchedSeries(it, BookText.authors(b.author).firstOrNull().orEmpty(), at) }

    /** The list with [w] on it, or off it. */
    fun with(list: List<WatchedSeries>, w: WatchedSeries, on: Boolean): List<WatchedSeries> = if (!on) list.filter { it.key != w.key } else if (list.any { it.key == w.key }) list else list + w

    /** How well a series of the catalogue fits the name you have for it: 0 is not at all. "Thursday Murder Club" is "A Thursday Murder Club Mystery" there. */
    fun fits(name: String, catalogue: String): Int {
        if (BookText.series(name) == BookText.series(catalogue)) return 3
        fun words(s: String) = BookText.series(s).split(' ').filter { it !in SMALL }.toSet()
        val a = words(name); val b = words(catalogue)
        return if (a.isNotEmpty() && b.isNotEmpty() && (a.containsAll(b) || b.containsAll(a))) 2 else 0
    }

    private val SMALL = setOf("a", "the", "of", "and", "novel", "novels", "book", "books", "mystery", "mysteries", "chronicles", "series", "saga")
}
