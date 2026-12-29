package app.podcastplayer.core.books

import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlinx.serialization.Serializable

/** The ways you can have a book. */
@Serializable
enum class BookForm(val label: String) { EPUB("EPUB"), PDF("PDF"), KINDLE("Kindle"), AUDIO("Audiobook"), PAPER("Paper") }

@Serializable
enum class ReadStatus(val label: String) { UNREAD("Not read"), READING("Reading"), READ("Read") }

/** An ebook file in one of the book folders, as it describes itself. */
@Serializable
data class Ebook(
    /** 16 hex digits; stays the same when the file is moved. */
    val id: String,
    val form: BookForm,
    val title: String,
    val author: String = "",
    val series: String? = null,
    val seriesPart: String? = null,
    val year: String? = null,
    val language: String? = null,
    val isbn: String? = null,
    val asin: String? = null,
    val about: String? = null,
    val genres: List<String> = emptyList(),
    val pages: Int? = null,
    /** Copy-protected: only the shop's own apps and readers open it. */
    val locked: Boolean = false,
    val bytes: Long = 0,
    val addedAt: Long = 0,
)

/** A book from a list you loaded: Kindle purchases, or what's on the shelf. */
@Serializable
data class ListedBook(
    val title: String,
    val author: String = "",
    val form: BookForm,
    val isbn: String? = null,
    val asin: String? = null,
    /** yyyy-MM-dd, if the list says. */
    val gotOn: String? = null,
    /** The name of its cover among Amazon's pictures. */
    val picture: String? = null,
)

/** One time you read a book. Days are yyyy-MM-dd; either can be unknown. */
@Serializable
data class Reading(val startedOn: String? = null, val finishedOn: String? = null)

/** What you said about a book yourself. It goes before what Goodreads and the audiobook say. */
@Serializable
data class BookNotes(
    /** Copies ticked by hand, or said not to be there. */
    val forms: Map<BookForm, Boolean> = emptyMap(),
    val status: ReadStatus? = null,
    val statusAt: Long = 0,
    /** Your own list of readings; null while it's only what the others say. */
    val reads: List<Reading>? = null,
    /** The day [reads] was last changed. What the others say about later days still counts. */
    val readsOn: String = "",
    /** 1 to 5, or 0 for none after all. */
    val stars: Int? = null,
    val review: String? = null,
    /** Facts put right by hand. Empty text and 0 mean "none", whatever the others say. */
    val series: String? = null,
    val part: String? = null,
    val year: String? = null,
    val pages: Int? = null,
)

/** What a book is called, where its file or list has it wrong or leaves it out. */
@Serializable
data class BookName(val title: String, val author: String)

/** A book you want to read, whether you have it or still have to buy it. */
@Serializable
data class NextBook(
    /** When it was put on the list; names it. */
    val at: Long,
    val title: String,
    val author: String = "",
    val later: Boolean = false,
    val isbn: String? = null,
    val link: String? = null,
    val note: String = "",
    /** The day it was put on the list. A reading that ends after it takes the book off. */
    val addedOn: String = "",
    /** You had read it before: only a new reading takes it off. */
    val again: Boolean = false,
    /** Taken off by hand. */
    val off: Boolean = false,
)

/** One book, in every form you have it. */
data class LibraryBook(
    val id: String,
    /** The names of everything that was joined in this book. What you say about any of them is said about it. */
    val keys: Set<String>,
    val title: String,
    val author: String,
    val series: String? = null,
    val seriesPart: String? = null,
    val year: String? = null,
    val pages: Int? = null,
    val genres: List<String> = emptyList(),
    val shelves: List<String> = emptyList(),
    val about: String? = null,
    val isbn: String? = null,
    val asin: String? = null,
    val forms: Set<BookForm> = emptySet(),
    val ebooks: List<Ebook> = emptyList(),
    val audio: List<Book> = emptyList(),
    val goodreads: GoodreadsBook? = null,
    val status: ReadStatus = ReadStatus.UNREAD,
    /** Oldest first; those without a day come first. */
    val reads: List<Reading> = emptyList(),
    val timesRead: Int = 0,
    val stars: Int = 0,
    val average: Double? = null,
    val review: String? = null,
    /** The newest of its files, or the day it was bought or put on Goodreads. */
    val addedOn: String? = null,
    /** On your Goodreads "to read" shelf. */
    val wanted: Boolean = false,
    /** NEXT, STARTED or ALONE (see [LibraryShelf]). */
    val place: Set<String> = emptySet(),
    /** The number of its cover in Open Library, if it was found there. */
    val cover: Long? = null,
    /** Its cover among Amazon's pictures, from your Kindle page. */
    val kindlePicture: String? = null,
    /** The cover of its audiobook, if there's no other. */
    val audioPicture: String? = null,
    /** The catalogue filled something in that nobody else knew. */
    val filledIn: Boolean = false,
) {
    val have: Boolean get() = forms.isNotEmpty()
    val seriesLabel: String? get() = series?.let { s -> seriesPart?.let { "$s, book $it" } ?: s }
    val startedOn: String? get() = reads.lastOrNull()?.startedOn
    val finishedOn: String? get() = reads.mapNotNull { it.finishedOn }.maxOrNull()

    /** It can be opened here: a file that isn't locked. */
    val opens: Ebook? get() = ebooks.filter { !it.locked }.minByOrNull { it.form }
    /** The file that can be read in the app, on the PC and the phone. */
    val readable: Ebook? get() = opens?.takeIf { it.form == BookForm.EPUB || it.form == BookForm.PDF }
}

/** Two books that may be one. The keys name the question, so the answer is remembered. */
data class SameBook(val a: LibraryBook, val b: LibraryBook, val question: String)

data class LibraryResult(val books: List<LibraryBook>, val asks: List<SameBook>, /** Which book each of the wanted ones is, by [NextBook.at]. */ val next: Map<Long, LibraryBook>)

/** Everything the library is made of. */
data class LibrarySources(
    val ebooks: List<Ebook> = emptyList(),
    val audio: List<Book> = emptyList(),
    val listed: List<ListedBook> = emptyList(),
    val goodreads: List<GoodreadsBook> = emptyList(),
    val next: List<NextBook> = emptyList(),
    val states: Map<String, BookState> = emptyMap(),
    /** Audiobooks you ticked as being on paper too. */
    val onPaper: Set<String> = emptySet(),
    /** The first day each audiobook was listened to, by [Book.id]. */
    val firstHeard: Map<String, String> = emptyMap(),
    val notes: Map<String, BookNotes> = emptyMap(),
    /** Answers to "is this the same book?", by [SameBook.question]. */
    val same: Map<String, Boolean> = emptyMap(),
    /** What the catalogue said, by [BookLibrary.key]. It only fills holes. */
    val details: Map<String, FoundBookDetails> = emptyMap(),
    /** Titles and authors put right by hand, by the key they had. */
    val named: Map<String, BookName> = emptyMap(),
    val zone: ZoneOffsets = ZoneOffsets.UTC,
)

/** Joins the files, the lists and Goodreads into one line per book. */
object BookLibrary {
    private enum class From { EBOOK, AUDIO, LIST, GOODREADS, NEXT }

    private class Item(
        val from: From, val title: String, val author: String, val subtitle: String?, val series: String?, val part: String?, val isbn: String?, val asin: String?,
        val ebook: Ebook? = null, val book: Book? = null, val listed: ListedBook? = null, val read: GoodreadsBook? = null, val next: NextBook? = null,
        /** What it was called before its name was put right: notes may be kept under that. */
        val oldKey: String? = null, val renamed: Boolean = false,
        /** The title without the series and praise a shop puts after it. The key stays with the whole one. */
        shown: String = title,
    ) {
        val t = Goodreads.Title(shown)
        val sub = subtitle?.let(BookText::sortKey).orEmpty()
        val names = BookText.authors(author).map(BookText::surname).filter { it.isNotEmpty() }.toSet()
        val key = key(title, author)
        val keys = setOfNotNull(key, oldKey)
        /** "A Novel" says nothing about which book it is. */
        val rest = t.rest.takeIf { it !in PLAIN_SUBTITLES }.orEmpty()
    }

    private val PLAIN_SUBTITLES = setOf("novel", "memoir", "thriller", "novella", "mystery", "romance", "true story", "fantasy novel", "science fiction novel")
    private val NUMBERED = Regex("""^(book|volume|vol|part|episode)\b|^\d""")

    /** What a title by an author is kept under. */
    fun key(title: String, author: String): String =
        PcFiles.key("title", Goodreads.Title(title).full + "|" + BookText.authors(author).firstOrNull()?.let(BookText::surname).orEmpty())

    fun question(a: String, b: String): String = if (a < b) "$a $b" else "$b $a"

    private fun part(s: String?): Double? = s?.trim()?.toDoubleOrNull()

    /** 2 the same book, 1 maybe, 0 another. */
    private fun alike(a: Item, b: Item, oneRest: Boolean): Int {
        if (a.isbn != null && a.isbn == b.isbn || a.asin != null && a.asin == b.asin) return 2
        val p = part(a.part)
        val q = part(b.part)
        if (p != null && q != null && p != q && a.series != null && b.series != null && BookText.series(a.series) == BookText.series(b.series)) return 0
        if (a.names.isEmpty() || b.names.isEmpty()) return if (a.t.full == b.t.full) 1 else 0
        if (a.names.none { it in b.names }) return 0
        val fit = maxOf(Goodreads.fit(a.t, a.sub, b.t), Goodreads.fit(b.t, b.sub, a.t))
        if (fit != 1) return if (fit >= 2) 2 else 0
        // "Hail Mary" and "Hail Mary: A Story of Space": one book, unless the author has another that starts the same.
        val rest = a.rest.ifEmpty { b.rest }
        return if (rest.isEmpty() || oneRest && !NUMBERED.containsMatchIn(rest)) 2 else 1
    }

    /** With the name you gave it, or the author the catalogue has for a book that came without one. */
    private fun named(i: Item, s: LibrarySources): Item {
        val name = s.named[i.key] ?: s.details[i.key]?.author?.takeIf { it.isNotBlank() && i.author.isBlank() }?.let { BookName(i.title, it) }
        val shop = if (i.series == null) ShopTitle.of(i.title) else null
        if (name == null && (shop == null || shop.title == i.title && shop.series == null)) return i
        return Item(
            i.from, name?.title ?: i.title, name?.author ?: i.author, i.subtitle, i.series ?: shop?.series, if (i.series == null) shop?.part else i.part, i.isbn, i.asin,
            i.ebook, i.book, i.listed, i.read, i.next, i.key.takeIf { name != null }, i.key in s.named, name?.title ?: shop?.title ?: i.title,
        )
    }

    fun build(s: LibrarySources): LibraryResult {
        val items = ( s.ebooks.sortedBy { it.form }.map { Item(From.EBOOK, it.title, it.author, null, it.series, it.seriesPart, it.isbn, it.asin, ebook = it) } +
            s.audio.map { Item(From.AUDIO, it.title, it.author, it.subtitle, it.series, it.seriesPart, null, it.asin, book = it) } +
            s.listed.map { Item(From.LIST, it.title, it.author, null, null, null, it.isbn, it.asin, listed = it) } +
            s.goodreads.map { g -> Item(From.GOODREADS, g.title, g.authors.joinToString(", "), null, g.inSeries?.first, g.inSeries?.second, g.isbn, null, read = g) } +
            s.next.map { Item(From.NEXT, it.title, it.author, null, null, null, it.isbn, it.link?.let { l -> BookLink.parse(l).asin }, next = it) }).map { named(it, s) }

        // Joined books point at the first of them.
        val head = IntArray(items.size) { it }
        fun find(i: Int): Int { var x = i; while (head[x] != x) { head[x] = head[head[x]]; x = head[x] }; return x }
        val apart = s.same.filterValues { !it }.keys
        val members = Array(items.size) { mutableListOf(it) }
        fun join(i: Int, j: Int, sure: Boolean) {
            val a = minOf(find(i), find(j))
            val b = maxOf(find(i), find(j))
            if (a == b) return
            // "Not the same" holds for everything the two were joined with.
            if (!sure && apart.isNotEmpty() && members[a].any { x -> members[b].any { y -> items[x].keys.any { p -> items[y].keys.any { q -> question(p, q) in apart } } } }) return
            head[b] = a
            members[a].addAll(members[b])
        }

        items.indices.groupBy { items[it].key }.values.forEach { same -> same.drop(1).forEach { join(same[0], it, true) } }
        val byKey = HashMap<String, Int>().also { m -> items.indices.forEach { i -> items[i].keys.forEach { m.getOrPut(it) { i } } } }
        s.same.filterValues { it }.keys.forEach { q -> q.split(' ').mapNotNull(byKey::get).let { if (it.size == 2) join(it[0], it[1], true) } }

        items.indices.filter { items[it].isbn != null }.groupBy { items[it].isbn }.values.forEach { same -> same.drop(1).forEach { join(same[0], it, false) } }
        val maybe = LinkedHashMap<String, Pair<Int, Int>>()
        val tried = HashSet<Long>()
        fun compare(i: Int, j: Int, oneRest: Boolean) {
            if (!tried.add(minOf(i, j).toLong() shl 32 or maxOf(i, j).toLong())) return
            when (alike(items[i], items[j], oneRest)) {
                2 -> join(i, j, false)
                1 -> if (items[i].from != From.GOODREADS || items[j].from != From.GOODREADS) maybe.getOrPut(question(items[i].key, items[j].key)) { i to j }
            }
        }
        // Only books that share an author's name are held against each other.
        val byName = HashMap<String, MutableList<Int>>()
        items.forEachIndexed { i, it -> it.names.forEach { n -> byName.getOrPut(n) { ArrayList() }.add(i) } }
        for (list in byName.values) {
            // The first of each name will do: the others are joined with it already.
            val some = list.distinctBy { listOf(items[it].key, items[it].isbn, items[it].series, items[it].part, items[it].sub) }
            val rests = some.groupBy { items[it].t.main }.mapValues { (_, same) -> same.map { items[it].rest }.filter { it.isNotEmpty() }.distinct().size }
            for (x in some.indices) for (y in x + 1 until some.size) compare(some[x], some[y], (rests[items[some[x]].t.main] ?: 0) <= 1)
        }
        val byTitle = items.indices.groupBy { items[it].t.full }
        items.indices.filter { items[it].names.isEmpty() }.forEach { i -> byTitle[items[i].t.full].orEmpty().filter { it != i }.forEach { compare(i, it, false) } }

        val groups = items.indices.groupBy(::find)
        val made = groups.mapValues { (_, all) -> make(all.map { items[it] }, s) }
        val placed = places(made.values.toList())
        val byHead = made.mapValues { (_, b) -> placed.getValue(b.id) }
        val asks = maybe.filterKeys { it !in s.same }.mapNotNull { (q, pair) ->
            val a = byHead.getValue(find(pair.first))
            val b = byHead.getValue(find(pair.second))
            if (a.id == b.id) null else SameBook(a, b, q)
        }.distinctBy { question(it.a.id, it.b.id) }
        val next = HashMap<Long, LibraryBook>()
        items.forEachIndexed { i, it -> it.next?.let { n -> next[n.at] = byHead.getValue(find(i)) } }
        // A book that's only on the "read next" list isn't in the library, until you have it or read it.
        val shown = groups.filter { (h, all) -> all.any { items[it].from != From.NEXT } || byHead.getValue(h).let { it.have || it.status != ReadStatus.UNREAD } }.keys.map(byHead::getValue)
        return LibraryResult(shown, asks, next)
    }

    private fun day(goodreads: String?): String? = goodreads?.replace('/', '-')?.takeIf { DAY.matches(it) }
    val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

    private fun make(items: List<Item>, s: LibrarySources): LibraryBook {
        val keys = items.flatMap { it.keys }.toSet()
        val notes = keys.mapNotNull { s.notes[it] }.fold(BookNotes()) { a, b -> merge(a, b) }
        val ebooks = items.mapNotNull { it.ebook }
        val audio = items.mapNotNull { it.book }
        val listed = items.mapNotNull { it.listed }
        val reads = items.mapNotNull { it.read }
        val goodreads = reads.maxWithOrNull(compareBy({ it.shelf == "read" }, { it.dateRead ?: "" }))
        val state = audio.mapNotNull { s.states[it.id] }.maxByOrNull { it.updatedAt }

        val forms = (ebooks.map { it.form } + audio.map { BookForm.AUDIO } + listed.map { it.form } +
            (if (audio.any { it.id in s.onPaper } || reads.any { it.owned > 0 && it.onPaper }) listOf(BookForm.PAPER) else emptyList())).toMutableSet()
        // Files are there whatever was said; the rest is taken on your word.
        notes.forms.forEach { (f, on) -> if (on) forms += f else if (ebooks.none { it.form == f } && (f != BookForm.AUDIO || audio.isEmpty())) forms -= f }

        val heard = when (state?.status) { BookStatus.FINISHED -> ReadStatus.READ; BookStatus.PLAYING -> ReadStatus.READING; else -> null }
        val shelf = when { reads.any { it.shelf == "currently-reading" } -> ReadStatus.READING; reads.any { it.shelf == "read" } -> ReadStatus.READ; else -> null }
        val said = notes.status.takeIf { heard == null || state == null || notes.statusAt >= state.updatedAt }
        val status = said ?: heard ?: shelf ?: ReadStatus.UNREAD

        // Every reading the others know of, but not one that's already there under a day a little off.
        val known = ArrayList<Reading>()
        fun add(r: Reading) { if (known.none { it.finishedOn != null && r.finishedOn != null && near(it.finishedOn, r.finishedOn) || it == r }) known += r }
        notes.reads?.forEach { known += it }
        val since = if (notes.reads == null) "" else notes.readsOn
        audio.forEach { b ->
            val st = s.states[b.id] ?: return@forEach
            val end = st.finishedAt?.takeIf { st.status == BookStatus.FINISHED }?.let { s.day(it) }
            val start = s.firstHeard[b.id]
            if (end != null && end > since) add(Reading(start?.takeIf { it <= end }, end))
            else if (st.status == BookStatus.PLAYING && start != null && notes.reads == null) add(Reading(start, null))
        }
        reads.filter { it.shelf == "read" }.forEach { r -> day(r.dateRead)?.takeIf { it > since }?.let { add(Reading(null, it)) } }
        val sorted = known.sortedWith(compareBy({ it.finishedOn == null && it.startedOn != null }, { it.finishedOn ?: it.startedOn ?: "" }))
        val done = sorted.count { it.finishedOn != null || it.startedOn == null }
        val stars = notes.stars ?: reads.maxOf0 { it.stars }

        fun <T> pick(f: (Item) -> T?): T? = items.firstNotNullOfOrNull(f)
        val more = keys.firstNotNullOfOrNull { s.details[it] }
        val inTheirs: Pair<String, String?>? = pick { i -> (i.ebook?.let { e -> e.series?.let { it to e.seriesPart } } ?: i.book?.let { b -> b.series?.let { it to b.seriesPart } } ?: i.read?.inSeries) }
            ?: pick { i -> i.series?.let { it to i.part } }
        val inSeries = when (notes.series) { null -> inTheirs ?: more?.series?.let { it to more.part }; "" -> null; else -> notes.series to notes.part?.ifEmpty { null } }
        val year = pick { it.read?.firstYear } ?: pick { it.read?.year } ?: pick { it.ebook?.year ?: it.book?.year }
        val pages = pick { it.read?.pages } ?: pick { it.ebook?.pages }
        val genres = ebooks.flatMap { it.genres }.distinctBy(BookText::plain)
        val about = pick { it.ebook?.about } ?: pick { it.book?.about }
        val first = items.firstOrNull { it.renamed } ?: items.first()
        val added = (ebooks.map { it.addedAt } + audio.map { it.addedAt }).filter { it > 0 }.maxOrNull()?.let { s.day(it) }
        return LibraryBook(
            id = first.key, keys = keys,
            title = if (first.renamed) first.title else first.read?.bareTitle ?: ShopTitle.of(first.title).title,
            author = (listOf(first) + items).firstOrNull { it.author.isNotBlank() }?.let { i -> BookText.authors(i.author).take(3).joinToString(", ") }.orEmpty(),
            series = inSeries?.first, seriesPart = inSeries?.second,
            year = (notes.year ?: year ?: more?.year)?.ifEmpty { null },
            pages = (notes.pages ?: pages ?: more?.pages)?.takeIf { it > 0 },
            genres = genres.ifEmpty { more?.genres.orEmpty() },
            shelves = reads.flatMap { it.shelves }.distinct(),
            // The catalogue's readers write **bold** and __underlined__.
            about = (about ?: more?.about)?.replace(Regex("""\*{2,3}|__"""), ""),
            isbn = pick { it.isbn }, asin = pick { it.asin },
            forms = forms, ebooks = ebooks, audio = audio, goodreads = goodreads, status = status, reads = sorted,
            timesRead = if (status == ReadStatus.UNREAD) 0 else maxOf(done, reads.maxOf0 { it.timesRead }, if (status == ReadStatus.READ) 1 else 0),
            stars = stars, average = pick { it.read?.average }, review = notes.review ?: pick { it.read?.review },
            addedOn = added ?: listed.mapNotNull { it.gotOn }.maxOrNull() ?: day(goodreads?.dateAdded),
            wanted = status == ReadStatus.UNREAD && reads.any { it.shelf == "to-read" }, cover = more?.cover, kindlePicture = listed.firstNotNullOfOrNull { it.picture }, audioPicture = more?.picture,
            filledIn = more != null && (pages == null && more.pages != null || year == null && more.year != null || genres.isEmpty() && more.genres.isNotEmpty() || about == null && more.about != null || items.any { it.oldKey != null && !it.renamed }),
        )
    }

    private inline fun <T> List<T>.maxOf0(f: (T) -> Int): Int = maxOfOrNull(f) ?: 0

    private fun merge(a: BookNotes, b: BookNotes): BookNotes {
        val status = if (b.statusAt > a.statusAt) b else a
        val reads = if (b.readsOn > a.readsOn || a.reads == null) b else a
        return BookNotes(a.forms + b.forms, status.status, status.statusAt, reads.reads, reads.readsOn, a.stars ?: b.stars, a.review ?: b.review, a.series ?: b.series, if (a.series != null) a.part else b.part, a.year ?: b.year, a.pages ?: b.pages)
    }

    /** Two weeks or less apart. Goodreads is often filled in a few days after the last page. */
    private fun near(a: String, b: String): Boolean = kotlin.math.abs(number(a) - number(b)) <= 14
    private fun number(day: String): Long {
        val (y, m, d) = day.split('-').map { it.toInt() }
        return LocalDates.epochDay(CivilDate(y, m, d))
    }

    /** Which books are the next of a series you've started, and which stand alone. */
    internal fun placed(books: List<LibraryBook>): List<LibraryBook> = places(books).let { p -> books.map { p.getValue(it.id) } }

    private fun places(books: List<LibraryBook>): Map<String, LibraryBook> {
        val out = HashMap<String, LibraryBook>()
        books.filter { it.series == null }.forEach { out[it.id] = it.copy(place = setOf(LibraryShelf.ALONE)) }
        books.filter { it.series != null }.groupBy { BookText.series(it.series!!) }.values.forEach { all ->
            val last = all.filter { it.status != ReadStatus.UNREAD }.maxOfOrNull { part(it.seriesPart) ?: 0.0 }
            val next = if (last == null) null else all.filter { it.status == ReadStatus.UNREAD && (part(it.seriesPart) ?: -1.0) > last }.minByOrNull { part(it.seriesPart)!! }
            all.forEach { b -> out[b.id] = b.copy(place = setOfNotNull(if (last != null) LibraryShelf.STARTED else null, if (b.id == next?.id) LibraryShelf.NEXT else null)) }
        }
        return out
    }

    private fun LibrarySources.day(at: Long): String = dayText(LocalDates.epochDay(at, zone))

    fun dayText(epochDay: Long): String = LocalDates.civil(epochDay).let { d -> "${d.year}-${d.month.toString().padStart(2, '0')}-${d.day.toString().padStart(2, '0')}" }

    /** Off the "read next" list once it's read: again, if it had been read before it was put there. */
    fun finished(n: NextBook, b: LibraryBook?): Boolean = b != null && b.status == ReadStatus.READ && (!n.again || (b.finishedOn ?: "") > n.addedOn)

    // ---------- What you say about a book ----------

    /** The status set by hand, with today as the first or last day where that's what it means. */
    fun with(n: BookNotes, b: LibraryBook, status: ReadStatus, now: Long, today: String): BookNotes {
        val open = b.reads.lastOrNull()?.takeIf { it.finishedOn == null && it.startedOn != null }
        val reads = when (status) {
            ReadStatus.READING -> if (open != null) b.reads else b.reads + Reading(startedOn = today)
            // A book you weren't in the middle of was read some other time: its days stay unknown.
            ReadStatus.READ -> if (open != null) b.reads.dropLast(1) + open.copy(finishedOn = today) else b.reads
            ReadStatus.UNREAD -> if (open != null) b.reads.dropLast(1) else b.reads
        }
        return n.copy(status = status, statusAt = now, reads = reads.takeIf { it != b.reads } ?: n.reads, readsOn = if (reads != b.reads) today else n.readsOn)
    }
}
