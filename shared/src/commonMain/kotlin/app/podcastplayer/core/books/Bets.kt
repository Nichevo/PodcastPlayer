package app.podcastplayer.core.books

import kotlin.math.roundToInt

/** Why a book is a good bet for you, or what to know first. */
data class BetReason(val text: String, val good: Boolean)

/** [stars] is how many you'd likely give it, from what you gave its series and author. */
data class Bet(val reasons: List<BetReason>, val stars: Double)

/** Judges books you haven't read by your own stars for the ones you have. */
class Bets(books: List<LibraryBook>) {
    private val read = books.filter { it.status == ReadStatus.READ }
    private val bySeries = read.filter { it.series != null }.groupBy { BookText.series(it.series!!) }
    private val nowReading = books.filter { it.status == ReadStatus.READING && it.series != null }.groupBy { BookText.series(it.series!!) }
    private val byAuthor = read.flatMap { b -> BookText.authors(b.author).map { name(it) to b } }.filter { it.first.isNotEmpty() }.groupBy({ it.first }, { it.second })
    /** What you give a book on average: where a guess starts. */
    private val usual = read.filter { it.stars > 0 }.let { l -> if (l.size < 5) 3.5 else l.sumOf { it.stars }.toDouble() / l.size }

    private fun name(author: String) = BookText.plain(author).split(' ').sorted().joinToString(" ")
    private fun List<LibraryBook>.rated() = filter { it.stars > 0 }
    private fun List<LibraryBook>.average() = sumOf { it.stars }.toDouble() / size
    private fun show(d: Double): String = (d * 10).roundToInt().let { if (it % 10 == 0) "${it / 10}" else "${it / 10}.${it % 10}" } + "★"
    private fun number(b: LibraryBook): Double? = b.seriesPart?.toDoubleOrNull()

    private fun all(n: Int) = if (n == 2) "both books" else "all $n"

    /** What you gave the other books in its series on average; null if you gave none any stars. */
    fun series(b: LibraryBook): Double? = b.series?.let { bySeries[BookText.series(it)] }?.filter { it.id != b.id }?.rated()?.ifEmpty { null }?.average()
    /** The same for its author. */
    fun author(b: LibraryBook): Double? = BookText.authors(b.author).take(2).firstNotNullOfOrNull { a -> byAuthor[name(a)]?.filter { it.id != b.id }?.rated()?.ifEmpty { null }?.average() }

    fun of(b: LibraryBook): Bet {
        val good = ArrayList<BetReason>()
        val first = ArrayList<BetReason>()
        // Few stars say little: they pull the guess less than many.
        var sum = usual * 2
        var weight = 2.0
        var more = 0.0

        val series = b.series?.let { bySeries[BookText.series(it)] }.orEmpty().filter { it.id != b.id }
        val mine = number(b)
        val rated = series.rated()
        if (b.series != null) {
            if (rated.isNotEmpty()) {
                val a = rated.average()
                sum += a * rated.size * 2; weight += rated.size * 2
                val r = when {
                    a == 5.0 && rated.size == 1 -> "You gave ${rated[0].title} in this series 5★"
                    a == 5.0 -> "You gave ${all(rated.size)} you've read in this series 5★"
                    rated.size == 1 -> "You gave ${rated[0].title} in this series ${show(a)}"
                    else -> "You gave this series ${show(a)} over ${rated.size} books"
                }
                if (a >= 4) good += BetReason(r, true) else if (a < 3) first += BetReason(r, false)
            } else if (series.isNotEmpty()) good += BetReason(if (series.size == 1) "You've read ${series[0].title} in this series" else "You've read ${series.size} in this series", true)
            val parts = series.mapNotNull(::number).toSet()
            if (mine != null && mine % 1.0 == 0.0 && mine > 1) {
                if (mine - 1 in parts) { if (rated.isEmpty() || rated.average() >= 3) good += BetReason("It's the next one for you", true); more += .4 }
                else if (nowReading[BookText.series(b.series)].orEmpty().any { number(it) == mine - 1 }) { good += BetReason("It follows the one you're reading", true); more += .4 }
                else if (parts.none { it >= mine }) { first += BetReason(if (series.isEmpty()) "Book ${mine.toInt()} of a series you haven't started" else "You haven't read book ${mine.toInt() - 1} yet", false); more -= .6 }
            }
        }

        val inSeries = series.map { it.id }.toSet()
        for (author in BookText.authors(b.author).take(2)) {
            val all = byAuthor[name(author)].orEmpty().filter { it.id != b.id }.rated()
            // The stars for this very series were counted already.
            val other = all.filter { it.id !in inSeries }
            if (other.isEmpty()) continue
            val a = all.average()
            sum += other.average() * other.size; weight += other.size
            val r = when {
                other.size == 1 && all.size == 1 -> "You gave $author's ${other[0].title} ${show(a)}"
                a == 5.0 -> "You gave ${all(all.size)} you've read by $author 5★"
                a >= 4.5 -> "You usually give $author 5★ (${show(a)} over ${all.size} books)"
                else -> "You give $author ${show(a)} on average (${all.size} books)"
            }
            if (a >= 4) good += BetReason(r, true) else if (a < 3 && all.size >= 2) first += BetReason(r, false)
            break
        }
        b.average?.takeIf { it > 0 }?.let {
            sum += it; weight += 1
            if (it >= 4.3 && good.isEmpty()) good += BetReason("Goodreads readers give it ${show(it)}", true)
        }
        return Bet(good + first, (sum / weight + more).coerceIn(1.0, 5.5))
    }

    /** Unread books that your own stars speak for and that aren't on the list yet, the best first. One of each series. */
    fun others(books: List<LibraryBook>, on: Set<String>): List<Pair<LibraryBook, Bet>> =
        books.filter { it.status == ReadStatus.UNREAD && it.id !in on && it.author.isNotBlank() }.map { it to of(it) }
            .filter { (_, bet) -> bet.stars >= 4.2 && bet.reasons.any { it.good && it.text.startsWith("You ") } && bet.reasons.all { it.good } }
            .sortedWith(compareByDescending<Pair<LibraryBook, Bet>> { it.second.stars }.thenByDescending { it.first.have }.thenBy { it.first.seriesPart?.toDoubleOrNull() ?: 0.0 })
            .distinctBy { (b, _) -> b.series?.let(BookText::series) ?: b.id }
}
