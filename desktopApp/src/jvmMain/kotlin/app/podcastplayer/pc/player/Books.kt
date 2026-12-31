package app.podcastplayer.pc.player

import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookBuilder
import app.podcastplayer.core.books.BookCatalogue
import app.podcastplayer.core.books.BookDay
import app.podcastplayer.core.books.BookDays
import app.podcastplayer.core.books.BookFiles
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.books.BookState
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.BookSync
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.books.BooksPc
import app.podcastplayer.core.books.BooksPhone
import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookChapter
import app.podcastplayer.core.books.GoodreadsMatch
import app.podcastplayer.core.books.BookSeries
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.GoodreadsBook
import app.podcastplayer.core.books.PaperMark
import app.podcastplayer.core.books.ProbedFile
import app.podcastplayer.core.books.ReadNote
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesRow
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/** An author's books, and what Goodreads says about the ones that aren't here. */
data class AuthorBooks(val author: String, val rows: List<SeriesRow>, val notes: Map<String, ReadNote>, val asked: Boolean)

/** What the Audiobooks page shows. */
data class BooksData(
    val books: List<Book> = emptyList(),
    val states: Map<String, BookState> = emptyMap(),
    val wishes: Map<String, BookWish> = emptyMap(),
    /** Books whose files are on the phone, as it last said. */
    val onPhone: Set<String> = emptySet(),
    /** When the phone last said something about books; 0 if it never did. */
    val phoneAt: Long = 0,
    /** "Reading 12 of 265" while looking through the folders. */
    val scanning: String? = null,
    /** Audible files that are still locked, and folders that aren't there now (a drive that's off). */
    val locked: Int = 0,
    val missing: List<String> = emptyList(),
    val series: List<BookSeries> = emptyList(),
    /** Books you have on paper, by hand; and what Goodreads says about them. */
    val paper: Map<String, PaperMark> = emptyMap(),
    val notes: Map<String, ReadNote> = emptyMap(),
    /** "Looking up series, 3 of 40". */
    val looking: String? = null,
    /** Listening here, and on the phone. */
    val days: List<BookDay> = emptyList(),
    val phoneDays: List<BookDay> = emptyList(),
    /** Goes up when a cover is made, so pictures load again. */
    val coversMade: Int = 0,
) {
    fun state(id: String): BookState = states[id] ?: BookState(id)

    /** It should be on the phone, whether it's there yet or not. */
    fun wanted(id: String): Boolean = wishes[id]?.onPhone ?: (id in onPhone)
}

/**
 * The audiobooks on this PC: finds them in the chosen folders, keeps your place and status in
 * each, and shares those with the phone. The files themselves are only read.
 */
class Books(private val finder: SeriesFinder = SeriesFinder()) {
    @Serializable
    private data class Cached(
        val folder: String, val path: String, val bytes: Long, val modifiedAt: Long,
        val durationMs: Long, val tags: Map<String, String>, val chapters: List<BookChapter>,
    ) {
        fun probed() = ProbedFile(path, bytes, modifiedAt, durationMs, tags, chapters)
    }

    @Serializable private data class CacheFile(val files: List<Cached> = emptyList())

    @Serializable
    private data class Saved(
        val states: List<BookState> = emptyList(),
        val wishes: Map<String, BookWish> = emptyMap(),
        val onPhone: Set<String> = emptySet(),
        val phoneAt: Long = 0,
        val paper: Map<String, PaperMark> = emptyMap(),
        val secret: String = "",
        val days: List<BookDay> = emptyList(),
        val phoneDays: List<BookDay> = emptyList(),
        /** What was last sent to Dropbox. */
        val catalogue: String = "",
        val covers: String = "",
    )

    private val cacheFile get() = File(AppFiles.dir, "books-files.json")
    private val savedFile get() = File(AppFiles.dir, "books.json")
    private val goodreadsFile get() = File(AppFiles.dir, "goodreads.json")
    private val _goodreads = MutableStateFlow<List<GoodreadsBook>>(emptyList())
    /** The Goodreads list, as it was last loaded. */
    val goodreadsList: StateFlow<List<GoodreadsBook>> = _goodreads
    private var goodreads: List<GoodreadsBook>
        get() = _goodreads.value
        set(v) { _goodreads.value = v }
    /** Looks for ebooks in the same folders (see [Shelves]). */
    var alsoLook: () -> Unit = {}
    /** The books as their files describe them, before the shop's word on their series. */
    @Volatile private var plain: List<Book> = emptyList()
    private var cache: Map<String, Cached> = emptyMap()
    private var saved: Saved
    /** Each book's files, in order. */
    @Volatile private var files: Map<String, List<File>> = emptyMap()

    private val _data = MutableStateFlow(BooksData())
    val data: StateFlow<BooksData> = _data

    /** Where the phone can fetch books, once the server runs (see [BookServer]). */
    var server: () -> BookServerInfo? = { null }

    init {
        saved = AppFiles.read(savedFile) { SyncFiles.json.decodeFromString(Saved.serializer(), it) } ?: Saved()
        if (saved.secret.isEmpty()) saved = saved.copy(secret = BookAuth.secret())
        cache = runCatching { SyncFiles.json.decodeFromString(CacheFile.serializer(), cacheFile.readText()) }.getOrDefault(CacheFile())
            .files.associateBy { File(it.folder, it.path).path }
        goodreads = runCatching { SyncFiles.json.decodeFromString(ListSerializer(GoodreadsBook.serializer()), goodreadsFile.readText()) }.getOrDefault(emptyList())
        _data.value = BooksData(paper = saved.paper, states = saved.states.associateBy { it.id }, wishes = saved.wishes, onPhone = saved.onPhone, phoneAt = saved.phoneAt, days = saved.days, phoneDays = saved.phoneDays)
        show(cache.values.filter { it.folder in folders() })
    }

    val secret: String get() = saved.secret

    fun folders(): List<String> = Prefs.value.bookFolders
        ?: listOf(File(System.getProperty("user.home"), "Libation/Books")).filter { it.isDirectory }.map { it.path }

    fun addFolder(folder: File) {
        val all = folders()
        if (folder.path !in all) Prefs.change { it.copy(bookFolders = all + folder.path) }
        rescan()
    }

    fun removeFolder(folder: String) {
        val all = folders()
        Prefs.change { it.copy(bookFolders = all - folder) }
        rescan()
    }

    fun book(id: String): Book? = _data.value.books.firstOrNull { it.id == id }

    fun files(id: String): List<File> = files[id].orEmpty()

    fun cover(id: String, small: Boolean = false): File = File(AppFiles.bookCovers, if (small) "$id-s.jpg" else "$id.jpg")

    // ---------- Finding the books ----------

    private val scanTurn = Any()
    @Volatile private var scanAsked = 0

    /** Looks through the folders again, in the background. A second call while it runs starts it over. */
    fun rescan(done: () -> Unit = {}) {
        val mine = synchronized(this) { ++scanAsked }
        alsoLook()
        thread(isDaemon = true, name = "book-scan") {
            synchronized(scanTurn) { if (mine == scanAsked) runCatching { scan(mine) } }
            _data.update { it.copy(scanning = if (mine == scanAsked) null else it.scanning) }
            done()
            if (mine == scanAsked) lookUpSeries()
        }
    }

    /** Looks through the folders now and then. Not often: it can wake up a network drive. */
    fun watchFolders() = thread(isDaemon = true, name = "book-folders") {
        while (true) {
            Thread.sleep(6 * 3_600_000L)
            rescan()
        }
    }

    /** Looks for new books in the series once a day while the app is open. */
    fun watchSeries() = thread(isDaemon = true, name = "book-series") {
        while (true) {
            Thread.sleep(3_600_000)
            lookUpSeries()
        }
    }

    private fun scan(mine: Int) {
        val folders = folders()
        val missing = folders.filter { !File(it).isDirectory }
        val here = folders - missing.toSet()
        _data.update { it.copy(scanning = "Looking for books") }
        var locked = 0
        val kept = ArrayList<Cached>()
        val fresh = ArrayList<Pair<String, File>>()
        // One chosen folder inside another: its files are only taken once.
        val seen = HashSet<String>()
        for (folder in here) {
            val found = BookScan.files(File(folder), skip = Prefs.value.musicFolders.toSet())
            locked += found.locked
            for (f in found.audio) {
                if (!seen.add(f.path)) continue
                val c = cache[f.path]
                if (c != null && c.folder == folder && c.bytes == f.length() && c.modifiedAt == f.lastModified()) kept += c else fresh += folder to f
            }
            kept += BookScan.keep(cache.values.filter { it.folder == folder }, found.unread, seen) { File(it.folder, it.path) }
        }
        // A drive that's off keeps its books on the page.
        kept += cache.values.filter { it.folder in missing }
        val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "book-probe").apply { isDaemon = true } }
        try {
            val jobs = fresh.map { (folder, f) ->
                pool.submit(Callable {
                    if (mine != scanAsked) null
                    else BookScan.probe(f, f.relativeTo(File(folder)).invariantSeparatorsPath)
                        ?.let { Cached(folder, it.path, it.bytes, it.modifiedAt, it.durationMs, it.tags.mapValues { t -> t.value.take(6_000) }, it.chapters) }
                })
            }
            jobs.forEachIndexed { i, job ->
                _data.update { it.copy(scanning = "Reading ${i + 1} of ${jobs.size}") }
                // One that can't be read now keeps what was known, and is tried again next time.
                (runCatching { job.get() }.getOrNull() ?: cache[fresh[i].second.path]?.takeIf { it.folder == fresh[i].first })?.let { kept += it }
                // Show the first ones without waiting for a big library to be read.
                if (i % 40 == 39 && mine == scanAsked) show(kept)
            }
        } finally {
            pool.shutdownNow()
        }
        if (mine != scanAsked) return
        cache = kept.associateBy { File(it.folder, it.path).path }
        AppFiles.writeAtomic(cacheFile, SyncFiles.json.encodeToString(CacheFile.serializer(), CacheFile(kept)))
        show(kept)
        _data.update { it.copy(locked = locked, missing = missing) }
        covers(mine)
    }

    private fun show(list: Collection<Cached>) {
        val books = LinkedHashMap<String, Book>()
        val where = HashMap<String, List<File>>()
        for ((folder, inFolder) in list.groupBy { it.folder }) {
            for (group in BookBuilder.group(inFolder.map { it.probed() })) {
                val b = BookBuilder.build(group)
                // The same book in two libraries is shown once.
                if (b.id in books) continue
                books[b.id] = b
                where[b.id] = group.map { File(folder, it.path) }
            }
        }
        files = where
        plain = books.values.toList()
        placeSeries()
    }

    // ---------- Series ----------

    @Synchronized
    private fun placeSeries() {
        val (named, series) = finder.apply(plain)
        val notes = if (goodreads.isEmpty()) emptyMap() else Goodreads.notes(named, series, goodreads)
        _data.update { it.copy(books = named, series = series, notes = notes) }
    }

    private val lookTurn = Any()

    /** Asks what's in the books' series, if it's time to. Takes a minute or two the first time. */
    fun lookUpSeries() = synchronized(lookTurn) {
        val list = plain
        if (!Prefs.value.bookSeries || list.isEmpty() || !finder.due(list, System.currentTimeMillis())) return@synchronized
        try {
            // Offline, or the shop says no: what was found is kept, and it's tried again tomorrow.
            runCatching { finder.refresh(list) { step -> _data.update { it.copy(looking = step) } } }
            placeSeries()
        } finally {
            _data.update { it.copy(looking = null) }
        }
    }

    /**
     * Everything by [author]: yours, and what the shop has. Asks the shop when its answer is over a
     * week old. [asked] is false if it couldn't be asked, or that's switched off: then it's what is known.
     */
    fun byAuthor(author: String, ask: Boolean = true): AuthorBooks {
        val name = BookText.plain(author)
        val mine = _data.value.books.filter { b -> BookText.authors(b.author).any { BookText.plain(it) == name } }
        val list = if (ask && Prefs.value.bookSeries) runCatching { finder.author(author) }.getOrNull() else null
        val shop = list ?: finder.knownAuthor(author)
        val rows = Series.byAuthor(shop, finder.language(mine), mine)
        val others = rows.filter { it.book == null }.mapNotNull { it.shop }
        val notes = if (goodreads.isEmpty()) emptyMap() else Goodreads.notes(emptyList(), listOf(BookSeries("author", author, others)), goodreads)
        return AuthorBooks(author, rows, notes, asked = list != null)
    }

    /** Keeps the Goodreads list, for what it says about books you don't have here. */
    fun keepGoodreads(list: List<GoodreadsBook>) {
        goodreads = list
        AppFiles.writeAtomic(goodreadsFile, SyncFiles.json.encodeToString(ListSerializer(GoodreadsBook.serializer()), list))
        placeSeries()
    }

    @Synchronized
    fun setPaper(key: String, on: Boolean) {
        _data.update { it.copy(paper = it.paper + (key to PaperMark(on, System.currentTimeMillis()))) }
        save()
    }

    private fun covers(mine: Int) {
        val none = File(AppFiles.bookCovers, "none.txt")
        val without = runCatching { none.readLines().toMutableSet() }.getOrDefault(mutableSetOf())
        val todo = _data.value.books.filter { it.id !in without && !(cover(it.id).exists() && cover(it.id, small = true).exists()) }
        todo.forEachIndexed { i, b ->
            if (mine != scanAsked) return
            _data.update { it.copy(scanning = "Getting covers, ${i + 1} of ${todo.size}") }
            val f = files(b.id).firstOrNull()?.takeIf { it.exists() } ?: return@forEachIndexed
            val made = runCatching { BookScan.cover(f, cover(b.id), cover(b.id, small = true)) }.getOrDefault(false)
            if (made) _data.update { it.copy(coversMade = it.coversMade + 1) } else without += b.id
        }
        if (todo.isNotEmpty()) AppFiles.writeAtomic(none, without.joinToString("\n"))
    }

    // ---------- Your place and status ----------

    @Synchronized
    fun change(id: String, block: (BookState) -> BookState) {
        _data.update { it.copy(states = it.states + (id to block(it.state(id)))) }
        save()
    }

    fun setStatus(id: String, status: BookStatus) = setStatus(listOf(id), status)

    @Synchronized
    fun setStatus(ids: Collection<String>, status: BookStatus) {
        val now = System.currentTimeMillis()
        _data.update { d -> d.copy(states = d.states + ids.filter { d.state(it).status != status }.associateWith { d.state(it).with(status, now) }) }
        save()
    }

    /** Counts listening. It's saved with the place, which comes right after. */
    @Synchronized
    fun listened(id: String, listenedMs: Long, audioMs: Long) =
        _data.update { it.copy(days = BookDays.add(it.days, LocalDate.now().toEpochDay(), id, listenedMs, audioMs)) }

    /** Finished books that Goodreads doesn't have as read, as far as is known here. */
    fun notOnGoodreads(): List<Book> = _data.value.let { Goodreads.missing(it.books, it.states, goodreads) }
    val goodreadsKnown: Boolean get() = goodreads.isNotEmpty()

    /** The file for Goodreads' "Import books". */
    fun goodreadsFile(list: List<Book>): String = Goodreads.export(list, _data.value.states) { at ->
        java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"))
    }

    /** Marks books finished from a Goodreads export, on the day it says. */
    @Synchronized
    fun markRead(matches: List<GoodreadsMatch>) {
        val now = System.currentTimeMillis()
        _data.update { d ->
            d.copy(states = d.states + matches.associate { m -> m.book.id to d.state(m.book.id).finished(now, at = m.read.dateRead?.let(::day)) })
        }
        save()
    }

    private fun day(s: String): Long? = runCatching {
        LocalDate.parse(s, DateTimeFormatter.ofPattern("yyyy/MM/dd")).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()

    fun wantOnPhone(id: String, on: Boolean) = wantOnPhone(listOf(id), on)

    @Synchronized
    fun wantOnPhone(ids: Collection<String>, on: Boolean) {
        val now = System.currentTimeMillis()
        _data.update { d -> d.copy(wishes = d.wishes + ids.filter { d.wanted(it) != on }.associateWith { BookWish(on, now) }) }
        save()
    }

    /** Something is waiting to be sent, or could be asked for again. */
    val sendingWanted: Boolean get() = _data.value.let { d -> d.wishes.any { (id, w) -> w.onPhone && id !in d.onPhone } }

    @Synchronized
    private fun save() {
        val d = _data.value
        saved = saved.copy(states = d.states.values.toList(), wishes = d.wishes, onPhone = d.onPhone, phoneAt = d.phoneAt, paper = d.paper, days = d.days, phoneDays = d.phoneDays)
        AppFiles.writeAtomic(savedFile, SyncFiles.json.encodeToString(Saved.serializer(), saved))
    }

    // ---------- The phone ----------

    private var lastSent: BooksPc? = null

    /** Takes the phone's news about books and gives it the PC's. */
    fun sync(dropbox: Dropbox) {
        val phone = BooksPhone.parse(dropbox.readText(BookFiles.PHONE))
        if (phone != null) synchronized(this) {
            val before = _data.value
            _data.update { d ->
                d.copy(
                    states = BookSync.merge(d.states, phone.states),
                    wishes = BookSync.mergeWishes(d.wishes, phone.wishes),
                    paper = BookSync.mergePaper(d.paper, phone.paper),
                    onPhone = phone.have, phoneAt = phone.writtenAt, phoneDays = BookDays.keep(d.phoneDays, phone.days),
                )
            }
            if (_data.value != before) save()
        }
        val d = _data.value
        if (d.books.isEmpty() && phone == null && saved.catalogue.isEmpty()) return
        // Half a library mustn't replace a whole one on the phone while the folders are being read.
        if (d.scanning == null) {
            val text = BookCatalogue(books = d.books.sortedBy { it.id }, series = d.series, notes = d.notes).toJson()
            val hash = ExportManifest.hash(text)
            if (hash != saved.catalogue) {
                dropbox.write(BookFiles.CATALOGUE, text)
                synchronized(this) { saved = saved.copy(catalogue = hash); save() }
            }
            val pictures = d.books.map { cover(it.id, small = true) }.filter { it.exists() }.sortedBy { it.name }
            val covers = ExportManifest.hash(pictures.joinToString { "${it.name}:${it.length()}" })
            if (covers != saved.covers) {
                dropbox.write(BookFiles.COVERS, zip(pictures))
                synchronized(this) { saved = saved.copy(covers = covers); save() }
            }
        }
        val out = BooksPc(catalogue = saved.catalogue, covers = saved.covers, states = d.states.values.sortedBy { it.id }, wishes = d.wishes, paper = d.paper, server = server(), days = d.days)
        if (out == lastSent) return
        dropbox.write(BookFiles.PC, out.copy(writtenAt = System.currentTimeMillis()).toJson())
        lastSent = out
    }

    companion object {
        internal fun zip(files: List<File>): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { z ->
                z.setLevel(0) // They're JPEGs: packed already.
                for (f in files) {
                    z.putNextEntry(ZipEntry(f.name.replace("-s.jpg", ".jpg")))
                    z.write(f.readBytes())
                    z.closeEntry()
                }
            }
            return bytes.toByteArray()
        }
    }
}
