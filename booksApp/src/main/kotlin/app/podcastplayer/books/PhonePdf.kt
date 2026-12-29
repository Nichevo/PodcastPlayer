package app.podcastplayer.books

import android.graphics.Matrix
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.PageSelection
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import app.podcastplayer.core.reader.MarkBox
import app.podcastplayer.core.reader.PdfText
import app.podcastplayer.reader.PdfHit
import app.podcastplayer.reader.PdfLink
import app.podcastplayer.reader.PdfPages
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** A PDF file on the phone. Android draws the pages; it reads their words since version 15. */
class PhonePdf(file: File) : PdfPages {
    private val renderer = try { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) } catch (_: SecurityException) { throw IOException("it's locked with a password.") }
    override val count = renderer.pageCount
    override val title = ""
    override val author = ""
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM) private val reads = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    // One page is kept open: reading and drawing mostly go on with the same one.
    private var open: PdfRenderer.Page? = null
    private fun page(i: Int): PdfRenderer.Page = open?.takeIf { it.index == i } ?: run { open?.close(); open = null; renderer.openPage(i).also { open = it } }

    @Synchronized override fun size(page: Int) = page(page).let { Size(it.width.coerceAtLeast(1).toFloat(), it.height.coerceAtLeast(1).toFloat()) }

    @Synchronized override fun draw(page: Int, part: MarkBox, width: Int, height: Int): ImageBitmap {
        val p = page(page)
        val x = width / ((part.right - part.left) * p.width); val y = height / ((part.bottom - part.top) * p.height)
        val bitmap = createBitmap(width, height).apply { eraseColor(android.graphics.Color.WHITE) }
        p.render(bitmap, null, Matrix().apply { setScale(x, y); postTranslate(-part.left * p.width * x, -part.top * p.height * y) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap.asImageBitmap()
    }

    @Synchronized override fun text(page: Int): String = if (reads) words(page(page)) else ""
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM) private fun words(p: PdfRenderer.Page) = p.textContents.joinToString("") { it.text }.replace("\r\n", " \n")
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM) private fun PdfRenderer.Page.boxes(all: List<RectF>) = all.filter { it.width() > 0 && it.height() > 0 }.map { MarkBox(it.left / width, it.top / height, it.right / width, it.bottom / height) }

    @Synchronized override fun search(page: Int, words: String): List<PdfHit> {
        if (!reads) return emptyList()
        val p = page(page)
        val found = p.searchText(words)
        if (found.isEmpty()) return emptyList()
        val text = words(p)
        return found.map { f ->
            val at = f.textStartIndex
            // Where the words are is what counts; the words around them are only shown.
            if (!text.regionMatches(at, words, 0, words.length, ignoreCase = true)) return@map PdfHit(words, 0, words.length, p.boxes(f.bounds))
            val from = maxOf(0, at - 40).let { a -> if (a == 0) 0 else text.indexOf(' ', a).let { if (it in a..<at) it + 1 else a } }
            val to = minOf(text.length, at + words.length + 60)
            PdfHit(text.substring(from, to).replace('\n', ' '), at - from, words.length, p.boxes(f.bounds))
        }
    }

    @Synchronized override fun pick(page: Int, a: Offset, b: Offset): PdfText.Piece? = if (reads) between(page(page), a, b) else null

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun between(p: PdfRenderer.Page, a: Offset, b: Offset): PdfText.Piece? {
        fun spot(o: Offset) = SelectionBoundary(Point((o.x * p.width).roundToInt(), (o.y * p.height).roundToInt()))
        /** The same spot twice gives the word there. */
        fun word(o: Offset): PageSelection? = p.selectContent(spot(o), spot(o))?.takeIf { s -> s.selectedTextContents.any { it.text.isNotBlank() } }
        val s = if (a == b) word(a) else {
            val up = b.y < a.y - .012f || kotlin.math.abs(b.y - a.y) <= .012f && b.x < a.x
            val first = if (up) b else a; val last = if (up) a else b
            // From the start of one word to the end of the other. Between lines there is none: from the spot itself.
            val from = word(first)?.start; val to = word(last)?.stop
            p.selectContent(from ?: spot(first), to ?: spot(last))
        } ?: return null
        val text = PdfText.clean(s.selectedTextContents.joinToString("") { it.text })
        return if (text.isEmpty()) null else PdfText.Piece(text, p.boxes(s.selectedTextContents.flatMap { it.bounds }))
    }

    @Synchronized override fun links(page: Int): List<PdfLink> = if (reads) linked(page(page)) else emptyList()
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun linked(p: PdfRenderer.Page) = p.gotoLinks.map { PdfLink(p.boxes(it.bounds), it.destination.pageNumber, null) } + p.linkContents.map { PdfLink(p.boxes(it.bounds), null, it.uri.toString()) }

    @Synchronized override fun close() { runCatching { open?.close() }; open = null; renderer.close() }
}
