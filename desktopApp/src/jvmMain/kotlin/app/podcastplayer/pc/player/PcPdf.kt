package app.podcastplayer.pc.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.podcastplayer.core.reader.MarkBox
import app.podcastplayer.core.reader.PageInk
import app.podcastplayer.core.reader.PdfLine
import app.podcastplayer.core.reader.PdfText
import app.podcastplayer.reader.PdfHit
import app.podcastplayer.reader.PdfLink
import app.podcastplayer.reader.PdfPages
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.rendering.RenderDestination
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException

/** A PDF file on the PC. */
class PcPdf(file: File) : PdfPages {
    private val doc: PDDocument = try { Loader.loadPDF(file) } catch (_: InvalidPasswordException) { throw IOException("it's locked with a password.") }
    private val renderer = PDFRenderer(doc).apply {
        isSubsamplingAllowed = true
        renderingHints = RenderingHints(mapOf(RenderingHints.KEY_ANTIALIASING to RenderingHints.VALUE_ANTIALIAS_ON, RenderingHints.KEY_INTERPOLATION to RenderingHints.VALUE_INTERPOLATION_BICUBIC, RenderingHints.KEY_RENDERING to RenderingHints.VALUE_RENDER_QUALITY, RenderingHints.KEY_STROKE_CONTROL to RenderingHints.VALUE_STROKE_PURE))
    }
    override val count: Int = doc.numberOfPages.also { if (it == 0) throw IOException("it has no pages.") }
    override val title: String = doc.documentInformation?.title.orEmpty().trim()
    override val author: String = doc.documentInformation?.author.orEmpty().trim()

    @Synchronized override fun size(page: Int): Size { val p = doc.getPage(page); val b = p.cropBox; return if (p.rotation % 180 == 0) Size(b.width, b.height) else Size(b.height, b.width) }

    override fun draw(page: Int, part: MarkBox, width: Int, height: Int): ImageBitmap = image(page, part, width, height).toComposeImageBitmap()
    @Synchronized private fun image(page: Int, part: MarkBox, width: Int, height: Int): BufferedImage {
        val size = size(page)
        val x = width / ((part.right - part.left) * size.width); val y = height / ((part.bottom - part.top) * size.height)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().run {
            color = Color.WHITE; background = Color.WHITE; fillRect(0, 0, width, height)
            translate(-part.left * size.width * x.toDouble(), -part.top * size.height * y.toDouble())
            renderer.renderPageToGraphics(page, this, x, y, RenderDestination.VIEW)
            dispose()
        }
        return image
    }

    private val read = object : LinkedHashMap<Int, PdfText>(16, .75f, true) { override fun removeEldestEntry(e: Map.Entry<Int, PdfText>) = size > 12 }
    @Synchronized private fun letters(page: Int): PdfText = read.getOrPut(page) { Letters(size(page)).of(doc, page) }
    override fun text(page: Int): String = letters(page).text
    override fun search(page: Int, words: String): List<PdfHit> = letters(page).let { t -> t.search(page, words).map { f -> PdfHit(f.around, f.from, f.length, t.lines(f.place.at, f.place.at + f.length)) } }
    override fun pick(page: Int, a: Offset, b: Offset): PdfText.Piece? = letters(page).pick(a.x, a.y, b.x, b.y)

    @Synchronized override fun links(page: Int): List<PdfLink> {
        val p = doc.getPage(page)
        val size = size(page)
        // Only pages that stand upright: their links are where the file says.
        if (p.rotation != 0) return emptyList()
        return p.annotations.filterIsInstance<PDAnnotationLink>().mapNotNull { l ->
            val r = l.rectangle ?: return@mapNotNull null
            val box = MarkBox((r.lowerLeftX - p.cropBox.lowerLeftX) / size.width, 1 - (r.upperRightY - p.cropBox.lowerLeftY) / size.height, (r.upperRightX - p.cropBox.lowerLeftX) / size.width, 1 - (r.lowerLeftY - p.cropBox.lowerLeftY) / size.height)
            val action = l.action
            val to = runCatching { page(l.destination ?: (action as? PDActionGoTo)?.destination) }.getOrNull()
            val url = (action as? PDActionURI)?.uri?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") }
            if (to == null && url == null) null else PdfLink(listOf(box), to, url)
        }
    }

    private fun page(d: PDDestination?): Int? = when (d) {
        is PDPageDestination -> d.retrievePageNumber().takeIf { it in 0..<doc.numberOfPages }
        is PDNamedDestination -> page(doc.documentCatalog.findNamedDestinationPage(d))
        else -> null
    }

    val contents: List<PdfLine> by lazy {
        val out = ArrayList<PdfLine>()
        fun add(n: PDOutlineNode, depth: Int) {
            for (i: PDOutlineItem in n.children()) {
                if (out.size >= 600) return
                val to = runCatching { page(i.destination ?: (i.action as? PDActionGoTo)?.destination) }.getOrNull()
                if (to != null && !i.title.isNullOrBlank()) out += PdfLine(i.title.trim().take(200), to, depth)
                if (depth < 3) add(i, depth + 1)
            }
        }
        synchronized(this) { runCatching { doc.documentCatalog.documentOutline?.let { add(it, 0) } } }
        out
    }

    @Synchronized override fun close() = doc.close()

    /** Every letter of a page with where it stands. */
    private class Letters(private val size: Size) : PDFTextStripper() {
        private val text = StringBuilder()
        private val boxes = ArrayList<MarkBox?>()
        fun of(doc: PDDocument, page: Int): PdfText { startPage = page + 1; endPage = page + 1; getText(doc); return PdfText(text.toString(), boxes) }
        /** One gap between words, and the end of a line rather than a space. */
        private fun gap(c: Char) { if (text.isEmpty() || text.last() == '\n') return; if (text.last() == ' ') text[text.lastIndex] = c else { text.append(c); boxes.add(null) } }
        override fun writeString(s: String, places: List<TextPosition>) = places.forEach { p ->
            val high = maxOf(p.heightDir, p.fontSizeInPt * .72f).coerceIn(1f, 200f)
            val box = MarkBox(p.x / size.width, (p.y - high) / size.height, (p.x + p.width) / size.width, (p.y + high * .28f) / size.height)
            p.unicode.orEmpty().forEach { if (it.isWhitespace()) gap(' ') else { text.append(it); boxes.add(box) } }
        }
        override fun writeWordSeparator() = gap(' ')
        override fun writeLineSeparator() = gap('\n')
        override fun writeParagraphEnd() = gap('\n')
    }

    companion object {
        /** The contents of a PDF, for the phone. */
        fun contents(file: File): List<PdfLine> = PcPdf(file).use { it.contents }
        fun pages(file: File): Int = Loader.loadPDF(file).use { it.numberOfPages }
        /** The first page as a picture, unless it's empty. */
        fun cover(file: File): BufferedImage? = PcPdf(file).use { p ->
            val size = p.size(0)
            val by = 600 / maxOf(size.width, size.height)
            val w = (size.width * by).toInt().coerceAtLeast(20); val h = (size.height * by).toInt().coerceAtLeast(20)
            p.image(0, PageInk.ALL, w, h).takeIf { PageInk.of(it.getRGB(0, 0, w, h, null, 0, w), w, h) != PageInk.ALL || Color(it.getRGB(w / 2, h / 2)) != Color.WHITE }
        }
    }
}
