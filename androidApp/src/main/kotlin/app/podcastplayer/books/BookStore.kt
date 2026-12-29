package app.podcastplayer.books

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookCatalogue
import app.podcastplayer.core.books.BookDay
import app.podcastplayer.core.books.BookDays
import app.podcastplayer.core.books.BookFiles
import app.podcastplayer.core.books.BookSeries
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.books.PaperMark
import app.podcastplayer.core.books.ReadNote
import app.podcastplayer.core.books.BookState
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.BookSync
import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.books.BooksPc
import app.podcastplayer.core.books.BooksPhone
import app.podcastplayer.core.books.PhoneBookState
import app.podcastplayer.export.DropboxTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipInputStream

/** A book on its way from the PC: how far it is, or why it's waiting. */
data class Incoming(val fraction: Float, val waiting: String? = null)

/** What the Audiobooks tab shows. */
data class PhoneBooks(
    /** False until it's been read from the phone's storage. */
    val loaded: Boolean = false,
    val books: List<Book> = emptyList(),
    val states: Map<String, BookState> = emptyMap(),
    val wishes: Map<String, BookWish> = emptyMap(),
    /** Books whose files are here, whole. */
    val have: Set<String> = emptySet(),
    val coming: Map<String, Incoming> = emptyMap(),
    /** Books are removed from the phone once they're finished (the PC keeps its copy). */
    val removeFinished: Boolean = true,
    /** When the PC last said something about books; 0 if it never did. */
    val pcAt: Long = 0,
    val series: List<BookSeries> = emptyList(),
    val paper: Map<String, PaperMark> = emptyMap(),
    val notes: Map<String, ReadNote> = emptyMap(),
    /** Listening here, and on the PC. */
    val days: List<BookDay> = emptyList(),
    val pcDays: List<BookDay> = emptyList(),
    /** Goes up when pictures arrive, so they're loaded again. */
    val covers: Int = 0,
) {
    fun state(id: String): BookState = states[id] ?: BookState(id)
    fun wanted(id: String): Boolean = wishes[id]?.onPhone ?: (id in have)
    fun book(id: String): Book? = books.firstOrNull { it.id == id }
}

/**
 * The phone's audiobooks. The list, the places and the wishes ("on the phone") are shared with the
 * PC through Dropbox; the files come straight from the PC (see [BookReceiver]).
 */
class BookStore(private val context: Context, private val scope: CoroutineScope) {
    private val dir get() = File(context.filesDir, "books").apply { mkdirs() }
    private val coverDir get() = File(dir, "covers").apply { mkdirs() }
    private val audioDir get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "books").apply { mkdirs() }
    private val savedFile get() = File(dir, "state.json")
    private val catalogueFile get() = File(dir, "catalogue.json")

    @Volatile private var saved = PhoneBookState()
    private val _data = MutableStateFlow(PhoneBooks())
    val data: StateFlow<PhoneBooks> = _data
    private val ready = CompletableDeferred<Unit>()

    /** A book's place or status that came from the PC: a paused player moves with it. */
    val movedElsewhere = MutableSharedFlow<String>(extraBufferCapacity = 64)

    init {
        scope.launch(Dispatchers.IO) {
            try {
                PhoneBookState.parse(runCatching { savedFile.readText() }.getOrNull())?.let { saved = it }
                val list = BookCatalogue.parse(runCatching { catalogueFile.readText() }.getOrNull()) ?: BookCatalogue()
                val books = list.books
                _data.value = PhoneBooks(
                    loaded = true, books = books, series = list.series, notes = list.notes, paper = saved.paper, states = saved.states.associateBy { it.id }, wishes = saved.wishes,
                    have = books.filter(::complete).map { it.id }.toSet(), removeFinished = saved.removeFinished, pcAt = saved.pcAt,
                    days = saved.days, pcDays = saved.pcDays,
                )
            } finally {
                ready.complete(Unit)
            }
        }
    }

    suspend fun ready() = ready.await()

    // ---------- Files ----------

    fun folder(id: String) = File(audioDir, id)
    fun file(b: Book, part: Int) = File(folder(b.id), "$part.${b.parts[part].ext.filter { it.isLetterOrDigit() }}")
    private fun complete(b: Book) = b.parts.isNotEmpty() && b.parts.indices.all { file(b, it).length() == b.parts[it].bytes }

    /** The large picture taken from the book itself once it's here, else the PC's small one. */
    fun cover(id: String): File? = listOf(File(coverDir, "$id-l.jpg"), File(coverDir, "$id.jpg")).firstOrNull { it.exists() }
    fun largeCover(id: String) = File(coverDir, "$id-l.jpg")
    fun coverUrl(id: String): String? = cover(id)?.toUri()?.toString()

    /** What the player opens for a book that's here; null otherwise. */
    fun playable(id: String): MediaItem? {
        val d = _data.value
        val b = d.book(id)?.takeIf { id in d.have } ?: return null
        return MediaItem.Builder()
            .setMediaId(MEDIA + id)
            .setUri(file(b, 0).toUri())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(b.title).setArtist(b.author).setAlbumTitle(b.title)
                    .setArtworkUri(cover(id)?.toUri())
                    .setIsPlayable(true).setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .setDurationMs(b.durationMs)
                    .build(),
            )
            .build()
    }

    /** Where "play" starts: a finished book from its beginning. */
    fun startAt(id: String): Long = _data.value.state(id).let { if (it.status == BookStatus.FINISHED) 0 else it.positionMs }

    /** The book the player had when the service last ran, if it can be played. */
    val last: String? get() = saved.last?.takeIf { it in _data.value.have }

    fun setLast(id: String?) {
        if (saved.last == id) return
        update { it.copy(last = id) }
    }

    /** All of a book's files are here now. */
    fun arrived(id: String) {
        _data.update { it.copy(have = it.have + id, coming = it.coming - id, covers = it.covers + 1) }
    }

    fun coming(id: String, how: Incoming?) = _data.update { it.copy(coming = if (how == null) it.coming - id else it.coming + (id to how)) }

    // ---------- Changes ----------

    fun change(id: String, block: (BookState) -> BookState) {
        _data.update { it.copy(states = it.states + (id to block(it.state(id)))) }
        update { it }
    }

    /** Counts listening. It's saved with the place, which comes right after. */
    fun listened(id: String, listenedMs: Long, audioMs: Long) =
        _data.update { it.copy(days = BookDays.add(it.days, LocalDate.now().toEpochDay(), id, listenedMs, audioMs)) }

    fun want(id: String, on: Boolean) {
        _data.update { it.copy(wishes = it.wishes + (id to BookWish(on, System.currentTimeMillis())), coming = if (on) it.coming else it.coming - id) }
        update { it }
        if (!on) scope.launch(Dispatchers.IO) { tidy() }
    }

    fun setPaper(key: String, on: Boolean) {
        _data.update { it.copy(paper = it.paper + (key to PaperMark(on, System.currentTimeMillis()))) }
        update { it }
    }

    fun setRemoveFinished(on: Boolean) {
        _data.update { it.copy(removeFinished = on) }
        update { it }
    }

    private val saveTurn = Any()

    private fun update(block: (PhoneBookState) -> PhoneBookState) {
        synchronized(saveTurn) { saved = block(saved) }
        scope.launch(Dispatchers.IO) {
            synchronized(saveTurn) {
                val d = _data.value
                saved = saved.copy(states = d.states.values.toList(), wishes = d.wishes, paper = d.paper, removeFinished = d.removeFinished, pcAt = d.pcAt, days = d.days, pcDays = d.pcDays)
                write(savedFile, saved.toJson())
            }
        }
    }

    private fun write(f: File, text: String) {
        val part = File(f.path + ".part")
        part.writeText(text)
        part.renameTo(f)
    }

    /**
     * Deletes the files of books that shouldn't be here: ones you removed, on either device, and
     * finished ones if that's chosen (unless they were sent again after they were finished). The
     * book in the player stays until it's put away.
     */
    fun tidy() {
        if (!_data.value.loaded) return
        val now = System.currentTimeMillis()
        val d = _data.value
        if (d.removeFinished) {
            val done = d.have.filter { id ->
                val s = d.state(id)
                id != saved.last && s.status == BookStatus.FINISHED && d.wanted(id) && s.updatedAt > (d.wishes[id]?.at ?: 0)
            }
            if (done.isNotEmpty()) {
                _data.update { it.copy(wishes = it.wishes + done.associateWith { BookWish(false, now) }) }
                update { it }
            }
        }
        val gone = _data.value.let { x -> x.wishes.filter { !it.value.onPhone && it.key != saved.last }.keys.filter { folder(it).exists() } }
        if (gone.isEmpty()) return
        _data.update { it.copy(have = it.have - gone.toSet()) }
        gone.forEach { folder(it).deleteRecursively(); largeCover(it).delete() }
    }

    // ---------- The PC ----------

    private val syncTurn = Mutex()
    private var lastSent: BooksPhone? = null

    val server: BookServerInfo? get() = saved.server

    /** Books that should be here and aren't yet. */
    val missing: List<Book> get() = _data.value.let { d -> d.books.filter { d.wishes[it.id]?.onPhone == true && it.id !in d.have } }

    /** Takes the PC's news about books and gives it the phone's. */
    suspend fun sync(target: DropboxTarget) = syncTurn.withLock {
        ready()
        withContext(Dispatchers.IO) {
            val pc = BooksPc.parse(target.readText(BookFiles.PC))
            if (pc != null) {
                if (pc.catalogue.isNotEmpty() && pc.catalogue != saved.catalogue) {
                    val text = target.readText(BookFiles.CATALOGUE)
                    val list = BookCatalogue.parse(text)
                    if (list != null) {
                        val old = _data.value.let { d -> d.books.filter { it.id in d.have } }.associateBy { it.id }
                        // A book that's here stays playable, also when the PC no longer has it or its file has changed there.
                        val books = list.books.map { b -> old[b.id]?.let { b.copy(parts = it.parts, chapters = it.chapters, durationMs = it.durationMs) } ?: b } +
                            old.values.filter { o -> list.books.none { it.id == o.id } }
                        write(catalogueFile, BookCatalogue(books = books, series = list.series, notes = list.notes).toJson())
                        _data.update { it.copy(books = books, series = list.series, notes = list.notes, have = books.filter(::complete).map { b -> b.id }.toSet()) }
                        update { it.copy(catalogue = pc.catalogue) }
                    }
                }
                val before = _data.value
                _data.update {
                    it.copy(states = BookSync.merge(it.states, pc.states), wishes = BookSync.mergeWishes(it.wishes, pc.wishes), paper = BookSync.mergePaper(it.paper, pc.paper), pcAt = pc.writtenAt, pcDays = BookDays.keep(it.pcDays, pc.days))
                }
                val after = _data.value
                if (after != before || pc.server != saved.server) update { it.copy(server = pc.server) }
                pc.states.forEach { s -> if (after.state(s.id).updatedAt > before.state(s.id).updatedAt) movedElsewhere.tryEmit(s.id) }
            }
            tidy()
            val d = _data.value
            // Nothing to say to a PC that has no books.
            if (pc != null || d.books.isNotEmpty()) {
                val out = BooksPhone(
                    states = d.states.values.sortedBy { it.id }, wishes = d.wishes, paper = d.paper, have = d.have,
                    usedBytes = d.books.filter { it.id in d.have }.sumOf { it.bytes }, days = d.days,
                )
                if (out != lastSent) {
                    target.write(BookFiles.PHONE, out.copy(writtenAt = System.currentTimeMillis()).toJson().toByteArray())
                    lastSent = out
                }
            }
            if (missing.isNotEmpty()) BookReceiver.start(context)
            // The pictures last: they're the biggest, and the rest works without them.
            if (pc != null && pc.covers.isNotEmpty() && pc.covers != saved.covers) {
                val zip = File(dir, "covers.zip")
                if (target.download(BookFiles.COVERS, zip)) {
                    unpack(zip)
                    zip.delete()
                    update { it.copy(covers = pc.covers) }
                    _data.update { it.copy(covers = it.covers + 1) }
                }
            }
        }
    }

    private fun unpack(zip: File) = ZipInputStream(zip.inputStream().buffered()).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            // Only names the PC would give: never a path out of the folder.
            val id = e.name.removeSuffix(".jpg").takeIf { BookFiles.ID.matches(it) } ?: continue
            val f = File(coverDir, "$id.jpg.part")
            f.outputStream().use { z.copyTo(it) }
            f.renameTo(File(coverDir, "$id.jpg"))
        }
    }

    companion object {
        const val MEDIA = "book:"
        fun idOf(mediaId: String?): String? = mediaId?.takeIf { it.startsWith(MEDIA) }?.removePrefix(MEDIA)
    }
}

/** The book in this item, or null for a podcast episode. */
val MediaItem.bookId: String? get() = BookStore.idOf(mediaId)
