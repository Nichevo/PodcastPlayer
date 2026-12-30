package app.podcastplayer.books.data

import android.content.Context
import android.util.Log
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryPc
import app.podcastplayer.core.books.LibraryPcHead
import app.podcastplayer.core.books.LibraryPhone
import app.podcastplayer.core.books.LibrarySync
import app.podcastplayer.core.books.LibrarySyncFiles
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.PhoneChange
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.WatchedSeries
import app.podcastplayer.core.export.ExportManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipInputStream

data class SyncState(
    val busy: Boolean = false,
    /** When the library was last compared with the PC's. */
    val at: Long = 0,
    /** When the PC last wrote something. */
    val pcAt: Long = 0,
    val problem: String? = null,
    /** False if there's no Dropbox connection yet. */
    val connected: Boolean = true,
    /** Goes up with every cover that comes in. */
    val covers: Int = 0,
)

/** What the change is about: a book of the library, or one that was only looked up. */
data class About(val id: String?, val title: String, val author: String, val isbn: String? = null) {
    constructor(b: LibraryBook) : this(b.id, b.title, b.author, b.isbn)
}

/**
 * The library as the PC last sent it, with your own changes on top. Everything is on the phone, so
 * checking a book works without a connection. Changes go to the PC when there is one.
 */
class LibraryStore(private val dir: File, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis, private val today: () -> LocalDate = LocalDate::now, private val onChange: () -> Unit = {}) {
    /** The book files and where you are in them. */
    val books = PhoneBooks(dir, scope, now) { onChange() }

    private val libraryFile = File(dir, "library.json")
    private val headFile = File(dir, "library-pc.json")
    private val changesFile = File(dir, "changes.json")
    private val coversDir = File(dir, "covers").also { it.mkdirs() }

    private val pc = MutableStateFlow<LibraryPc?>(null)
    private val changes = MutableStateFlow(LibraryPhone.parse(read(changesFile))?.changes.orEmpty())
    private val _sync = MutableStateFlow(SyncState(pcAt = LibraryPcHead.parse(read(headFile))?.writtenAt ?: 0))
    val sync: StateFlow<SyncState> = _sync
    val waiting: StateFlow<List<PhoneChange>> = changes

    /** Null until the library was read, or if none has come yet and nothing was added. */
    val shelf: StateFlow<PhoneShelf?> = combine(pc, changes) { p, c -> if (p == null && !loaded) null else LibrarySync.shelf(p ?: LibraryPc(), c) }
        .let { flow -> kotlinx.coroutines.flow.flow { load(); flow.collect { emit(it) } } }.stateIn(CoroutineScope(scope.coroutineContext + Dispatchers.Default), SharingStarted.Eagerly, null)

    @Volatile private var loaded = false
    val hasLibrary: Boolean get() = pc.value != null

    private fun read(f: File): String? = runCatching { f.readText() }.getOrNull()

    private fun load() {
        pc.value = LibraryPc.parse(read(libraryFile))
        loaded = true
    }

    private fun write(f: File, text: String) {
        val new = File(f.path + ".new")
        new.writeText(text)
        if (!new.renameTo(f)) { f.delete(); new.renameTo(f) }
    }

    fun picture(name: String): File? = File(coversDir, "$name.jpg").takeIf { it.exists() }

    // ---------- What you change ----------

    @Synchronized
    private fun keep(block: (List<PhoneChange>) -> List<PhoneChange>) {
        val next = block(changes.value)
        if (next == changes.value) return
        write(changesFile, LibraryPhone(next).toJson())
        changes.value = next
    }

    private fun add(kind: PhoneChange.Kind, about: About? = null, block: (PhoneChange) -> PhoneChange = { it }) {
        keep { l ->
            // In the order they were made, even if two fall in one millisecond.
            val at = maxOf(now(), (l.maxOfOrNull { it.at } ?: 0) + 1)
            l + block(PhoneChange(UUID.randomUUID().toString().take(13), at, today().toString(), kind, about?.id, about?.title.orEmpty(), about?.author.orEmpty(), about?.isbn))
        }
        onChange()
    }

    fun setStatus(b: About, s: ReadStatus) = add(PhoneChange.Kind.STATUS, b) { it.copy(status = s) }
    fun setForm(b: About, f: BookForm, on: Boolean) = add(PhoneChange.Kind.FORM, b) { it.copy(form = f, on = on) }
    fun setStars(b: About, n: Int) = add(PhoneChange.Kind.STARS, b) { it.copy(stars = n) }
    fun setReview(b: About, text: String) = add(PhoneChange.Kind.REVIEW, b) { it.copy(text = text) }

    fun addNext(b: About, later: Boolean, note: String = "", link: String? = null, read: Boolean = false) = add(PhoneChange.Kind.ADD, b) { it.copy(next = NextBook(it.at, b.title, b.author, later, b.isbn, link, note.trim(), it.day, read)) }
    fun changeNext(n: NextBook) = add(PhoneChange.Kind.CHANGE) { it.copy(next = n) }
    fun removeNext(n: NextBook) = add(PhoneChange.Kind.OFF) { it.copy(next = n) }

    /** Starts or stops waiting for the next book of a series. The PC looks for it. */
    fun watch(w: WatchedSeries, on: Boolean) = add(PhoneChange.Kind.WATCH) { it.copy(series = w.copy(at = it.at), on = on) }

    /** Puts a line in front of [before], or last in its own list. */
    fun moveNext(n: NextBook, before: NextBook?) = add(PhoneChange.Kind.MOVE) { it.copy(next = n, before = before?.at) }

    // ---------- The PC ----------

    private val turn = Mutex()
    /** The changes as they were last sent, or null if that isn't known. */
    private var sentChanges: List<PhoneChange>? = null

    /** Sends your changes and gets what's new. Returns false if it didn't work. */
    suspend fun sync(context: Context): Boolean = turn.withLock {
        withContext(Dispatchers.IO) {
            _sync.update { it.copy(busy = true) }
            val login = Logins.find(context)
            if (login == null) { _sync.update { it.copy(busy = false, connected = false, problem = null) }; return@withContext false }
            val e = runCatching { val box = Dropbox(login).let { d -> Box(d::readText, d::download, d::write) }; books.sync(box.read, box.write); sync(box) }.exceptionOrNull()
            if (e != null) Log.w("Books", "sync", e)
            val problem = when (e) {
                null -> null
                is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "No connection. What you change is sent later."
                else -> e.message ?: "Something went wrong"
            }
            _sync.update { it.copy(busy = false, connected = true, problem = problem, at = if (e == null) now() else it.at) }
            e == null
        }
    }

    /** The files the two apps share, so tests can stand in for Dropbox. */
    class Box(val read: (String) -> String?, val download: (String, File) -> Boolean, val write: (String, String) -> Unit)

    internal fun sync(box: Box) {
        send(box)
        val head = LibraryPcHead.parse(box.read(LibrarySyncFiles.PC)) ?: return
        val old = LibraryPcHead.parse(read(headFile))
        // The library is read after its head, so it has at least the changes the head says are done.
        if (head.library.isNotEmpty() && (head.library != old?.library || pc.value == null)) {
            val text = box.read(LibrarySyncFiles.LIBRARY)
            val new = LibraryPc.parse(text) ?: throw java.io.IOException("The library from the PC couldn't be read. Is this app up to date?")
            write(libraryFile, text!!)
            pc.value = new
            head.done.let { done -> keep { l -> l.filter { it.id !in done } } }
            write(headFile, head.copy(library = ExportManifest.hash(text), covers = old?.covers.orEmpty()).toJson())
        } else keep { l -> l.filter { it.id !in head.done } }
        _sync.update { it.copy(pcAt = head.writtenAt) }
        send(box)
        for ((n, hash) in head.covers) {
            val had = LibraryPcHead.parse(read(headFile)) ?: LibraryPcHead()
            if (had.covers[n] == hash) continue
            val zip = File(dir, "covers.zip")
            if (box.download(LibrarySyncFiles.covers(n), zip)) unpack(zip)
            zip.delete()
            write(headFile, had.copy(covers = had.covers + (n to hash), writtenAt = head.writtenAt).toJson())
        }
    }

    private fun send(box: Box) {
        val all = changes.value
        if (all == sentChanges) return
        box.write(LibrarySyncFiles.PHONE, LibraryPhone(all, now()).toJson())
        sentChanges = all
    }

    private fun unpack(zip: File) {
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!NAME.matches(e.name)) continue
                val to = File(coversDir, e.name)
                val new = File(coversDir, e.name + ".new")
                new.outputStream().use { z.copyTo(it) }
                new.renameTo(to)
                _sync.update { it.copy(covers = it.covers + 1) }
            }
        }
    }

    /** Forgets the library, after another Dropbox was connected. Changes that weren't sent stay. */
    fun forget() {
        headFile.delete()
        sentChanges = null
    }

    companion object {
        private val NAME = Regex("""(?:[0-9a-f]{16}|found-\d{1,18})\.jpg""")

        fun about(title: String, author: String, isbn: String? = null) = About(BookLibrary.key(title, author), title, author, isbn)
    }
}
