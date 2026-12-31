package app.podcastplayer.core.books

import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable

/**
 * Audiobooks. They live beside the podcasts, not among them: the PC reads the files in the
 * folders you choose, and shares what it found with the phone. A book's file only goes to the
 * phone when it's sent.
 */
@Serializable
data class Book(
    /** 16 hex digits; the same for the same book on both devices, wherever its files are. */
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val author: String = "",
    val narrator: String = "",
    val series: String? = null,
    /** The book's place in its series, as written ("1", "2.5"). */
    val seriesPart: String? = null,
    val year: String? = null,
    val about: String? = null,
    val durationMs: Long = 0,
    val chapters: List<BookChapter> = emptyList(),
    /** Its audio files, in order. Most books are one. */
    val parts: List<BookPart> = emptyList(),
    /** When its files were last changed: newest first is "recently added". */
    val addedAt: Long = 0,
    /** Audible's number for it, if the file says. */
    val asin: String? = null,
) {
    val bytes: Long get() = parts.sumOf { it.bytes }

    /** The chapter playing at [positionMs], or -1 if the book has none. */
    fun chapterAt(positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs }.let { if (it < 0 && chapters.isNotEmpty()) 0 else it }

    fun chapterEnd(index: Int): Long = chapters.getOrNull(index + 1)?.startMs ?: durationMs

    /** The file that [positionMs] of the book falls in, and the place in that file. */
    fun partAt(positionMs: Long): Pair<Int, Long> {
        var start = 0L
        parts.forEachIndexed { i, p ->
            if (positionMs < start + p.durationMs || i == parts.lastIndex) return i to (positionMs - start).coerceAtLeast(0)
            start += p.durationMs
        }
        return 0 to 0L
    }

    fun partStart(index: Int): Long = parts.take(index).sumOf { it.durationMs }

    val seriesLabel: String? get() = series?.let { s -> seriesPart?.let { "$s, book $it" } ?: s }
}

@Serializable
data class BookChapter(val title: String, val startMs: Long)

/** One audio file of a book. [ext] is its ending ("m4b"), so the phone can name its copy. */
@Serializable
data class BookPart(val ext: String, val bytes: Long, val durationMs: Long)

@Serializable
enum class BookStatus(val label: String) { NOT_STARTED("Not started"), PLAYING("Playing"), FINISHED("Finished") }

/** A saved place. [at] is when it was made, and names it; a deleted one stays, so it doesn't come back from the other device. */
@Serializable
data class BookMark(val at: Long, val positionMs: Long, val note: String = "", val deleted: Boolean = false, val changedAt: Long = at)

/** Where you are in a book. */
@Serializable
data class BookState(
    val id: String,
    val positionMs: Long = 0,
    val status: BookStatus = BookStatus.NOT_STARTED,
    /** When it was finished; null if that isn't known. */
    val finishedAt: Long? = null,
    val lastPlayedAt: Long = 0,
    /** SyncFiles.DEVICE_PHONE or DEVICE_PC. */
    val lastPlayedOn: String? = null,
    /** When the place or the status last changed; the newer one wins between the devices. */
    val updatedAt: Long = 0,
    /** This book's own speed, and when it was chosen (apart from the place, so neither undoes the other). */
    val speed: Float? = null,
    val speedAt: Long = 0,
    val marks: List<BookMark> = emptyList(),
) {
    val bookmarks: List<BookMark> get() = marks.filter { !it.deleted }.sortedBy { it.positionMs }

    /** Heard up to [positionMs]. */
    fun heard(positionMs: Long, durationMs: Long, device: String, now: Long): BookState =
        copy(
            positionMs = positionMs.coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE),
            status = BookStatus.PLAYING, finishedAt = null, lastPlayedAt = now, lastPlayedOn = device, updatedAt = now,
        )

    fun finished(now: Long, at: Long? = now): BookState = copy(positionMs = 0, status = BookStatus.FINISHED, finishedAt = at, updatedAt = now)

    /**
     * The status set by hand. "Playing" keeps the place. A book you weren't in the middle of was
     * finished some other time: it gets no date, so it doesn't count as finished today.
     */
    fun with(status: BookStatus, now: Long): BookState = when (status) {
        BookStatus.FINISHED -> finished(now, at = now.takeIf { this.status == BookStatus.PLAYING })
        BookStatus.NOT_STARTED -> copy(positionMs = 0, status = status, finishedAt = null, updatedAt = now)
        BookStatus.PLAYING -> copy(status = status, finishedAt = null, updatedAt = now)
    }

    fun withMark(positionMs: Long, now: Long, note: String = ""): BookState = copy(marks = marks + BookMark(now, positionMs, note))

    fun withoutMark(at: Long, now: Long): BookState = copy(marks = marks.map { if (it.at == at) it.copy(deleted = true, changedAt = now) else it })
}

/** Whether a book should be on the phone, asked for on either device; the newer wish counts. */
@Serializable
data class BookWish(val onPhone: Boolean, val at: Long, /** For a song with stars: how many. 0 when an app that only knew one star gave it. */ val stars: Int = 0)

/** How the phone reaches the PC at home. The files go straight between the two, never through Dropbox. */
@Serializable
data class BookServerInfo(val addresses: List<String>, val port: Int, val secret: String)

/** `sync/books-pc.json`: what the PC says about the books. */
@Serializable
data class BooksPc(
    val v: Int = 1,
    val writtenAt: Long = 0,
    /** Changes when books.json does, so the phone only reads that when there's something new. */
    val catalogue: String = "",
    /** The same for book-covers.zip. */
    val covers: String = "",
    val states: List<BookState> = emptyList(),
    val wishes: Map<String, BookWish> = emptyMap(),
    val paper: Map<String, PaperMark> = emptyMap(),
    val server: BookServerInfo? = null,
    /** Listening on the PC. */
    val days: List<BookDay> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): BooksPc? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** `sync/books-phone.json`: the phone's side. */
@Serializable
data class BooksPhone(
    val v: Int = 1,
    val writtenAt: Long = 0,
    val states: List<BookState> = emptyList(),
    val wishes: Map<String, BookWish> = emptyMap(),
    val paper: Map<String, PaperMark> = emptyMap(),
    /** The books whose files are on the phone. */
    val have: Set<String> = emptySet(),
    val usedBytes: Long = 0,
    /** Listening on the phone. */
    val days: List<BookDay> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): BooksPhone? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** What the phone keeps about its books, besides the list itself. */
@Serializable
data class PhoneBookState(
    val states: List<BookState> = emptyList(),
    val wishes: Map<String, BookWish> = emptyMap(),
    val paper: Map<String, PaperMark> = emptyMap(),
    /** Books leave the phone once they're finished. */
    val removeFinished: Boolean = true,
    val pcAt: Long = 0,
    /** Which list and pictures of the PC's the phone has. */
    val catalogue: String = "",
    val covers: String = "",
    val server: BookServerInfo? = null,
    /** The book the player had last, if it was a book. */
    val last: String? = null,
    /** Listening here, and what the PC said about listening there. */
    val days: List<BookDay> = emptyList(),
    val pcDays: List<BookDay> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): PhoneBookState? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** `sync/books.json`: every book the PC has. */
@Serializable
data class BookCatalogue(
    val v: Int = 1,
    val books: List<Book> = emptyList(),
    /** The series these books belong to, with the ones you don't have. */
    val series: List<BookSeries> = emptyList(),
    /** What Goodreads says about a book, by [Book.id] or [SeriesBook.asin]. */
    val notes: Map<String, ReadNote> = emptyMap(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): BookCatalogue? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

object BookFiles {
    const val PC = SyncFiles.FOLDER + "books-pc.json"
    const val PHONE = SyncFiles.FOLDER + "books-phone.json"
    const val CATALOGUE = SyncFiles.FOLDER + "books.json"
    const val COVERS = SyncFiles.FOLDER + "book-covers.zip"
    val ID = Regex("[0-9a-f]{16}")
}

/** The rules both devices follow for sharing books. */
object BookSync {
    /** Two devices' word on one book: the newer place and status, the newer speed, and everyone's bookmarks. */
    fun merge(a: BookState, b: BookState): BookState {
        val place = if (b.updatedAt > a.updatedAt) b else a
        val speed = if (b.speedAt > a.speedAt) b else a
        val marks = (a.marks + b.marks).groupBy { it.at }.values.map { same -> same.maxBy { it.changedAt } }.sortedBy { it.at }
        return place.copy(speed = speed.speed, speedAt = speed.speedAt, marks = marks)
    }

    fun merge(mine: Map<String, BookState>, theirs: List<BookState>): Map<String, BookState> {
        val out = mine.toMutableMap()
        for (t in theirs) out[t.id] = out[t.id]?.let { merge(it, t) } ?: t
        return out
    }

    fun mergeWishes(mine: Map<String, BookWish>, theirs: Map<String, BookWish>): Map<String, BookWish> {
        val out = mine.toMutableMap()
        for ((id, w) in theirs) if ((out[id]?.at ?: 0) < w.at) out[id] = w
        return out
    }

    fun mergePaper(mine: Map<String, PaperMark>, theirs: Map<String, PaperMark>): Map<String, PaperMark> {
        val out = mine.toMutableMap()
        for ((id, m) in theirs) if ((out[id]?.at ?: 0) < m.at) out[id] = m
        return out
    }

    /**
     * Stopping in the last minute counts as finished: that's the closing credits. Short recordings
     * have no such minute.
     */
    fun nearEnd(positionMs: Long, durationMs: Long): Boolean = durationMs > 20 * 60_000L && positionMs >= durationMs - 60_000L
}
