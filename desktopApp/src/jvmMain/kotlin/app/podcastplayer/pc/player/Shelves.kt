package app.podcastplayer.pc.player

import app.podcastplayer.core.books.AmazonPage
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookLink
import app.podcastplayer.core.books.BookPage
import app.podcastplayer.core.books.SharedBook
import app.podcastplayer.core.books.LibraryCheck
import app.podcastplayer.core.books.BookName
import app.podcastplayer.core.books.BookNotes
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Buy
import app.podcastplayer.core.books.Buying
import app.podcastplayer.core.books.Catalogue
import app.podcastplayer.core.books.Covers
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.FoundBookDetails
import app.podcastplayer.core.books.GoodreadsBook
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryFiles
import app.podcastplayer.core.books.LibrarySources
import app.podcastplayer.core.books.ListedBook
import app.podcastplayer.core.books.LookFor
import app.podcastplayer.core.books.LookedUp
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.Reading
import app.podcastplayer.core.books.SameBook
import app.podcastplayer.core.books.SavedView
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesBook
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.WatchRow
import app.podcastplayer.core.books.WatchedSeries
import app.podcastplayer.core.books.LibraryPc
import app.podcastplayer.core.books.LibraryPcHead
import app.podcastplayer.core.books.LibraryPhone
import app.podcastplayer.core.books.LibrarySync
import app.podcastplayer.core.books.LibrarySyncFiles
import app.podcastplayer.core.books.PhoneBook
import app.podcastplayer.core.books.PhoneChange
import app.podcastplayer.core.books.PhoneNext
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** What one folder gives. */
data class FolderCount(val ebooks: Int = 0, val audio: Int = 0, val fresh: Int = 0, val checkedAt: Long = 0)

/** What the Library, Ebooks and Read next pages show. */
data class ShelvesData(
    val books: List<LibraryBook> = emptyList(),
    val asks: List<SameBook> = emptyList(),
    /** In your order, with the book each one is. */
    val next: List<Pair<NextBook, LibraryBook?>> = emptyList(),
    val views: List<SavedView> = emptyList(),
    val folders: Map<String, FolderCount> = emptyMap(),
    /** The folders each book's files are in, by [LibraryBook.id]. */
    val where: Map<String, Set<String>> = emptyMap(),
    val scanning: String? = null,
    /** How far looking up what's missing has come: "12 of 640". */
    val looking: String? = null,
    /** Books without an author, with the ones they may be. */
    val unsure: List<Pair<LibraryBook, List<FoundBookDetails>>> = emptyList(),
    val coversMade: Int = 0,
    /** False until the books have been put together once. */
    val ready: Boolean = false,
    val goodreads: Int = 0,
    /** The series you're waiting for, the ones with news first. */
    val watched: List<WatchRow> = emptyList(),
    /** What's known about buying a book, by [Buy.key]. */
    val buy: Map<String, Buying> = emptyMap(),
) {
    fun buying(n: NextBook, l: LibraryBook?): Buying? = if (l?.have == true || buy.isEmpty()) null else buy[Buy.key(n, l)]
    val have: Int get() = books.count { it.have }
    val fresh: Int get() = folders.values.sumOf { it.fresh }
}

/** A book found by its title or link, that can be put on the list. */
data class FoundBook(val title: String, val author: String, val year: String? = null, val isbn: String? = null, val book: LibraryBook? = null)

/**
 * The library: every book you have in any form, and the ones on Goodreads without a copy. It finds
 * the ebooks in the same folders as the audiobooks, and keeps what you say about a book.
 */
class Shelves(private val books: Books, private val get: (String) -> String = Net::text, private val today: () -> LocalDate = LocalDate::now, private val getBytes: (String) -> ByteArray = Net::bytes, /** Between two questions to the catalogue. */ private val pause: Long = 1_000, val watcher: SeriesWatcher = SeriesWatcher(), private val prices: ShopPrices = ShopPrices()) {
    @Serializable
    private data class Cached(val folder: String, val path: String, val bytes: Long, val modifiedAt: Long, /** When it was first seen here. */ val foundAt: Long, val book: Ebook)

    @Serializable private data class CacheFile(val files: List<Cached> = emptyList(), /** When each folder was first and last looked through. */ val first: Map<String, Long> = emptyMap(), val last: Map<String, Long> = emptyMap())

    @Serializable
    private data class Saved(
        val listed: List<ListedBook> = emptyList(),
        val notes: Map<String, BookNotes> = emptyMap(),
        val same: Map<String, Boolean> = emptyMap(),
        val next: List<NextBook> = emptyList(),
        /** Titles and authors you put right, by the key they had. */
        val named: Map<String, BookName> = emptyMap(),
        val views: List<SavedView> = emptyList(),
        /** Files found after this are "new". */
        val lookedAt: Long = 0,
        /** Changes from the phone that are in here, for as long as the phone still sends them. */
        val applied: Set<String> = emptySet(),
        val watched: List<WatchedSeries> = emptyList(),
    )

    @Serializable private data class DetailsFile(val books: Map<String, LookedUp> = emptyMap())

    private val detailsFile get() = File(AppFiles.dir, "book-details.json")
    private val details = MutableStateFlow(runCatching { SyncFiles.json.decodeFromString(DetailsFile.serializer(), detailsFile.readText()) }.getOrDefault(DetailsFile()).books)

    private val cacheFile get() = File(AppFiles.dir, "ebook-files.json")
    private val savedFile get() = File(AppFiles.dir, "library-books.json")
    private val cache = MutableStateFlow(runCatching { SyncFiles.json.decodeFromString(CacheFile.serializer(), cacheFile.readText()) }.getOrDefault(CacheFile()))
    private val saved: MutableStateFlow<Saved>
    /** The file with your notes can't be read: it's kept, and nothing is written over it. */
    var problem: String? = null
        private set

    private val _data = MutableStateFlow(ShelvesData())
    val data: StateFlow<ShelvesData> = _data

    init {
        val read = if (!savedFile.exists()) Saved() else runCatching { SyncFiles.json.decodeFromString(Saved.serializer(), savedFile.readText()) }.getOrElse {
            val aside = File(savedFile.path + ".broken-" + System.currentTimeMillis())
            problem = if (savedFile.renameTo(aside)) "What you noted about your books couldn't be read. It was kept as ${aside.name}." else "What you noted about your books couldn't be read."
            Saved()
        }
        saved = MutableStateFlow(read)
    }

    /** The notes that [data] was made from, so the phone is never told of a change it can't see yet. */
    @Volatile private var shownNotes: Saved? = null

    /** The parts of the audiobooks that matter here: not the place in a book, which changes all the time. */
    private data class AudioSide(val books: List<app.podcastplayer.core.books.Book>, val status: Map<String, Any>, val paper: Any, val notes: Any, val first: Map<String, String>)

    private fun audioSide(d: BooksData) = AudioSide(
        d.books, d.states.mapValues { (_, s) -> Triple(s.status, s.finishedAt, if (s.status == app.podcastplayer.core.books.BookStatus.FINISHED) s.updatedAt else 0L) }, d.paper, d.notes,
        (d.days + d.phoneDays).groupBy { it.id }.mapValues { (_, l) -> BookLibrary.dayText(l.minOf { it.day }) },
    )

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.Default) {
            combine(books.data.map(::audioSide).distinctUntilChanged(), books.goodreadsList, saved, cache, details) { audio, goodreads, s, c, more -> { put(audio, goodreads, s, c, more) } }.collectLatest { it() }
        }
        scope.launch(Dispatchers.Default) { prices.found.collect { f -> _data.update { it.copy(buy = f) } } }
        scope.launch(Dispatchers.Default) {
            combine(data.map { it.books }.distinctUntilChanged(), saved.map { it.watched }.distinctUntilChanged(), watcher.found, dayNow) { b, w, f, day -> SeriesWatch.rows(w, f, b, day) }
                .collectLatest { rows -> _data.update { it.copy(watched = rows) } }
        }
    }

    private fun put(audio: AudioSide, goodreads: List<GoodreadsBook>, s: Saved, c: CacheFile, more: Map<String, LookedUp>) {
        val folders = books.folders()
        val files = c.files.filter { it.folder in folders }
        val b = books.data.value
        val zone = ZoneOffsets { TimeZone.getDefault().getOffset(it).toLong() }
        // "Tom Harrow - Home.pdf" or "Home - Tom Harrow.pdf": an author known from another book tells.
        val authors = (goodreads.flatMap { it.authors } + audio.books.map { it.author } + files.filter { it.book.form != BookForm.PDF }.map { it.book.author }).map(BookText::plain).filter { it.isNotEmpty() }.toSet()
        fun turned(e: Ebook) = if (e.form == BookForm.PDF && BookText.plain(e.title) in authors && e.author.isNotBlank() && BookText.plain(e.author) !in authors) e.copy(title = e.author, author = e.title) else e
        val r = BookLibrary.build(LibrarySources(
            // One file in two folders is one copy to read, but both folders have it.
            ebooks = files.map { it.book }.distinctBy { it.id }.map(::turned), audio = audio.books, listed = s.listed, goodreads = goodreads,
            // One that was taken off is kept as the name of a book you have or read, if it is one.
            next = s.next.filter { it.title.isNotBlank() && (!it.off || BookLibrary.key(it.title, it.author) in s.notes) }, states = b.states,
            onPaper = audio.books.map { it.id }.filter { Series.onPaper(it, b.paper, b.notes) }.toSet(), firstHeard = audio.first, notes = s.notes, same = s.same, named = s.named, details = more.mapNotNull { (k, l) -> l.found?.let { k to it } }.toMap(), zone = zone,
        ))
        val ebookFolders = files.groupBy({ it.book.id }, { it.folder })
        val audioFolders = audio.books.associate { a -> a.id to books.files(a.id).firstOrNull()?.path.orEmpty().let { p -> folders.filter { File(p).startsWith(File(it)) }.maxByOrNull { it.length } } }
        val where = r.books.associate { l -> l.id to (l.ebooks.flatMap { ebookFolders[it.id].orEmpty() } + l.audio.mapNotNull { audioFolders[it.id] }).toSet() }
        val counts = folders.associateWith { f ->
            val here = files.filter { it.folder == f }
            FolderCount(here.map { it.book.id }.distinct().size, audioFolders.values.count { it == f }, here.count { it.foundAt > maxOf(s.lookedAt, c.first[f] ?: Long.MAX_VALUE) }, c.last[f] ?: 0)
        }
        val unsure = r.books.filter { it.author.isBlank() }.mapNotNull { b -> b.keys.firstNotNullOfOrNull { more[it] }?.takeIf { !it.no && it.maybe.isNotEmpty() }?.let { b to it.maybe } }
        // Two lines that turn out to be one book are one line.
        val next = s.next.filter { !it.off }.map { it to r.next[it.at] }.filter { (n, l) -> !BookLibrary.finished(n, l) }.distinctBy { (n, l) -> l?.id ?: n.at }
        _data.update { d ->
            d.copy(unsure = unsure, books = r.books, asks = r.asks, next = next, views = s.views, folders = counts, where = where, ready = true, goodreads = goodreads.size)
        }
        shownNotes = s
    }

    fun files(b: LibraryBook): List<File> {
        val ids = b.ebooks.map { it.id }.toSet()
        return cache.value.files.filter { it.book.id in ids }.map { File(it.folder, it.path) } + b.audio.flatMap { books.files(it.id).take(1) }
    }

    fun file(e: Ebook): File? = cache.value.files.filter { it.book.id == e.id }.map { File(it.folder, it.path) }.let { l -> l.firstOrNull { it.exists() } ?: l.firstOrNull() }

    /** The pictures to try for a book, best first. */
    fun covers(b: LibraryBook, small: Boolean): List<File> = b.ebooks.map { books.cover(it.id, small) } + b.audio.map { books.cover(it.id, small) } + Covers.places(b).map { books.cover(it.name, small) }

    // ---------- Finding the files ----------

    private val scanTurn = Any()
    @Volatile private var scanAsked = 0

    fun rescan() {
        val mine = synchronized(this) { ++scanAsked }
        thread(isDaemon = true, name = "ebook-scan") {
            synchronized(scanTurn) { if (mine == scanAsked) runCatching { scan(mine) } }
            if (mine == scanAsked) _data.update { it.copy(scanning = null) }
        }
    }

    internal fun scan(mine: Int = scanAsked) {
        val now = System.currentTimeMillis()
        val folders = books.folders()
        val here = folders.filter { File(it).isDirectory }
        _data.update { it.copy(scanning = "Looking for ebooks") }
        val old = cache.value
        val known = old.files.associateBy { File(it.folder, it.path).path }
        // A drive or network folder that's off keeps its books.
        val kept = ArrayList(old.files.filter { it.folder in folders && it.folder !in here })
        val fresh = ArrayList<Pair<String, File>>()
        val seen = HashSet<String>()
        val unread = ArrayList<File>()
        for (folder in here.sortedByDescending { it.length }) for (f in EbookScan.files(File(folder), skip = Prefs.value.musicFolders.toSet(), unread)) {
            if (!seen.add(f.path)) continue
            val c = known[f.path]
            // PDFs from before their pages were counted are read once more.
            if (c != null && c.bytes == f.length() && c.modifiedAt == f.lastModified() && (c.book.form != BookForm.PDF || c.book.pages != null)) kept += if (c.folder == folder) c else c.copy(folder = folder, path = f.relativeTo(File(folder)).invariantSeparatorsPath)
            else fresh += folder to f
        }
        kept += BookScan.keep(old.files.filter { it.folder in here }, unread, seen) { File(it.folder, it.path) }
        val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "ebook-read").apply { isDaemon = true } }
        try {
            val jobs = fresh.map { (folder, f) -> pool.submit(Callable { if (mine != scanAsked) null else EbookScan.read(f)?.let { Cached(folder, f.relativeTo(File(folder)).invariantSeparatorsPath, f.length(), f.lastModified(), known[f.path]?.foundAt ?: now, it) } }) }
            jobs.forEachIndexed { i, job ->
                if (i % 10 == 0) _data.update { it.copy(scanning = "Reading ebooks, ${i + 1} of ${jobs.size}") }
                // One that can't be read now keeps what was known, and is tried again next time.
                (runCatching { job.get() }.getOrNull() ?: known[fresh[i].second.path])?.let { kept += it }
            }
        } finally {
            pool.shutdownNow()
        }
        if (mine != scanAsked) return
        val next = CacheFile(kept, first = here.associateWith { now } + old.first.filterKeys { it in folders }, last = old.last.filterKeys { it in folders } + here.associateWith { now })
        cache.value = next
        AppFiles.writeAtomic(cacheFile, SyncFiles.json.encodeToString(CacheFile.serializer(), next))
        val none = File(AppFiles.bookCovers, "none-ebooks-2.txt")
        val without = runCatching { none.readLines().toMutableSet() }.getOrDefault(mutableSetOf())
        val todo = kept.filter { it.folder in here && it.book.id !in without && !books.cover(it.book.id, small = true).exists() }.distinctBy { it.book.id }
        todo.forEachIndexed { i, c ->
            if (mine != scanAsked) return
            if (i % 10 == 0) _data.update { it.copy(scanning = "Getting covers, ${i + 1} of ${todo.size}") }
            if (EbookScan.cover(File(c.folder, c.path), books.cover(c.book.id), books.cover(c.book.id, small = true))) _data.update { it.copy(coversMade = it.coversMade + 1) } else without += c.book.id
        }
        if (todo.isNotEmpty()) AppFiles.writeAtomic(none, without.joinToString("\n"))
    }

    /** The "new" marks have been seen. */
    fun looked() = save { it.copy(lookedAt = System.currentTimeMillis()) }

    // ---------- What you say about a book ----------

    @Synchronized
    private fun save(block: (Saved) -> Saved) {
        val next = block(saved.value)
        if (next == saved.value) return
        AppFiles.writeAtomic(savedFile, SyncFiles.json.encodeToString(Saved.serializer(), next))
        saved.value = next
    }

    /** Changes the notes on [list]. They're kept under the book's own key; ones under its other names are taken along. */
    private fun note(list: Collection<LibraryBook>, block: (LibraryBook, BookNotes) -> BookNotes) = save { s ->
        s.copy(notes = s.notes + list.associate { b -> b.id to block(b, s.notes[b.id] ?: b.keys.firstNotNullOfOrNull { s.notes[it] } ?: BookNotes()) } - list.flatMap { it.keys - it.id }.toSet())
    }

    private fun day() = today().toString()

    fun setStatus(list: Collection<LibraryBook>, status: ReadStatus) = System.currentTimeMillis().let { now -> note(list) { b, n -> BookLibrary.with(n, b, status, now, day()) } }
    fun setForm(list: Collection<LibraryBook>, form: BookForm, on: Boolean) = note(list) { _, n -> n.copy(forms = n.forms + (form to on)) }
    fun setStars(b: LibraryBook, stars: Int) = note(listOf(b)) { _, n -> n.copy(stars = stars) }
    fun setReview(b: LibraryBook, text: String) = note(listOf(b)) { _, n -> n.copy(review = text.trim()) }

    /** Your own list of the times you read it. A last one without an end is being read now. */
    fun setReads(b: LibraryBook, reads: List<Reading>) = System.currentTimeMillis().let { now ->
        note(listOf(b)) { _, n ->
            val status = when {
                reads.any { it.finishedOn == null && it.startedOn != null } -> ReadStatus.READING
                reads.isNotEmpty() -> ReadStatus.READ
                else -> b.status
            }
            n.copy(reads = reads, readsOn = day(), status = status, statusAt = if (status != b.status) now else n.statusAt)
        }
    }

    fun answer(q: SameBook, same: Boolean) = save { it.copy(same = it.same + (q.question to same)) }

    // ---------- What the books don't say themselves ----------

    /** Looks up what's missing in the background, now and then, for as long as the app is open. */
    fun startLooking(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            while (true) {
                delay(20_000)
                val well = !Prefs.value.bookDetails || !data.value.ready || data.value.scanning != null || runCatching { fillIn { Prefs.value.bookDetails } }.getOrDefault(false)
                _data.update { it.copy(looking = null) }
                if (!well) delay(15 * 60_000)
            }
        }
    }

    private fun covered(b: LibraryBook) = covers(b, small = true).any { it.exists() }
    private fun said(b: LibraryBook, m: Map<String, LookedUp> = details.value) = b.keys.firstNotNullOfOrNull { m[it] }

    /** Audible's catalogue wasn't asked yet about what's still missing. */
    private fun hearToo(b: LibraryBook, l: LookedUp) = !l.heard && !l.no && l.maybe.isEmpty() && System.currentTimeMillis() > audibleRests && b.author.isNotBlank() && lacks(b, l.found)
    private fun lacks(b: LibraryBook, f: FoundBookDetails?) = (b.series ?: f?.series) == null || (b.about ?: f?.about) == null || b.genres.isEmpty() && f?.genres.isNullOrEmpty() || !covered(b)

    /** The books that miss something and haven't been looked up, those without an author first. */
    private fun toLookUp(): List<LibraryBook> {
        val now = System.currentTimeMillis()
        val d = _data.value
        val next = d.next.mapNotNull { it.second }
        val wanted = next.map { it.id }.toSet()
        return (d.books + next).distinctBy { it.id }.filter { b ->
            val l = said(b)
            // New books get into the catalogue later: ones that weren't there are tried again.
            (l == null || hearToo(b, l) || l.found == null && l.maybe.isEmpty() && !l.no && now - l.at > AGAIN) && (b.author.isBlank() || b.pages == null || b.year == null || b.genres.isEmpty() || b.series == null || b.about == null || !covered(b))
        }.sortedBy { b -> if (b.author.isBlank()) 0 else if (b.id in wanted) 1 else if (b.have) 2 else 3 }
    }

    /** False if some couldn't be looked up: they're tried again later. */
    internal fun fillIn(go: () -> Boolean = { true }): Boolean {
        val todo = toLookUp()
        val known = _data.value.books.flatMap { BookText.authors(it.author) }.map(BookText::plain).filter { ' ' in it }.toSet()
        val new = HashMap<String, LookedUp>()
        var kept = System.currentTimeMillis()
        fun keep() { if (new.isNotEmpty()) keepDetails { it + new }; new.clear(); kept = System.currentTimeMillis() }
        // Pictures first: for books on your Kindle it's known where they are.
        fetchCovers(go)
        var failed = 0
        var missed = 0
        try {
            todo.forEachIndexed { i, b ->
                if (!go()) return true
                _data.update { it.copy(looking = "${i + 1} of ${todo.size}") }
                val hints = if (b.author.isBlank()) b.ebooks.firstNotNullOfOrNull { file(it)?.takeIf(File::exists) }?.let(EbookScan::hints) else null
                val before = said(b)?.takeIf { hearToo(b, it) }
                val what = LookFor(b.title, b.author, listOfNotNull(b.isbn) + hints?.isbns.orEmpty(), hints?.words.orEmpty())
                val l = before ?: runCatching { Catalogue.look(what, known, System.currentTimeMillis(), ::ask) }.getOrNull()
                if (l == null) { missed++; if (++failed == 3) return false } else {
                    failed = 0
                    val f = l.found
                    // A picture and a page count do without a description, if that can't be had now.
                    val full = if (before != null || f?.key == null || b.about != null) l else l.copy(found = f.copy(about = runCatching { Thread.sleep(pause); Catalogue.about(get("https://openlibrary.org${f.key}.json")) }.getOrNull()))
                    if (!covered(b)) fetchCover(b.copy(cover = f?.cover))
                    val all = hear(b, what, full)
                    new[b.id] = all
                    if (!covered(b)) fetchCover(b.copy(audioPicture = all.found?.picture))
                    // The page is put together again each time: not at every book.
                    if (System.currentTimeMillis() - kept > 15_000) keep()
                }
            }
        } finally { keep() }
        // Covers that couldn't be fetched before.
        fetchCovers(go)
        return missed == 0
    }

    private fun fetchCovers(go: () -> Boolean) {
        val without = (_data.value.next.mapNotNull { it.second } + _data.value.books).distinctBy { it.id }.filter { b -> !covered(b) && Covers.places(b).any { it.name !in noCover } }
        without.forEachIndexed { i, b -> if (!go()) return; _data.update { it.copy(looking = "cover ${i + 1} of ${without.size}") }; fetchCover(b) }
    }

    /** After a "no" it's left alone until then. */
    @Volatile private var audibleRests = 0L

    /** Asks Audible's catalogue for what's still missing. If that fails, it's asked another time. */
    private fun hear(book: LibraryBook, asked: LookFor, l: LookedUp): LookedUp {
        val f = l.found
        // The author may have come from the first catalogue only now.
        val b = if (book.author.isBlank() && f != null) book.copy(author = f.author) else book
        val what = asked.copy(author = b.author)
        if (!hearToo(b, l)) return l
        val h = Catalogue.audible(what).firstNotNullOfOrNull { q ->
            val answer = runCatching { Thread.sleep(pause * 3 / 10); get(SeriesFinder.API + "?" + words(q)) }.getOrElse { audibleRests = System.currentTimeMillis() + 30 * 60_000; return l }
            runCatching { Catalogue.heard(what, answer) }.getOrNull()
        }
        return l.copy(found = if (f == null) h else if (h == null) f else f.plus(h), heard = true)
    }

    private fun words(q: Map<String, String>) = q.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, Charsets.UTF_8) }

    private fun ask(q: Map<String, String>): String {
        Thread.sleep(pause)
        val url = "https://openlibrary.org/search.json?" + words(q + mapOf("limit" to "10", "fields" to Catalogue.FIELDS))
        return try { get(url) } catch (e: IOException) {
            // A dropped line is worth another try; "no" from the server isn't.
            if (!e.message.orEmpty().startsWith("HTTP ")) { Thread.sleep(3 * pause); return get(url) }
            // It won't look for a title of two letters; that's an answer too.
            if (Regex("HTTP 4(00|04|22)").matches(e.message.orEmpty())) "{}" else throw e
        }
    }

    private val noCover = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Tries the places where a book's cover may be until there's one. */
    private fun fetchCover(b: LibraryBook) {
        for (c in Covers.places(b)) {
            val small = books.cover(c.name, small = true)
            if (small.exists()) return
            if (c.name in noCover) continue
            Thread.sleep(pause / 5)
            if (runCatching { EbookScan.cover(getBytes(c.url), books.cover(c.name), small) }.getOrDefault(false)) { _data.update { it.copy(coversMade = it.coversMade + 1) }; return }
            noCover += c.name
        }
    }

    /** Looks these up again, as if for the first time. */
    fun lookAgain(list: Collection<LibraryBook>) {
        list.flatMap(Covers::places).forEach { noCover -= it.name }
        keepDetails { it - list.flatMap { b -> b.keys }.toSet() }
    }

    @Synchronized
    private fun keepDetails(change: (Map<String, LookedUp>) -> Map<String, LookedUp>) {
        val next = change(details.value)
        AppFiles.writeAtomic(detailsFile, SyncFiles.json.encodeToString(DetailsFile.serializer(), DetailsFile(next)))
        details.value = next
    }

    /** "It's this one": the book gets its name and what else is known. */
    fun take(b: LibraryBook, f: FoundBookDetails) {
        keepDetails { it - b.keys + (b.id to LookedUp(System.currentTimeMillis(), f)) }
        rename(b, f.title, f.author)
        thread(isDaemon = true, name = "book-cover") { if (!covered(b)) fetchCover(b.copy(cover = f.cover, audioPicture = f.picture)) }
    }

    fun noneOfThese(b: LibraryBook) = keepDetails { it - b.keys + (b.id to LookedUp(System.currentTimeMillis(), no = true)) }

    private fun rename(b: LibraryBook, title: String, author: String) = save { s -> s.copy(named = s.named + b.keys.associateWith { BookName(title.trim(), author.trim()) }) }

    /** Facts put right by hand. Only what differs from [b] is kept as your word. */
    fun fix(b: LibraryBook, title: String, author: String, series: String, part: String, year: String, pages: String) {
        val named = title.isNotBlank() && (title.trim() != b.title || author.trim() != b.author)
        note(listOf(b)) { _, n ->
            n.copy(
                series = if (series.trim() == b.series.orEmpty() && part.trim() == b.seriesPart.orEmpty()) n.series else series.trim(), part = if (series.trim() == b.series.orEmpty() && part.trim() == b.seriesPart.orEmpty()) n.part else part.trim(),
                year = if (year.trim() == b.year.orEmpty()) n.year else year.trim(), pages = if (pages.trim() == b.pages?.toString().orEmpty()) n.pages else pages.trim().toIntOrNull() ?: 0,
            )
        }
        if (!named) return
        rename(b, title, author)
        // Under its right name it may be found.
        keepDetails { it - b.keys }
    }

    fun saveView(v: SavedView) = save { s -> s.copy(views = s.views.filter { it.name != v.name } + v) }
    fun removeView(name: String) = save { s -> s.copy(views = s.views.filter { it.name != name }) }

    /** Adds a list of Kindle or paper books. Returns how many it has, or null if it isn't one. */
    fun addList(csv: String, form: BookForm): Int? {
        val list = LibraryFiles.list(csv, form) ?: return null
        save { it.copy(listed = LibraryFiles.add(it.listed, list)) }
        return list.size
    }

    /** Reads a page saved from Amazon: the Kindle library, or a wish list for Read next. Says what it found, or null if it's neither. */
    fun addAmazon(html: String): String? {
        val page = AmazonPage.parse(html) ?: return null
        fun n(i: Int) = if (i == 1) "1 book" else "$i books"
        if (page.kindle) {
            save { s -> s.copy(listed = LibraryFiles.addKindle(s.listed, page)) }
            return "${n(page.books.size)} read from your Kindle library." + if (page.samples.isNotEmpty()) " ${page.samples.size} samples were left out." else ""
        }
        val new = addWanted(page.books.map { NextBook(0, it.title, it.author, isbn = it.link?.let { l -> BookLink.parse(l).isbn }, link = it.link) })
        return "${n(page.books.size)} on the wish list, $new new on Read next." + if (page.others > 0) " ${page.others} other things on it were left out." else ""
    }

    // ---------- The series you're waiting for ----------

    /** A book that came yesterday is out today, also if the app stays open. */
    private val dayNow = MutableStateFlow(day())

    fun watching(series: String?): Boolean = series != null && BookText.series(series).let { k -> saved.value.watched.any { it.key == k } }

    fun watch(w: WatchedSeries, on: Boolean) = save { s -> s.copy(watched = SeriesWatch.with(s.watched, if (w.at == 0L) w.copy(at = System.currentTimeMillis()) else w, on)) }

    /** Series that fit what's typed, under the name your own books have for them. */
    fun findSeries(words: String): List<WatchedSeries> = watcher.search(words).map { w ->
        data.value.books.firstOrNull { b -> b.series != null && BookText.surname(b.author) == BookText.surname(w.author) && SeriesWatch.fits(b.series!!, w.title) > 0 }?.series?.let { w.copy(title = it) } ?: w
    }.distinctBy { it.key }

    /** Looks for news of those series for as long as the app is open: at once for a new one, then every day. */
    fun startWatching(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            data.first { it.ready }
            saved.map { it.watched }.distinctUntilChanged().collectLatest { while (true) { lookForNews(); delay(30 * 60_000) } }
        }
    }

    internal fun lookForNews() {
        dayNow.value = day()
        val list = saved.value.watched
        val books = data.value.books
        if (Prefs.value.bookSeries) watcher.refresh(list, books, day())
        watcher.tell(SeriesWatch.rows(list, watcher.found.value, books, day()), day())
    }

    /** Puts a book of a series on Read next: under Later while it isn't out. */
    fun addNext(b: SeriesBook) = (b.releasedOn > day()).let { later -> addWanted(listOf(NextBook(0, b.title, b.author, later, note = if (later) "Comes ${SeriesWatch.day(b, day())}" else ""))) }

    /** You have a book that isn't in the library: it's kept like one from your own list. */
    fun got(b: SeriesBook, form: BookForm) = save { it.copy(listed = LibraryFiles.add(it.listed, listOf(ListedBook(b.title, b.author, form, gotOn = day())))) }

    // ---------- Where to buy ----------

    /** Looks up prices for as long as the app is open: at once for a book that's new on the list, then now and then. */
    fun startPricing(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            data.first { it.ready }
            while (true) {
                delay(30_000)
                // A shop that doesn't answer is left alone for an hour.
                if (Prefs.value.bookPrices && !lookForPrices()) delay(60 * 60_000)
            }
        }
    }

    internal fun lookForPrices(): Boolean = prices.refresh(data.value.next.filter { (_, l) -> l?.have != true }.map { (n, l) -> ToBuy(Buy.key(n, l), l?.title ?: n.title, l?.author ?: n.author) }) { Prefs.value.bookPrices }

    /** Asks about one book that's looked at now, if it isn't known. */
    fun askShops(title: String, author: String) {
        val b = ToBuy(BookLibrary.key(title, author), title, author)
        if (Prefs.value.bookPrices && title.isNotBlank() && author.isNotBlank() && prices.due(b.key)) runCatching { prices.ask(b) }
    }

    // ---------- Read next ----------

    /** Adds a whole list, and says how many are new on it. One that was on it before, or that you've read, isn't put on again. */
    @Synchronized
    fun addWanted(list: List<NextBook>): Int {
        val before = saved.value.next
        var at = maxOf(System.currentTimeMillis(), (before.maxOfOrNull { it.at } ?: 0) + 1)
        fun name(n: NextBook) = if (n.title.isBlank()) n.link.orEmpty() else BookLibrary.key(n.title, n.author)
        val there = (before.map(::name) + before.mapNotNull { it.link }).toMutableSet()
        val new = list.filter { n -> n.link !in there && there.add(name(n)) }.map { it.copy(at = at++, addedOn = day()) }
        save { s -> s.copy(next = s.next + new) }
        return new.size
    }

    /** Says which book a line is that came as a link only. */
    fun nameNext(at: Long, title: String) = changeNext(at) { it.copy(title = title.trim()) }

    @Synchronized
    fun addNext(list: List<FoundBook>, later: Boolean, link: String? = null) = save { s ->
        // Each needs a time of its own: it's what names it.
        var at = maxOf(System.currentTimeMillis(), (s.next.maxOfOrNull { it.at } ?: 0) + 1)
        val there = _data.value.next.mapNotNull { it.second?.id }.toSet()
        val new = list.filter { it.book == null || it.book.id !in there }.map { f ->
            NextBook(at++, f.book?.title ?: f.title, f.book?.author ?: f.author, later, f.book?.isbn ?: f.isbn, link, addedOn = day(), again = f.book?.status == ReadStatus.READ)
        }.filter { n -> s.next.none { BookLibrary.key(it.title, it.author) == BookLibrary.key(n.title, n.author) && it.at in _data.value.next.map { x -> x.first.at } } }
        s.copy(next = s.next + new)
    }

    fun changeNext(at: Long, block: (NextBook) -> NextBook) = save { s -> s.copy(next = s.next.map { if (it.at == at) block(it) else it }) }
    fun removeNext(at: Long) = changeNext(at) { it.copy(off = true) }

    /** Moves a book up or down among the ones in its group. */
    fun moveNext(at: Long, by: Int) = save { s ->
        val shown = _data.value.next.map { it.first.at }.toSet()
        val me = s.next.firstOrNull { it.at == at } ?: return@save s
        val group = s.next.filter { it.at in shown && it.later == me.later }
        val other = group.getOrNull(group.indexOf(me) + by) ?: return@save s
        s.copy(next = s.next.map { if (it.at == at) other else if (it.at == other.at) me else it })
    }

    /** Puts a book first in its group, or last. */
    fun moveNextTo(at: Long, top: Boolean) = save { s ->
        val shown = _data.value.next.map { it.first.at }.toSet()
        val me = s.next.firstOrNull { it.at == at } ?: return@save s
        val group = s.next.filter { it.at in shown && it.later == me.later && it.at != at }
        val rest = s.next - me
        val place = if (group.isEmpty()) return@save s else if (top) rest.indexOf(group.first()) else rest.indexOf(group.last()) + 1
        s.copy(next = rest.take(place) + me + rest.drop(place))
    }

    /** Your own books that fit what's typed: asked nobody. */
    fun known(query: String): List<FoundBook> = if (query.isBlank()) emptyList() else
        _data.value.books.filter { app.podcastplayer.core.books.LibraryShelf.matches(it, query) }.sortedByDescending { it.have }.take(4).map { FoundBook(it.title, it.author, it.year, it.isbn, it) }

    /** Asks Open Library, a free catalogue without an account, about a title, author or ISBN. Only what's typed is sent. */
    fun lookUp(query: String): List<FoundBook> {
        val isbn = app.podcastplayer.core.books.Goodreads.isbn(query)
        val q = if (isbn != null) "isbn=$isbn" else "q=" + URLEncoder.encode(query, Charsets.UTF_8)
        val root = SyncFiles.json.parseToJsonElement(get("https://openlibrary.org/search.json?$q&limit=8&fields=title,author_name,first_publish_year")).jsonObject
        val mine = _data.value.books
        return (root["docs"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { d ->
            val title = (d["title"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val author = (d["author_name"] as? JsonArray)?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val key = BookLibrary.key(title, author)
            FoundBook(title, author, (d["first_publish_year"] as? JsonPrimitive)?.contentOrNull, isbn, mine.firstOrNull { key in it.keys })
        }.distinctBy { BookLibrary.key(it.title, it.author) }.take(5)
    }

    /** The book a page [s] is about, with your own copy of it if there is one. */
    fun said(s: SharedBook): FoundBook {
        val mine = _data.value.books
        val book = LibraryCheck.find(s.title.orEmpty(), mine, s.author.orEmpty()).found.firstOrNull() ?: s.isbn?.let { n -> mine.firstOrNull { it.isbn == n } }
        return FoundBook(s.title.orEmpty(), s.author.orEmpty(), isbn = s.isbn, book = book)
    }

    /** What Audible's catalogue has for the words in a [link], for a shop that doesn't show its page to the app (Amazon often doesn't). */
    fun heard(link: String): List<FoundBook> = BookPage.question(link)?.let { q -> BookPage.heard(get(SeriesFinder.API + "?" + words(q)), link).map(::said) }.orEmpty()

    /** Opens a pasted link and reads which book its page is about; without the page, what the link's own words say. */
    fun fromLink(link: String): SharedBook = runCatching { BookPage.read(get(BookPage.address(link)), link, link) }.getOrNull()?.takeIf { it.title != null }
        ?: BookLink.parse(link).let { SharedBook(it.title, it.isbn, link) }

    // ---------- The books app on the phone ----------

    /** What the phone's app was last given, so only what changed is sent. */
    @Serializable private data class Sent(val library: String = "", val at: Long = 0, val covers: Map<Int, String> = emptyMap())

    private val sentFile get() = File(AppFiles.dir, "library-sent.json")
    private var sent = runCatching { SyncFiles.json.decodeFromString(Sent.serializer(), sentFile.readText()) }.getOrDefault(Sent())
    private var head: LibraryPcHead? = null

    private fun sent(now: Sent) { sent = now; AppFiles.writeAtomic(sentFile, SyncFiles.json.encodeToString(Sent.serializer(), now)) }

    /** Takes over what you changed in the books app, and gives it the library. Nothing is sent before that app has been there. */
    fun sync(dropbox: Dropbox) = sync(dropbox::readText, dropbox::write)

    internal fun sync(read: (String) -> String?, write: (String, ByteArray) -> Unit, now: Long = System.currentTimeMillis()) {
        if (!data.value.ready) return
        val phone = LibraryPhone.parse(read(LibrarySyncFiles.PHONE)) ?: return
        val new = apply(phone.changes)
        // The page is put together in the background: what was just changed has to be on it before it's sent.
        val until = System.nanoTime() + 20_000_000_000
        while (shownNotes !== saved.value) { if (System.nanoTime() > until) return; Thread.sleep(25) }
        val d = data.value
        // Half a library mustn't replace a whole one on the phone while the folders are being read.
        if (d.scanning != null || books.data.value.scanning != null) return
        val done = saved.value.applied
        val shown = d.books.map { it.id }.toSet()
        val pictures = (d.books + d.next.mapNotNull { it.second }).distinctBy { it.id }.mapNotNull { b -> covers(b, small = true).firstOrNull { it.exists() }?.let { b.id to it } }.toMap()
        fun one(b: LibraryBook) = PhoneBook.of(b, pictures[b.id]?.name?.removeSuffix("-s.jpg"))
        val text = LibraryPc(d.books.map(::one), d.next.mapNotNull { it.second }.filter { it.id !in shown }.distinctBy { it.id }.map(::one), d.next.map { (n, b) -> PhoneNext(n, b?.id, d.buying(n, b)?.let { it.copy(at = minOf(it.at, 1)) }) },
            // Not when it was asked: that changes every day.
            saved.value.watched, watcher.found.value.mapValues { (_, f) -> f.copy(at = 0) }).toJson()
        val hash = ExportManifest.hash(text)
        // While details are being looked up there's something new every few seconds: that can wait a while.
        if (hash != sent.library && (d.looking == null || new || now - sent.at > 10 * 60_000)) {
            write(LibrarySyncFiles.LIBRARY, text.toByteArray())
            sent(sent.copy(library = hash, at = now))
        }
        if (d.looking == null) for ((n, files) in pictures.values.distinct().sortedBy { it.name }.groupBy { LibrarySyncFiles.bundle(it.name.removeSuffix("-s.jpg")) }) {
            val h = ExportManifest.hash(files.joinToString { "${it.name}:${it.length()}" })
            if (h == sent.covers[n]) continue
            write(LibrarySyncFiles.covers(n), Books.zip(files))
            sent(sent.copy(covers = sent.covers + (n to h)))
        }
        // A change that isn't in the library that was sent isn't done yet.
        val out = LibraryPcHead(sent.library, sent.covers, if (hash == sent.library) done else head?.done.orEmpty())
        if (out == head) return
        write(LibrarySyncFiles.PC, out.copy(writtenAt = now).toJson().toByteArray())
        head = out
    }

    /** True if there was anything new among them. Each is taken over once, and forgotten when the phone no longer sends it. */
    private fun apply(changes: List<PhoneChange>): Boolean {
        val all = changes.map { it.id }.toSet()
        if (saved.value.applied.any { it !in all }) save { it.copy(applied = it.applied intersect all) }
        val todo = changes.filter { it.kind != PhoneChange.Kind.UNKNOWN && it.id !in saved.value.applied }.sortedBy { it.at }
        // The books as they are after each change: the page only follows later.
        val now = HashMap<String, LibraryBook>()
        val known = _data.value.let { d -> d.books + d.next.mapNotNull { it.second } }
        // Lines that are gone because the book was read: that one may be put on again.
        val on = _data.value.next.map { it.first.at }.toSet()
        val finished = saved.value.next.map { it.at }.filter { it !in on }.toSet()
        for (c in todo) {
            if (c.kind == PhoneChange.Kind.WATCH) { save { s -> s.copy(watched = c.series?.let { SeriesWatch.with(s.watched, it, c.on) } ?: s.watched, applied = s.applied + c.id) }; continue }
            val key = if (c.title.isBlank()) null else BookLibrary.key(c.title, c.author)
            val b = (listOfNotNull(c.book, key).firstNotNullOfOrNull { k -> now[k] ?: known.firstOrNull { it.id == k } ?: known.firstOrNull { k in it.keys } })
                ?: key?.let { LibraryBook(it, setOf(it), c.title, c.author, isbn = c.isbn) }
            if (b != null) { apply(c, b, finished); LibrarySync.with(b, c).let { l -> l.keys.forEach { now[it] = l } } } else if (c.next != null) save { s -> s.copy(next = LibrarySync.lines(s.next, c)) }
            save { it.copy(applied = it.applied + c.id) }
        }
        return todo.isNotEmpty()
    }

    private fun apply(c: PhoneChange, b: LibraryBook, finished: Set<Long>) {
        when (c.kind) {
            PhoneChange.Kind.STATUS -> c.status?.let { st -> note(listOf(b)) { x, n -> BookLibrary.with(n, x, st, c.at, c.day) } }
            PhoneChange.Kind.STARS -> note(listOf(b)) { _, n -> n.copy(stars = c.stars.coerceIn(0, 5)) }
            PhoneChange.Kind.REVIEW -> note(listOf(b)) { _, n -> n.copy(review = c.text.trim()) }
            PhoneChange.Kind.FORM -> c.form?.let { f ->
                // A copy you just got is a line on the list of what you have, with the day.
                if (c.on && f !in b.forms) save { it.copy(listed = LibraryFiles.add(it.listed, listOf(ListedBook(b.title, b.author, f, c.isbn ?: b.isbn, gotOn = c.day)))) }
                note(listOf(b)) { _, n -> n.copy(forms = n.forms + (f to c.on)) }
            }
            PhoneChange.Kind.ADD -> c.next?.let { line ->
                save { s ->
                    if (s.next.any { !it.off && it.at !in finished && LibrarySync.same(it, line) }) s
                    else s.copy(next = s.next + line.copy(at = generateSequence(line.at) { it + 1 }.first { at -> s.next.none { it.at == at } }))
                }
            }
            else -> save { s -> s.copy(next = LibrarySync.lines(s.next, c)) }
        }
    }

    private companion object { const val AGAIN = 90L * 24 * 3600 * 1000 }
}
