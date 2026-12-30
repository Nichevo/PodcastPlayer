package app.podcastplayer.core.books

import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The files the PC and the books app on the phone leave for each other. The PC keeps the library; the phone sends what you change. */
object LibrarySyncFiles {
    /** Small, read every time: says whether the big ones changed. */
    const val PC = SyncFiles.FOLDER + "library-pc.json"
    const val LIBRARY = SyncFiles.FOLDER + "library.json"
    const val PHONE = SyncFiles.FOLDER + "library-phone.json"
    const val BUNDLES = 16

    /** Covers come in sixteen parts, so a new book doesn't send them all again. */
    fun covers(bundle: Int) = SyncFiles.FOLDER + "library-covers/${bundle.toString(16)}.zip"
    fun bundle(picture: String): Int = picture.removePrefix("found-").let { n -> if (n != picture) ((n.toLongOrNull() ?: 0L) % BUNDLES).toInt() else picture.firstOrNull()?.digitToIntOrNull(16) ?: 0 }

    /** Leaves out what's empty: there are many books. A word from a newer version is read as "unknown". */
    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
}

/** A file of a book on the PC. */
@Serializable data class BookOnPc(val id: String, val form: BookForm, val locked: Boolean = false, val bytes: Long = 0)

/** A [LibraryBook] as the phone gets it. */
@Serializable
data class PhoneBook(
    val id: String,
    val keys: Set<String>,
    val title: String,
    val author: String = "",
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
    val files: List<BookOnPc> = emptyList(),
    val status: ReadStatus = ReadStatus.UNREAD,
    val reads: List<Reading> = emptyList(),
    val timesRead: Int = 0,
    val stars: Int = 0,
    val average: Double? = null,
    val review: String? = null,
    val addedOn: String? = null,
    val wanted: Boolean = false,
    val place: Set<String> = emptySet(),
    val cover: Long? = null,
    /** The name of its picture among the covers. */
    val picture: String? = null,
) {
    fun book() = LibraryBook(
        id, keys, title, author, series, seriesPart, year, pages, genres, shelves, about, isbn, asin, forms, files.map { Ebook(it.id, it.form, title, author, locked = it.locked, bytes = it.bytes) },
        status = status, reads = reads, timesRead = timesRead, stars = stars, average = average, review = review, addedOn = addedOn, wanted = wanted, place = place, cover = cover,
    )

    companion object {
        fun of(b: LibraryBook, picture: String?) = PhoneBook(
            b.id, b.keys, b.title, b.author, b.series, b.seriesPart, b.year, b.pages, b.genres, b.shelves, b.about?.let { if (it.length > ABOUT) it.take(ABOUT).substringBeforeLast(' ') + "…" else it }, b.isbn, b.asin,
            b.forms, b.ebooks.map { BookOnPc(it.id, it.form, it.locked, it.bytes) }, b.status, b.reads, b.timesRead, b.stars, b.average, b.review, b.addedOn, b.wanted, b.place, b.cover, picture,
        )

        private const val ABOUT = 1_200
    }
}

/** A line of Read next, with the book it is. */
@Serializable data class PhoneNext(val next: NextBook, val book: String? = null, /** What's known about buying it. */ val buy: Buying? = null)

/** `sync/library.json`: every book, and Read next in your order. */
@Serializable
data class LibraryPc(
    val books: List<PhoneBook> = emptyList(),
    /** Books that are only on Read next. */
    val others: List<PhoneBook> = emptyList(),
    val next: List<PhoneNext> = emptyList(),
    /** The series you're waiting for, and what the catalogue has of each, by [WatchedSeries.key]. */
    val watched: List<WatchedSeries> = emptyList(),
    val found: Map<String, SeriesFound> = emptyMap(),
) {
    fun toJson(): String = LibrarySyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): LibraryPc? = text?.let { runCatching { LibrarySyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() } }
}

/** `sync/library-pc.json` */
@Serializable
data class LibraryPcHead(
    /** What [LibraryPc] and each part of the covers were when this was written. */
    val library: String = "",
    val covers: Map<Int, String> = emptyMap(),
    /** The phone's changes that are in [LibraryPc]. */
    val done: Set<String> = emptySet(),
    val writtenAt: Long = 0,
) {
    fun toJson(): String = LibrarySyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): LibraryPcHead? = text?.let { runCatching { LibrarySyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() } }
}

/** One thing you changed on the phone. */
@Serializable
data class PhoneChange(
    val id: String,
    val at: Long,
    /** Your own day then, yyyy-MM-dd. */
    val day: String,
    val kind: Kind = Kind.UNKNOWN,
    /** Which book: [LibraryBook.id]. One the library doesn't have yet goes by its name. */
    val book: String? = null,
    val title: String = "",
    val author: String = "",
    val isbn: String? = null,
    val status: ReadStatus? = null,
    val form: BookForm? = null,
    val on: Boolean = true,
    val stars: Int = 0,
    val text: String = "",
    /** For ADD the whole line; for the others only [NextBook.at] and what's new count. */
    val next: NextBook? = null,
    /** For MOVE: the line it goes in front of, or null for the end of its list. */
    val before: Long? = null,
    /** For WATCH: the series, and [on] whether you're waiting for it. */
    val series: WatchedSeries? = null,
) {
    @Serializable enum class Kind { UNKNOWN, STATUS, FORM, STARS, REVIEW, ADD, CHANGE, OFF, MOVE, WATCH }
}

/** `sync/library-phone.json`: what the PC hasn't taken over yet. */
@Serializable
data class LibraryPhone(val changes: List<PhoneChange> = emptyList(), val writtenAt: Long = 0) {
    fun toJson(): String = LibrarySyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): LibraryPhone? = text?.let { runCatching { LibrarySyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() } }
}

/** What the books app shows. */
data class PhoneShelf(val books: List<LibraryBook> = emptyList(), val next: List<Pair<NextBook, LibraryBook?>> = emptyList(), /** The covers' names, by [LibraryBook.id]. */ val pictures: Map<String, String> = emptyMap(), val watched: List<WatchedSeries> = emptyList(), val found: Map<String, SeriesFound> = emptyMap(), /** What's known about buying a line of Read next, by [NextBook.at]. */ val buy: Map<Long, Buying> = emptyMap())

object LibrarySync {
    /** The PC's library with your own later changes on top, so the phone shows them at once and without a connection. */
    fun shelf(pc: LibraryPc, changes: List<PhoneChange>): PhoneShelf {
        val books = LinkedHashMap<String, LibraryBook>()
        val others = HashMap<String, LibraryBook>()
        pc.books.forEach { books[it.id] = it.book() }
        pc.others.forEach { others[it.id] = it.book() }
        var next: List<Pair<NextBook, String?>> = pc.next.map { it.next to it.book }
        var watched = pc.watched
        val byKey by lazy { HashMap<String, String>().also { m -> (books.values + others.values).forEach { b -> b.keys.forEach { m[it] = b.id } } } }
        fun id(c: PhoneChange): String? = c.book?.let { if (it in books || it in others) it else byKey[it] } ?: if (c.title.isBlank()) null else byKey[BookLibrary.key(c.title, c.author)]
        for (c in changes.sortedBy { it.at }) when (c.kind) {
            PhoneChange.Kind.STATUS, PhoneChange.Kind.FORM, PhoneChange.Kind.STARS, PhoneChange.Kind.REVIEW -> {
                val id = id(c)
                val b = id?.let { books[it] ?: others[it] } ?: newBook(c) ?: continue
                val now = with(b, c)
                b.keys.forEach { byKey[it] = b.id }
                // A book from Read next is in the library once you have it or read it.
                if (b.id in books || now.have || now.status != ReadStatus.UNREAD) { books[b.id] = now; others -= b.id } else others[b.id] = now
            }
            PhoneChange.Kind.ADD -> c.next?.let { n -> if (next.none { (o, b) -> same(o, n) || b != null && b == id(c) }) next = next + (n to id(c)) }
            PhoneChange.Kind.CHANGE, PhoneChange.Kind.OFF, PhoneChange.Kind.MOVE -> { val ids = next.associate { it.first.at to it.second }; next = lines(next.map { it.first }, c).filter { !it.off }.map { it to ids[it.at] } }
            PhoneChange.Kind.WATCH -> c.series?.let { watched = SeriesWatch.with(watched, it, c.on) }
            PhoneChange.Kind.UNKNOWN -> {}
        }
        val all = if (changes.isEmpty()) books.values.toList() else BookLibrary.placed(books.values.toList())
        val shown = all.associateBy { it.id }
        return PhoneShelf(all, next.map { (n, b) -> n to b?.let { shown[it] ?: others[it] } }.filter { (n, b) -> !BookLibrary.finished(n, b) }, (pc.books + pc.others).mapNotNull { b -> b.picture?.let { b.id to it } }.toMap(), watched, pc.found, pc.next.mapNotNull { n -> n.buy?.let { n.next.at to it } }.toMap())
    }

    /** The same line: put there on the PC and on the phone, or read from the file twice. */
    fun same(a: NextBook, b: NextBook): Boolean = if (a.title.isBlank() || b.title.isBlank()) a.at == b.at || a.link != null && a.link == b.link else BookLibrary.key(a.title, a.author) == BookLibrary.key(b.title, b.author)

    /** A book the library doesn't know yet: only a copy of it, or having read it, puts it there. */
    private fun newBook(c: PhoneChange): LibraryBook? = if (c.title.isBlank()) null else BookLibrary.key(c.title, c.author).let { LibraryBook(it, setOf(it), c.title, c.author, isbn = c.isbn) }

    /** [b] after a change to the book itself. */
    fun with(b: LibraryBook, c: PhoneChange): LibraryBook = when (c.kind) {
        PhoneChange.Kind.FORM -> c.form?.let { f -> b.copy(forms = if (c.on) b.forms + f else if (b.ebooks.any { it.form == f }) b.forms else b.forms - f, addedOn = if (c.on) b.addedOn ?: c.day else b.addedOn) } ?: b
        PhoneChange.Kind.STARS -> b.copy(stars = c.stars.coerceIn(0, 5))
        PhoneChange.Kind.REVIEW -> b.copy(review = c.text.trim())
        PhoneChange.Kind.STATUS -> c.status?.let { s ->
            val reads = BookLibrary.with(BookNotes(), b, s, c.at, c.day).reads ?: b.reads
            b.copy(status = s, reads = reads, timesRead = if (s == ReadStatus.UNREAD) 0 else maxOf(b.timesRead, reads.count { it.finishedOn != null }, if (s == ReadStatus.READ) 1 else 0), wanted = b.wanted && s == ReadStatus.UNREAD)
        } ?: b
        else -> b
    }

    /** Read next after a change to a line that's on it. */
    fun lines(next: List<NextBook>, c: PhoneChange): List<NextBook> {
        val n = c.next ?: return next
        val me = next.firstOrNull { it.at == n.at } ?: return next
        return when (c.kind) {
            PhoneChange.Kind.OFF -> next.map { if (it.at == n.at) it.copy(off = true) else it }
            PhoneChange.Kind.CHANGE -> next.map { if (it.at == n.at) it.copy(later = n.later, note = n.note, title = n.title.ifBlank { it.title }, author = n.author.ifBlank { it.author }) else it }
            PhoneChange.Kind.MOVE -> {
                val rest = next - me
                val i = c.before?.let { b -> rest.indexOfFirst { it.at == b } }?.takeIf { it >= 0 } ?: (rest.indexOfLast { it.later == me.later && !it.off } + 1)
                rest.take(i) + me + rest.drop(i)
            }
            else -> next
        }
    }
}

/** What an answer to "do I already have this?" is made of. */
data class CheckedBook(
    /** The book itself. More than one if the title alone can't tell. */
    val found: List<LibraryBook> = emptyList(),
    /** Books that have the words somewhere, or part of the title. */
    val maybe: List<LibraryBook> = emptyList(),
)

object LibraryCheck {
    private val BY = Regex("""(?i)^(.{2,}?)\s+by\s+(.{3,})$""")

    /** [query] is a title, "title by author", or an ISBN. [author] counts if it's known apart. */
    fun find(query: String, books: List<LibraryBook>, author: String = ""): CheckedBook {
        val q = query.trim()
        if (q.length < 2) return CheckedBook()
        Goodreads.isbn(q)?.let { isbn -> return CheckedBook(books.filter { b -> b.isbn == isbn }) }
        val whole = find(q, author, books)
        // "Stand by Me" is a title; "Home by Ann Lee" is one with its author.
        val m = if (whole.found.isEmpty() && author.isBlank()) BY.find(q) else null
        val split = m?.let { find(it.groupValues[1], it.groupValues[2], books) }
        return if (split != null && split.found.isNotEmpty()) split else whole.copy(maybe = (whole.maybe + split?.maybe.orEmpty()).distinctBy { it.id })
    }

    private fun find(title: String, author: String, books: List<LibraryBook>): CheckedBook {
        val t = Goodreads.Title(ShopTitle.of(title).title)
        if (t.full.isEmpty()) return CheckedBook()
        val names = BookText.authors(author).map(BookText::surname).filter { it.isNotEmpty() }
        fun by(b: LibraryBook) = names.isEmpty() || b.author.isBlank() || BookText.authors(b.author).any { BookText.surname(it) in names }
        val sure = ArrayList<LibraryBook>()
        val maybe = ArrayList<LibraryBook>()
        for (b in books) {
            if (!by(b)) continue
            val fit = Goodreads.fit(t, "", Goodreads.Title(ShopTitle.of(b.title).title))
            if (fit >= 2) sure += b else if (fit == 1 || LibraryShelf.matches(b, title)) maybe += b
        }
        return CheckedBook(sure.sortedByDescending { it.have }, maybe.sortedWith(compareBy({ !it.have }, { BookText.sortKey(it.title) })))
    }

    /** The other books by the first author of [author]. */
    fun alsoBy(author: String, but: String?, books: List<LibraryBook>): List<LibraryBook> {
        val name = BookText.authors(author).firstOrNull()?.let(BookText::plain)?.ifEmpty { null } ?: return emptyList()
        return books.filter { b -> b.id != but && BookText.authors(b.author).any { BookText.plain(it) == name } }
    }
}

/** What another app hands over when you share a book from it: a link, some words, or both. */
data class SharedBook(val title: String?, val isbn: String?, val link: String?, /** Only when its page said so. */ val author: String? = null) {
    /** Whether a catalogue's [title] is about this book: a catalogue always answers something, also when it doesn't know the book. */
    fun fits(title: String, by: String = ""): Boolean {
        val mine = this.title ?: return true
        fun words(s: String) = BookText.plain(ShopTitle.of(s).title.substringBefore(": ")).split(' ').filter { it.length > 2 && it !in SMALL }.toSet()
        val want = words(mine); val got = words(title)
        if (want.isEmpty() || got.isEmpty()) return BookText.plain(mine) == BookText.plain(title)
        val names = BookText.authors(author.orEmpty()).map(BookText::surname).filter { it.isNotEmpty() }
        if (names.isNotEmpty() && by.isNotBlank() && BookText.authors(by).none { BookText.surname(it) in names }) return false
        // The words of a link may have the author and series in them too.
        return got.count { it in want } * 3 >= got.size * 2
    }


    companion object {
        private val SMALL = setOf("the", "and", "for", "from", "with", "book", "novel", "volume")
        private val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val QUOTED = Regex("""["“«]([^"”»]{2,})["”»]""")
        /** What the shops and reading sites put around the title. */
        private val TALK = Regex("""(?i)^(?:check (?:out|this out)|take a look at|have a look at|look at|i(?:'|’)?m reading|i found|see|read)\b[^:"“]{0,60}:\s*|\s*[-–—|:]?\s*(?:on|at|from|via)\s+(?:amazon|goodreads|kindle|audible|kobo|google (?:play|books)|reddit)\b.*$|^(?:amazon\S*|goodreads)\s*[:|]\s*""")
        /** Shops and reading sites, whose links say the title. A newspaper's or Reddit's say something about it. */
        private val BOOKISH = Regex("""(?i)^https?://(?:[\w-]+\.)*(?:amazon|goodreads|audible|kobo|bookshop|thestorygraph|librarything|openlibrary|barnesandnoble|waterstones|mightyape|penguin\w*)\.""")

        /** Shortened links say nothing until they're opened. */
        private val SHORT = Regex("""(?i)^https?://(?:a\.co|amzn\.\w+|bit\.ly|t\.co|tinyurl\.com|share\.google|goo\.gl)/""")

        fun parse(text: String, subject: String? = null): SharedBook {
            val link = LINK.find(text)?.value?.trimEnd('.', ',', ')', '"', '”', '>')
            val from = link?.takeIf { !SHORT.containsMatchIn(it) }?.let(BookLink::parse)
            fun words(s: String?): String? = s?.replace(LINK, " ")?.lines()?.map { it.trim() }?.firstOrNull { l -> l.any { it.isLetter() } }
                ?.let { l -> QUOTED.find(l)?.groupValues?.get(1) ?: l.replace(TALK, "") }?.trim(' ', ':', '-', '–', '—', '|', ',')?.replace(Regex("""\s+"""), " ")?.takeIf { l -> l.count { it.isLetter() } > 1 }
            val said = words(text) ?: words(subject)
            val title = if (link != null && BOOKISH.containsMatchIn(link)) from?.title ?: said else said ?: from?.title
            return SharedBook(title?.take(200), from?.isbn ?: Goodreads.isbn(text.trim()), link)
        }
    }
}
