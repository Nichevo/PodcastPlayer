package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookLink
import app.podcastplayer.core.books.BookNotes
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.GoodreadsBook
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryFiles
import app.podcastplayer.core.books.LibrarySources
import app.podcastplayer.core.books.ListedBook
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.Reading
import app.podcastplayer.core.books.SameBook
import app.podcastplayer.core.books.SavedView
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val coversMade: Int = 0,
    /** False until the books have been put together once. */
    val ready: Boolean = false,
    val goodreads: Int = 0,
) {
    val have: Int get() = books.count { it.have }
    val fresh: Int get() = folders.values.sumOf { it.fresh }
}

/** A book found by its title or link, that can be put on the list. */
data class FoundBook(val title: String, val author: String, val year: String? = null, val isbn: String? = null, val book: LibraryBook? = null)

/**
 * The library: every book you have in any form, and the ones on Goodreads without a copy. It finds
 * the ebooks in the same folders as the audiobooks, and keeps what you say about a book.
 */
class Shelves(private val books: Books, private val get: (String) -> String = Net::text, private val today: () -> LocalDate = LocalDate::now) {
    @Serializable
    private data class Cached(val folder: String, val path: String, val bytes: Long, val modifiedAt: Long, /** When it was first seen here. */ val foundAt: Long, val book: Ebook)

    @Serializable private data class CacheFile(val files: List<Cached> = emptyList(), /** When each folder was first and last looked through. */ val first: Map<String, Long> = emptyMap(), val last: Map<String, Long> = emptyMap())

    @Serializable
    private data class Saved(
        val listed: List<ListedBook> = emptyList(),
        val notes: Map<String, BookNotes> = emptyMap(),
        val same: Map<String, Boolean> = emptyMap(),
        val next: List<NextBook> = emptyList(),
        val views: List<SavedView> = emptyList(),
        /** Files found after this are "new". */
        val lookedAt: Long = 0,
    )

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

    /** The parts of the audiobooks that matter here: not the place in a book, which changes all the time. */
    private data class AudioSide(val books: List<app.podcastplayer.core.books.Book>, val status: Map<String, Any>, val paper: Any, val notes: Any, val first: Map<String, String>)

    private fun audioSide(d: BooksData) = AudioSide(
        d.books, d.states.mapValues { (_, s) -> Triple(s.status, s.finishedAt, if (s.status == app.podcastplayer.core.books.BookStatus.FINISHED) s.updatedAt else 0L) }, d.paper, d.notes,
        (d.days + d.phoneDays).groupBy { it.id }.mapValues { (_, l) -> BookLibrary.dayText(l.minOf { it.day }) },
    )

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.Default) {
            combine(books.data.map(::audioSide).distinctUntilChanged(), books.goodreadsList, saved, cache) { audio, goodreads, s, c -> { put(audio, goodreads, s, c) } }.collectLatest { it() }
        }
    }

    private fun put(audio: AudioSide, goodreads: List<GoodreadsBook>, s: Saved, c: CacheFile) {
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
            next = s.next.filter { !it.off || BookLibrary.key(it.title, it.author) in s.notes }, states = b.states,
            onPaper = audio.books.map { it.id }.filter { Series.onPaper(it, b.paper, b.notes) }.toSet(), firstHeard = audio.first, notes = s.notes, same = s.same, zone = zone,
        ))
        val ebookFolders = files.groupBy({ it.book.id }, { it.folder })
        val audioFolders = audio.books.associate { a -> a.id to books.files(a.id).firstOrNull()?.path.orEmpty().let { p -> folders.filter { File(p).startsWith(File(it)) }.maxByOrNull { it.length } } }
        val where = r.books.associate { l -> l.id to (l.ebooks.flatMap { ebookFolders[it.id].orEmpty() } + l.audio.mapNotNull { audioFolders[it.id] }).toSet() }
        val counts = folders.associateWith { f ->
            val here = files.filter { it.folder == f }
            FolderCount(here.map { it.book.id }.distinct().size, audioFolders.values.count { it == f }, here.count { it.foundAt > maxOf(s.lookedAt, c.first[f] ?: Long.MAX_VALUE) }, c.last[f] ?: 0)
        }
        _data.update { d ->
            d.copy(books = r.books, asks = r.asks, next = s.next.filter { !it.off }.map { it to r.next[it.at] }.filter { (n, l) -> !BookLibrary.finished(n, l) }, views = s.views, folders = counts, where = where, ready = true, goodreads = goodreads.size)
        }
    }

    fun files(b: LibraryBook): List<File> {
        val ids = b.ebooks.map { it.id }.toSet()
        return cache.value.files.filter { it.book.id in ids }.map { File(it.folder, it.path) } + b.audio.flatMap { books.files(it.id).take(1) }
    }

    fun file(e: Ebook): File? = cache.value.files.filter { it.book.id == e.id }.map { File(it.folder, it.path) }.let { l -> l.firstOrNull { it.exists() } ?: l.firstOrNull() }

    /** The pictures to try for a book, best first. */
    fun covers(b: LibraryBook, small: Boolean): List<File> = b.ebooks.map { books.cover(it.id, small) } + b.audio.map { books.cover(it.id, small) }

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
        for (folder in here.sortedByDescending { it.length }) for (f in EbookScan.files(File(folder))) {
            if (!seen.add(f.path)) continue
            val c = known[f.path]
            if (c != null && c.bytes == f.length() && c.modifiedAt == f.lastModified()) kept += if (c.folder == folder) c else c.copy(folder = folder, path = f.relativeTo(File(folder)).invariantSeparatorsPath)
            else fresh += folder to f
        }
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
        val none = File(AppFiles.bookCovers, "none-ebooks.txt")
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

    fun saveView(v: SavedView) = save { s -> s.copy(views = s.views.filter { it.name != v.name } + v) }
    fun removeView(name: String) = save { s -> s.copy(views = s.views.filter { it.name != name }) }

    /** Adds a list of Kindle or paper books. Returns how many it has, or null if it isn't one. */
    fun addList(csv: String, form: BookForm): Int? {
        val list = LibraryFiles.list(csv, form) ?: return null
        save { it.copy(listed = LibraryFiles.add(it.listed, list)) }
        return list.size
    }

    // ---------- Read next ----------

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

    /** What to look for when a link is pasted: its ISBN, or the title in it. Null if it says neither. */
    fun fromLink(link: String): String? = BookLink.parse(link).let { it.isbn ?: it.title }
}
