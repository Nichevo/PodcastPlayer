package app.podcastplayer.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.MarkBox
import app.podcastplayer.core.reader.PageInk
import app.podcastplayer.core.reader.PdfLine
import app.podcastplayer.core.reader.PdfText
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Found on a page: the words around it, which have it at [from], and where it stands. */
class PdfHit(val around: String, val from: Int, val length: Int, val boxes: List<MarkBox>)

/** A link on a page, to another page or to the web. */
class PdfLink(val boxes: List<MarkBox>, val page: Int?, val url: String?)

/** The pages of a PDF file, drawn and read by the device. Places on a page go from 0 to 1. One call at a time, and not on the screen's thread. */
interface PdfPages : AutoCloseable {
    val count: Int
    val title: String
    val author: String
    fun size(page: Int): Size
    /** A picture of a part of a page. */
    fun draw(page: Int, part: MarkBox, width: Int, height: Int): ImageBitmap
    /** Empty for a scan. */
    fun text(page: Int): String
    fun search(page: Int, words: String): List<PdfHit>
    /** The whole words between two spots, or the one at a spot. */
    fun pick(page: Int, a: Offset, b: Offset): PdfText.Piece?
    fun links(page: Int): List<PdfLink>
}

/** An open PDF: its pages stay as they were printed. A place is a page and how far down it, in ten-thousandths. */
class PdfReader(private val pages: PdfPages, contents: List<PdfLine>, id: String, title: String, start: BookReading, pace: ReadingPace, host: ReaderHost, started: () -> Unit = {}, keep: (BookReading, ReadingPace) -> Unit) :
    OpenBook(id, title, start, pages.author, start.place.let { if (it.part in 0..<pages.count) it else Place() }, pace, host, started, keep) {
    val count = pages.count
    private val toc = contents.filter { it.page in 0..<count }.let { l -> l.sortedBy { it.page } }
    /** What's known about a page once it was read. */
    class Sheet(val size: Size, val ink: MarkBox, val letters: Int, val start: String, val links: List<PdfLink>)
    private val sheets = mutableStateMapOf<Int, Sheet>()
    /** A page as a picture; null when it can't be drawn. */
    class Drawn(val part: MarkBox, val width: Int, val picture: ImageBitmap?)
    val drawn = mutableStateMapOf<Int, Drawn>()

    /** The part of the left and the right pages that most of them use. */
    private var usual: Pair<MarkBox?, MarkBox?> = null to null
    private var typical = Size(1f, 1.4f)
    private var average = ReaderLook.PAGE.toDouble()
    /** False for a scan, or when the device can't read the letters. */
    var hasText = true; private set
    override var ready by mutableStateOf(false); private set

    // The device draws one page after another.
    private val line = Dispatchers.IO.limitedParallelism(1)
    suspend fun <T> ask(block: PdfPages.() -> T): T? = withContext(line) { runCatching { pages.block() }.getOrNull() }

    /** Looks at some pages from all over the book, for how the others will be. */
    suspend fun prepare() {
        if (ready) return
        val some = (if (count <= 10) (0..<count) else (1..10).map { (count.toLong() * it / 11).toInt() + it % 2 }).toList().filter { it < count }
        some.forEach { load(it) }
        val seen = some.mapNotNull { i -> sheets[i]?.let { i to it } }
        typical = seen.map { it.second.size }.sortedBy { it.height / it.width }.let { if (it.isEmpty()) typical else it[it.size / 2] }
        // Pages of another size have edges of their own.
        fun side(odd: Int) = PageInk.usual(seen.filter { (i, s) -> i % 2 == odd && like(s.size) }.map { it.second.ink })
        usual = if (seen.size < 5) null to null else side(0) to side(1)
        hasText = seen.any { it.second.letters > 0 }
        if (hasText) average = seen.map { it.second.letters }.average().coerceAtLeast(100.0)
        if (place.part !in sheets) load(place.part)
        ready = true
    }
    private fun like(s: Size) = kotlin.math.abs(s.width / typical.width - 1) < .05f && kotlin.math.abs(s.height / typical.height - 1) < .05f

    fun known(page: Int) = page in sheets
    suspend fun load(page: Int) {
        if (page in sheets) return
        sheets[page] = ask {
            val size = size(page)
            val w = 300; val h = (w * size.height / size.width).roundToInt().coerceIn(60, 1200)
            val pixels = IntArray(w * h).also { draw(page, PageInk.ALL, w, h).readPixels(it, 0, 0, w, h) }
            val text = runCatching { text(page) }.getOrDefault("")
            Sheet(size, PageInk.of(pixels, w, h), text.count { !it.isWhitespace() }, PdfText.clean(text.take(200)).take(140), runCatching { links(page) }.getOrDefault(emptyList()))
        } ?: Sheet(typical, PageInk.ALL, 0, "", emptyList())
    }

    fun links(page: Int): List<PdfLink> = sheets[page]?.links.orEmpty()
    fun size(page: Int): Size = sheets[page]?.size ?: typical
    /** What to show of a page. */
    fun part(page: Int, trim: Boolean): MarkBox {
        if (!trim) return PageInk.ALL
        val u = if (page % 2 == 0) usual.first else usual.second
        val s = sheets[page] ?: return u?.let { PageInk.cut(it, it) } ?: PageInk.ALL
        return PageInk.cut(s.ink, u.takeIf { like(s.size) })
    }

    // Pages

    /** Wide pages, as of slides, are shown one at a time. */
    val upright: Boolean get() = typical.height > typical.width

    /** The pages that stand side by side; the first one alone, as in a book. */
    fun spread(page: Int = place.part): List<Int> = if (!two || page == 0) listOf(page) else (page - (page + 1) % 2).let { listOfNotNull(it, (it + 1).takeIf { n -> n < count }) }
    fun next(dir: Int): List<Int>? { val s = spread(); return if (dir > 0) (s.last() + 1).takeIf { it < count }?.let(::spread) else (s.first() - 1).takeIf { it >= 0 }?.let(::spread) }

    fun turn(dir: Int) {
        if (ended) { if (dir < 0) ended = false; return }
        val to = next(dir)
        if (dir > 0) count(spread()) else since = host.now()
        if (to == null) { if (dir > 0) end(); return }
        way = dir
        put(Place(to.first()))
    }

    private var counted = 0
    private fun count(done: List<Int>) {
        val ms = host.now() - since
        since = host.now()
        if (ms < 1_500) return
        val letters = done.sumOf { sheets[it]?.letters ?: 0 }
        if (letters > 0) pace = pace.page(letters, ms)
        counted += done.size
        read(ms, letters, counted >= STARTED)
    }

    /** One below the other: how far the page at the top is moved up, as a share of what shows of it. */
    var down by mutableFloatStateOf(0f); private set
    private var downAt: Place? = null
    fun settle(trim: Boolean) {
        if (downAt == place) return
        val p = part(place.part, trim)
        down = if (place.at == 0) 0f else ((place.at / WHOLE - p.top) / (p.bottom - p.top)).coerceIn(0f, 1f)
        downAt = place
    }
    /** Moves the pages by [by]. [height] tells how high each is, [room] how much of them fits the screen. */
    fun scroll(by: Float, trim: Boolean, gap: Float, room: Float, height: (Int) -> Float) {
        settle(trim)
        var page = place.part
        var y = down * height(page) + by
        while (page < count - 1 && y >= height(page) + gap) { y -= height(page) + gap; page++ }
        while (page > 0 && y < 0) { page--; y += height(page) + gap }
        var rest = -y; var q = page
        while (q < count && rest < room) { rest += height(q) + gap; q++ }
        val over = room - rest
        if (over > 0) { y -= over; while (page > 0 && y < 0) { page--; y += height(page) + gap } }
        y = y.coerceAtLeast(0f)
        if (page > place.part) count((place.part..<page).toList())
        down = y / height(page)
        val p = part(page, trim)
        val to = Place(page, ((p.top + (p.bottom - p.top) * down.coerceAtMost(1f)) * WHOLE).toInt().let { if (y == 0f) 0 else it })
        downAt = to
        put(to)
        if (over > room * .02f && by > 0 && !ended) end()
    }

    // Where you are

    override fun far(p: Place): Double = ((p.part + p.at / WHOLE.toDouble()) / count).coerceIn(0.0, 1.0)
    override fun label(p: Place): String = "Page ${p.part + 1}"
    override fun placeAt(share: Float): Place = Place((share * count + .001f).toInt().coerceIn(0, count - 1))
    override fun titleAt(share: Float): String? = chapter(placeAt(share).part)?.title
    override val chapterTitle: String? get() = chapter()?.title
    private fun chapter(page: Int = spread().last()): PdfLine? = toc.lastOrNull { it.page <= page }
    override fun chapterStart(dir: Int): Place? = spread().let { s -> if (dir > 0) toc.firstOrNull { it.page > s.last() } else toc.lastOrNull { it.page < s.first() } }?.let { Place(it.page) }
    override fun contents(): List<ContentsLine> { val here = chapter(); return toc.map { l -> ContentsLine(l.title, l.depth, "${l.page + 1}", l === here) { jump(Place(l.page)) } } }

    /** The page the chapter ends before. Null when there are no chapters. */
    private fun chapterEnd(): Int? = chapter()?.let { c -> toc.firstOrNull { it.page > spread().last() && it.depth <= c.depth }?.page ?: count }
    fun pagesLeft(): Int? = chapterEnd()?.let { (it - spread().last() - 1).coerceAtLeast(0) }
    private fun minutes(until: Int): Int = pace.minutes(((place.part..<until).sumOf { sheets[it]?.letters?.toDouble()?.takeIf { hasText } ?: average } * 1.0).toLong())
    fun minutesLeft(): Int? = chapterEnd()?.let(::minutes)
    fun bookMinutesLeft(): Int = minutes(count)
    override val left: String get() = listOfNotNull(minutesLeft()?.let { ReadingPace.words(it) + " left in chapter" }, ReadingPace.words(bookMinutesLeft()) + if (chapterEnd() == null) " left in book" else " in book").joinToString(", ")

    // Words

    /** Words that were picked on [page], and the spots at both ends of them. */
    class Picked(val page: Int, val piece: PdfText.Piece, val from: Offset, val to: Offset, val mark: String? = null)
    var selected by mutableStateOf<Picked?>(null)
    /** What was looked for, marked on its page. */
    var found by mutableStateOf<Pair<Int, PdfHit>?>(null)
    override fun unselect(): Boolean = (selected != null).also { selected = null }
    override val picked: String? get() = selected?.piece?.text

    suspend fun pick(page: Int, a: Offset, b: Offset): Boolean {
        val p = ask { pick(page, a, b) } ?: return false
        if (p.lines.isEmpty()) return false
        selected = picked(page, p)
        return true
    }
    private fun picked(page: Int, p: PdfText.Piece, mark: String? = null) = Picked(page, p, p.lines.first().let { Offset(it.left + .001f, (it.top + it.bottom) / 2) }, p.lines.last().let { Offset(it.right - .001f, (it.top + it.bottom) / 2) }, mark)
    fun pick(m: Mark) { selected = picked(m.part, PdfText.Piece(m.text, m.boxes), m.id) }

    override suspend fun search(words: String, found: (List<Hit>) -> Unit, far: suspend (Int) -> Boolean) {
        for (i in 0..<count) {
            val hits = ask { search(i, words) }.orEmpty()
            val label = listOfNotNull(chapter(i)?.title, "Page ${i + 1}").joinToString(" · ")
            if (hits.isNotEmpty()) found(hits.map { h -> Hit(h.around, h.from, h.length, label) { jump(Place(i, h.boxes.firstOrNull()?.let { ((it.top - .12f).coerceAtLeast(0f) * WHOLE).toInt() } ?: 0)); this.found = i to h } })
            if (!far((i + 1) * 100 / count)) return
        }
    }

    // Marks

    override val bookmark: Mark? get() = spread().let { s -> marks.firstOrNull { it.kind == Mark.Kind.BOOKMARK && it.part in s } }
    override fun toggleBookmark() {
        bookmark?.let { return remove(it) }
        val p = Place(place.part)
        add(Mark(newId(), p.part, 0, text = sheets[p.part]?.start.orEmpty(), far = far(p), made = host.now()))
    }
    override val pickedMark: Mark? get() = selected?.let { s -> marks.firstOrNull { it.kind != Mark.Kind.BOOKMARK && it.part == s.page && (it.id == s.mark || s.mark == null && it.text == s.piece.text && it.boxes.firstOrNull()?.let { b -> kotlin.math.abs(b.top - s.piece.lines[0].top) < .01f && kotlin.math.abs(b.left - s.piece.lines[0].left) < .01f } == true) } }
    override fun mark(kind: Mark.Kind): Mark? {
        val s = selected ?: return null
        val from = (s.piece.lines.first().top * WHOLE).toInt()
        val m = pickedMark?.copy(kind = kind, at = host.now()) ?: Mark(newId(), s.page, from, from + 1, kind, s.piece.text, far = far(Place(s.page, from)), made = host.now(), boxes = s.piece.lines)
        add(m)
        return m
    }

    private companion object { const val STARTED = 3; const val WHOLE = 10_000f }
}
