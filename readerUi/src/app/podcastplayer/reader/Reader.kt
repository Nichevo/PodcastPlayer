package app.podcastplayer.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import app.podcastplayer.core.reader.Block
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.Found
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.Part
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.core.reader.TocLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the reader needs from the device it runs on. */
interface ReaderHost {
    /** "PC" or "phone". */
    val device: String
    val touch: Boolean
    fun font(f: ReaderLook.Font): FontFamily
    /** A picture, no larger than needed. */
    fun picture(bytes: ByteArray, width: Int, height: Int): ImageBitmap?
    fun copy(text: String)
    fun browse(url: String)
    /** Fetches a page of text from the web, or null. Not on the screen's thread. */
    fun fetch(url: String): String?
    fun today(): String
    /** The time as the device writes it. */
    fun clock(): String = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
    /** How bright the screen is now, 0 to 1. */
    fun brightness(): Float = .5f
    fun now(): Long = System.currentTimeMillis()
}

/** Words picked with the finger or mouse. */
data class Selected(val part: Int, val from: Int, val to: Int)

/** A line of the contents: [label] says where it is. */
class ContentsLine(val title: String, val depth: Int, val label: String, val here: Boolean, val go: () -> Unit)

/** A place where the words you looked for are. [around] has them at [from]. */
class Hit(val around: String, val from: Int, val length: Int, val label: String, val go: () -> Unit)

/** A book that's open: where you are in it and what you marked. EPUBs and PDFs both are one. */
abstract class OpenBook(val id: String, val title: String, start: BookReading, author: String, first: Place, pace: ReadingPace, protected val host: ReaderHost, private val started: () -> Unit, private val keep: (BookReading, ReadingPace) -> Unit) {
    var reading by mutableStateOf(start.copy(title = title, author = start.author.ifEmpty { author })); private set
    var pace by mutableStateOf(pace); protected set
    var place by mutableStateOf(first); private set
    /** Where you were before a jump. */
    var back by mutableStateOf<List<Place>>(emptyList()); private set
    /** The words last searched for. */
    var searched = ""
    /** Past the last page. */
    var ended by mutableStateOf(false)
    /** The other device got to another place while this book was open here. */
    var elsewhere by mutableStateOf<BookReading?>(null)
    var two = false
    /** Which way it was going, to step over empty pages. */
    var way = 1; protected set
    protected var since = host.now()

    /** How far in the book, 0 to 1. */
    abstract fun far(p: Place): Double
    /** The page can be shown. */
    abstract val ready: Boolean
    /** Where a place is, in words: "12%" or "Page 40". */
    abstract fun label(p: Place): String
    /** The place at a share of the book, and what's there. */
    abstract fun placeAt(share: Float): Place
    abstract fun titleAt(share: Float): String?
    abstract val chapterTitle: String?
    /** The start of the chapter after this one, or of this one, then of the one before. */
    abstract fun chapterStart(dir: Int): Place?
    /** What's left to read. */
    abstract val left: String
    /** Empty when the book has none. Reads all of the marks' places: not for every frame. */
    abstract fun contents(): List<ContentsLine>
    /** Goes through the book, telling what it finds and how far it is, until [far] says it's enough. */
    abstract suspend fun search(words: String, found: (List<Hit>) -> Unit, far: suspend (Int) -> Boolean)

    /** The bookmark on the pages that are shown. */
    abstract val bookmark: Mark?
    abstract fun toggleBookmark()

    /** The words you picked, if any; their mark, if they have one; and marking them. */
    abstract val picked: String?
    abstract val pickedMark: Mark?
    abstract fun mark(kind: Mark.Kind): Mark?
    /** Lets go of picked words. False if there were none. */
    abstract fun unselect(): Boolean

    protected fun end() { ended = true; if (reading.finishedAt == null) change { it.copy(finishedAt = host.now(), far = 1.0) } }

    /** The screen was off or the window away: that time wasn't reading. */
    fun resume() { since = host.now() }

    /** Counts [ms] of reading, and says so once it's a book you're reading, not one you glanced at. */
    protected fun read(ms: Long, letters: Int, enough: Boolean) {
        change { it.read(host.today(), minOf(ms, 5 * 60_000L) / 1000, letters.toLong()) }
        if (enough && !told) { told = true; started() }
    }
    private var told = false

    fun put(p: Place) {
        if (p == place) return
        place = p
        unselect()
        ended = false
        note()
    }

    /** Remembers where you are. Opening a book isn't reading on: the other device may have got further. */
    fun note(stay: Boolean = false) {
        if (place.at == Int.MAX_VALUE) return
        val far = far(place)
        if (stay || place != reading.place) change { it.copy(place = place, far = far, at = host.now(), on = host.device) } else if (far != reading.far) change { it.copy(far = far) }
    }

    /** Goes somewhere else in the book, with a way back. */
    fun jump(p: Place) {
        if (p == place) return
        back = (back + place).takeLast(20)
        way = 1
        since = host.now()
        put(p)
    }
    fun goBack() { val p = back.lastOrNull() ?: return; back = back.dropLast(1); since = host.now(); put(p) }

    protected fun change(block: (BookReading) -> BookReading) { reading = block(reading); keep(reading, pace) }

    /** Takes over what came from the other device. */
    fun arrived(b: BookReading) {
        // Newer than what was known when the book was opened: you read on there since.
        if (b.at > known && b.on != host.device && kotlin.math.abs(b.far - far(place)) > .0005) elsewhere = b
        known = maxOf(known, b.at)
        val new = reading.plus(b).copy(place = reading.place, far = reading.far, at = reading.at, on = reading.on)
        if (new != reading) change { new }
    }
    private var known = start.at

    val marks: List<Mark> get() = reading.shown
    fun add(m: Mark) = change { it.with(m) }
    fun edit(m: Mark, block: (Mark) -> Mark) = add(block(m).copy(at = host.now()))
    fun remove(m: Mark) = edit(m) { it.copy(off = true) }
    protected fun newId() = host.now().toString(36) + (100..999).random()

    /** Bookmarks, highlights and notes as text. */
    fun marksText(): String = buildString {
        append(title); if (reading.author.isNotBlank()) append(" by ").append(reading.author); append("\n")
        marks.forEach { m ->
            append("\n").append(at(m)).append(": ")
            append(if (m.kind == Mark.Kind.BOOKMARK) if (m.text.isBlank()) "Bookmark" else "Bookmark, ${m.text.take(60)}…" else "“${m.text}”").append("\n")
            if (m.note.isNotBlank()) append("Note: ").append(m.note).append("\n")
        }
    }
    fun at(m: Mark): String = label(m.place)
}

/** An open EPUB: where you are, and what's on the screen. The same on Windows and the phone. */
class Reader(val book: Epub, id: String, title: String, start: BookReading, pace: ReadingPace, host: ReaderHost, started: () -> Unit = {}, keep: (BookReading, ReadingPace) -> Unit) :
    OpenBook(id, title, start, book.author, start.place.let { if (it.part in book.spine.indices) it else Place() }, pace, host, started, keep) {
    var selected by mutableStateOf<Selected?>(null)
    /** What was looked for, marked on its page. */
    var found by mutableStateOf<Found?>(null)
    /** The parts that are measured, for the pages as they look now. */
    class Set(val shape: PageShape) { val parts = mutableStateMapOf<Int, Laid>() }
    var set by mutableStateOf<Set?>(null)
    override fun unselect(): Boolean = (selected != null).also { selected = null }

    override val ready: Boolean get() = laid() != null
    override fun label(p: Place): String = "${(far(p) * 100).toInt()}%"
    override fun placeAt(share: Float): Place { val (part, s) = book.at(share.toDouble()); return Place(part, ((laid(part)?.part?.length ?: book.part(part).length) * s).toInt()) }
    override fun titleAt(share: Float): String? = book.at(share.toDouble()).let { (p, _) -> book.toc.lastOrNull { it.part <= p }?.title }
    override val chapterTitle: String? get() = chapter()?.title
    override val left: String get() = laid()?.let { l -> "${ReadingPace.words(minutesLeft(l))} left in chapter, ${ReadingPace.words(bookMinutesLeft(l))} in book" }.orEmpty()
    override fun contents(): List<ContentsLine> { val here = chapter(); return book.toc.map { t -> ContentsLine(t.title, t.depth, "${(far(t) * 100).toInt()}%", t === here) { find(t.target)?.let(::jump) } } }
    override suspend fun search(words: String, found: (List<Hit>) -> Unit, far: suspend (Int) -> Boolean) {
        for (i in book.spine.indices) {
            val hits = withContext(Dispatchers.Default) { Epub.search(laid(i)?.part ?: book.part(i), words) }
            val label = listOfNotNull(book.toc.lastOrNull { it.part <= i }?.title, "${(book.progress(Place(i, 0), 1) * 100).toInt()}%").joinToString(" · ")
            if (hits.isNotEmpty()) found(hits.map { f -> Hit(f.around, f.from, f.length, label) { jump(f.place); this.found = f } })
            if (!far((i + 1) * 100 / book.spine.size)) return
        }
    }
    override val bookmark: Mark? get() = laid()?.let(::bookmark)
    override fun toggleBookmark() { laid()?.let(::toggleBookmark) }
    override val picked: String? get() = selected?.let { s -> laid(s.part)?.part?.text?.let { it.substring(s.from.coerceAtMost(it.length), s.to.coerceAtMost(it.length)) } }
    override val pickedMark: Mark? get() = selected?.let { s -> marks.firstOrNull { it.kind != Mark.Kind.BOOKMARK && it.part == s.part && it.from == s.from && it.to == s.to } }
    override fun mark(kind: Mark.Kind): Mark? = selected?.let { highlight(it, kind) }

    fun laid(part: Int = place.part): Laid? = set?.parts?.get(part)

    /** The first page on the screen. */
    fun page(l: Laid, at: Int = place.at): Int = l.page(at).let { if (two) it - it % 2 else it }

    /** The place a turn leads to, or null at the ends. */
    fun next(dir: Int): Place? {
        val l = laid()
        if (l != null) {
            val p = page(l)
            val step = if (two) 2 else 1
            if (dir > 0 && p + step <= l.pages.lastIndex) return Place(place.part, l.pages[p + step].start)
            if (dir < 0 && p > 0) return Place(place.part, l.pages[maxOf(p - step, 0)].start)
        }
        val part = place.part + dir
        if (part !in book.spine.indices) return null
        return Place(part, if (dir > 0) 0 else laid(part)?.let { it.pages[page(it, Int.MAX_VALUE)].start } ?: Int.MAX_VALUE)
    }

    fun turn(dir: Int) {
        if (ended) { if (dir < 0) ended = false; return }
        val to = next(dir)
        val l = laid()
        if (dir > 0 && l != null) { val p = page(l); count(l.pages[minOf(p + if (two) 1 else 0, l.pages.lastIndex)].end - l.pages[p].start) } else since = host.now()
        if (to == null) { if (dir > 0) end(); return }
        way = dir
        put(to)
    }

    /** Counts [letters] as read since the page came up. */
    fun count(letters: Int) {
        val ms = host.now() - since
        since = host.now()
        if (letters <= 0 || ms < 1_500) return
        pace = pace.page(letters, ms)
        counted += letters
        read(ms, letters, counted >= STARTED)
    }

    private var counted = 0

    override fun far(p: Place): Double = book.progress(p, laid(p.part)?.part?.length ?: 0)

    /** Goes to a link inside the book. False when it isn't there. Reads the part: not on the screen's thread for a large one. */
    fun find(target: String): Place? {
        val part = book.spine.indexOf(target.substringBefore('#')).takeIf { it >= 0 } ?: return null
        val name = target.substringAfter('#', "")
        return Place(part, if (name.isEmpty()) 0 else (laid(part)?.part ?: book.part(part)).ids[name] ?: 0)
    }

    /** What a tap on a note's number shows, or null when it isn't a short note. */
    fun note(target: String): String? {
        val index = book.spine.indexOf(target.substringBefore('#')).takeIf { it >= 0 } ?: return null
        val name = target.substringAfter('#', "").ifEmpty { return null }
        val part = laid(index)?.part ?: book.part(index)
        part.notes[name]?.let { return it }
        val at = part.ids[name] ?: return null
        val first = part.block(at)
        val out = StringBuilder()
        // Until the next note starts.
        val others = part.ids.values.filter { it > at }.minOrNull() ?: Int.MAX_VALUE
        for (i in first..part.blocks.lastIndex) {
            val b = part.blocks[i]
            if (i > first && (b.at >= others || b.kind != Block.Kind.TEXT || out.length > 400)) break
            if (b.text.isNotBlank()) { if (out.isNotEmpty()) out.append("\n"); out.append(b.text) }
        }
        return out.toString().take(1500).ifBlank { null }
    }

    // Chapters

    /** The line of the contents that [p] falls under. */
    fun chapter(p: Place = place): TocLine? = book.toc.filter { it.part < p.part || it.part == p.part && start(it) <= p.at }.maxWithOrNull(compareBy({ it.part }, { start(it) }))
    /** How far in the book a line of the contents starts; for a part that isn't open, where the part does. */
    fun far(t: TocLine): Double = far(Place(t.part, start(t)))
    private fun start(t: TocLine): Int = t.target.substringAfter('#', "").let { n -> if (n.isEmpty()) 0 else laid(t.part)?.part?.ids?.get(n) ?: 0 }

    /** Where the chapter you're in ends, within this part. */
    private fun chapterEnd(l: Laid): Int = book.toc.filter { it.part == place.part && it.depth <= (chapter()?.depth ?: 0) }.map { start(it) }.filter { it > place.at }.minOrNull() ?: l.part.length

    /** Pages after this one until the chapter ends. */
    fun pagesLeft(l: Laid): Int { val end = chapterEnd(l); val last = if (end >= l.part.length) l.pages.lastIndex else l.page(end).let { if (l.pages[it].start == end) it - 1 else it }; return (last - page(l) - if (two) 1 else 0).coerceAtLeast(0) }
    fun minutesLeft(l: Laid): Int = pace.minutes((chapterEnd(l) - place.at).coerceAtLeast(0).toLong())

    private val seen = HashMap<Int, Int>()
    /** How many letters the book has: the parts you were in tell how many go in a byte. */
    private fun letters(l: Laid): Double {
        seen[place.part] = l.part.length
        val share = seen.keys.sumOf { book.share(it) }
        return if (seen.values.sum() > 20_000 || share > .05) seen.values.sum() / share else book.letters.toDouble()
    }
    fun bookMinutesLeft(l: Laid): Int = pace.minutes(((1 - far(place)) * letters(l)).toLong().coerceIn(0, 20_000_000))

    private var pages = 0
    /** The page this would be in a paper book, and how many that has. Counted once, so that the numbers don't jump while you read. */
    fun bookPage(l: Laid): Pair<Int, Int> { if (pages == 0) pages = (letters(l) / ReaderLook.PAGE).toInt().coerceAtLeast(1); return ((far(place) * pages).toInt() + 1).coerceAtMost(pages) to pages }

    override fun chapterStart(dir: Int): Place? {
        val all = book.toc.map { Place(it.part, start(it)) }.distinct().sorted()
        val l = laid()
        return if (dir > 0) all.firstOrNull { it > (if (l != null && it.part == place.part) Place(place.part, shown(l).second - 1) else place) } else all.lastOrNull { it.part < place.part || it.part == place.part && it.at < shown(l ?: return null).first }
    }

    /** Turns the page while words are being picked, and keeps them. */
    fun pickOn(): Boolean { val s = selected ?: return false; val to = next(1)?.takeIf { it.part == s.part } ?: return false; put(to); selected = s; return true }

    // Marks

    /** The bookmark on the pages that are shown. */
    fun bookmark(l: Laid): Mark? { val (a, b) = shown(l); return marks.firstOrNull { it.kind == Mark.Kind.BOOKMARK && it.part == place.part && it.from in a..<b } }
    private fun shown(l: Laid): Pair<Int, Int> { val p = page(l); return place.at.coerceAtMost(l.pages[p].start) to maxOf(l.pages.getOrNull(p + if (two) 2 else 1)?.start ?: (l.part.length + 1), place.at + 1) }

    fun toggleBookmark(l: Laid) {
        val old = bookmark(l)
        if (old != null) return remove(old)
        val from = if (place.at == Int.MAX_VALUE) l.pages.last().start else place.at
        val text = l.part.text.let { it.substring(minOf(from, it.length), minOf(from + 140, it.length)) }.replace('\uFFFC', ' ').replace('\n', ' ').trim()
        add(Mark(newId(), place.part, from, text = text, far = far(Place(place.part, from)), made = host.now()))
    }
    fun highlight(s: Selected, kind: Mark.Kind, note: String = ""): Mark? {
        val text = laid(s.part)?.part?.text?.substring(s.from, s.to) ?: return null
        // The same words again: another colour, not a second mark.
        val old = marks.firstOrNull { it.kind != Mark.Kind.BOOKMARK && it.part == s.part && it.from == s.from && it.to == s.to }
        val m = old?.copy(kind = kind, at = host.now()) ?: Mark(newId(), s.part, s.from, s.to, kind, text, note, far(Place(s.part, s.from)), host.now())
        add(m)
        return m
    }
    // One long page

    /** How far the long page is moved, for the place it belongs to. */
    var down by mutableFloatStateOf(0f); private set
    private var downAt: Place? = null
    /** Other letters make another length. */
    private var downOf: Laid? = null
    fun settleDown(l: Laid) { if (downAt != place || downOf !== l) { down = l.down(minOf(place.at, l.part.length)); downAt = place; downOf = l } }
    fun scroll(by: Float, height: Float, gap: Float) {
        var l = laid() ?: return
        settleDown(l)
        var part = place.part
        var y = down + by
        while (y >= l.height + gap) { val n = laid(part + 1) ?: break; y -= l.height + gap; part++; l = n }
        while (y < 0) { val n = laid(part - 1); if (n == null) { y = 0f; break }; part--; l = n; y += l.height + gap }
        if (laid(part + 1) == null) { val most = maxOf(0f, l.height + gap * 2 - height); if (y > most) { if (part == book.spine.lastIndex && by > 0 && !ended && y - most > height * .02f) end(); y = most } }
        val to = Place(part, l.letter(y))
        if (by > 0) { val letters = (if (to.part == place.part) to.at - place.at else l.part.length); if (host.now() - since > 8_000 || letters > 900) { scrolled += letters; count(scrolled); scrolled = 0 } else scrolled += letters }
        down = y
        downAt = to
        downOf = l
        put(to)
    }
    private var scrolled = 0

    private companion object { const val STARTED = 4_000 }
}
