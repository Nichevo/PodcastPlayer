package app.podcastplayer.pc.player

import androidx.compose.ui.geometry.Offset
import app.podcastplayer.core.reader.BookFile
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.MarkBox
import app.podcastplayer.core.reader.PageInk
import app.podcastplayer.core.reader.PdfLine
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.reader.Hit
import app.podcastplayer.reader.PdfReader
import app.podcastplayer.reader.ReaderHost
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcPdfTest {
    private val file = File.createTempFile("pages", ".pdf")
    @AfterTest fun clean() { file.delete() }

    /** Pages of 400 by 600 with their words from 100 in and 100 down, and two chapters. */
    private fun make(count: Int = 12, lines: List<String> = listOf("The light-", "house keeper went out", "at dawn to the café."), last: String = "Page number ") {
        PDDocument().use { doc ->
            val outline = PDDocumentOutline()
            repeat(count) { i ->
                val page = PDPage(PDRectangle(400f, 600f)).also(doc::addPage)
                PDPageContentStream(doc, page).use { c ->
                    c.beginText(); c.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 16f); c.setLeading(24f); c.newLineAtOffset(100f, 500f)
                    (if (last.isEmpty()) lines else lines + "$last${i + 1}").forEach { c.showText(it); c.newLine() }
                    c.endText()
                }
                if (i == 2 || i == 7) outline.addLast(PDOutlineItem().apply { title = "Chapter ${if (i == 2) "One" else "Two"}"; destination = PDPageFitDestination().also { it.page = page } })
            }
            doc.documentCatalog.documentOutline = outline
            doc.save(file)
        }
    }

    private object Host : ReaderHost {
        override val device = "PC"; override val touch = false
        var time = 1_000L
        override fun font(f: ReaderLook.Font): FontFamily = FontFamily.Default
        override fun picture(bytes: ByteArray, width: Int, height: Int): ImageBitmap? = null
        override fun copy(text: String) {}
        override fun browse(url: String) {}
        override fun fetch(url: String): String? = null
        override fun today() = "2026-12-29"
        override fun now() = time
    }
    private fun reader(pdf: PcPdf, start: BookReading = BookReading(), onStart: () -> Unit = {}) = PdfReader(pdf, pdf.contents, "x", "A book", start, ReadingPace(), Host, onStart) { _, _ -> }.also { runBlocking { it.prepare() } }

    @Test fun readsWordsAndContents() {
        make()
        assertTrue(BookFile.isPdf(file))
        PcPdf(file).use { pdf ->
            assertEquals(12, pdf.count)
            assertEquals(400f, pdf.size(0).width)
            assertEquals(listOf(PdfLine("Chapter One", 2), PdfLine("Chapter Two", 7)), pdf.contents)
            // One word, across the lines of the page.
            val word = assertNotNull(pdf.pick(0, Offset(105f / 400, 121f / 600), Offset(105f / 400, 121f / 600)))
            assertEquals("house", word.text)
            assertTrue(word.lines.single().let { it.left in .24f..<.26f && it.top in .17f..<.21f && it.bottom in .2f..<.22f })
            // Whole words, whichever way the mouse went; the split word is one again.
            val a = Offset(140f / 400, 97f / 600); val b = Offset(115f / 400, 145f / 600)
            val some = assertNotNull(pdf.pick(0, a, b))
            assertEquals("The lighthouse keeper went out at dawn", pdf.pick(0, Offset(110f / 400, 97f / 600), Offset(140f / 400, 145f / 600))!!.text)
            assertEquals(some.text, pdf.pick(0, b, a)!!.text)
            assertEquals(3, some.lines.size)
            assertNull(pdf.pick(0, Offset(.5f, .9f), Offset(.5f, .9f)))
            assertEquals(1, pdf.search(3, "CAFE").size)
            assertEquals("out at", pdf.search(3, "out at").single().let { it.around.substring(it.from, it.from + it.length) })
        }
    }

    @Test fun givesTheLibraryACoverAndPages() {
        make()
        val big = File.createTempFile("big", ".jpg"); val small = File.createTempFile("small", ".jpg")
        assertEquals(12, EbookScan.read(file)!!.pages)
        assertTrue(EbookScan.cover(file, big, small))
        assertEquals(600, javax.imageio.ImageIO.read(big).height)
        // An empty first page is no cover.
        make(lines = emptyList(), last = ""); assertFalse(EbookScan.cover(file, big, small))
        big.delete(); small.delete()
    }

    @Test fun cutsTheWhiteEdges() {
        make(lines = List(14) { "Words on a line" })
        PcPdf(file).use { pdf ->
            val r = reader(pdf)
            val p = r.part(4, trim = true)
            assertTrue(p.left in .2f..<.25f && p.right in .5f..<.8f && p.top in .1f..<.16f, "$p")
            assertEquals(PageInk.ALL, r.part(4, trim = false))
            // Its own ink always shows.
            assertEquals(.05f - .012f, PageInk.cut(MarkBox(.05f, .2f, .9f, .9f), MarkBox(.2f, .1f, .8f, .8f)).left, .0001f)
        }
    }

    @Test fun turnsPagesAndKeepsMarks() = runBlocking {
        make()
        PcPdf(file).use { pdf ->
            var started = 0
            val r = reader(pdf, onStart = { started++ })
            assertNull(r.chapterTitle)
            r.two = true
            assertEquals(listOf(0), r.spread()); assertEquals(listOf(1, 2), r.next(1)); assertEquals(listOf(11), r.spread(11))
            repeat(3) { Host.time += 30_000; r.turn(1) }
            assertEquals(Place(5), r.place); assertEquals("Chapter One", r.chapterTitle); assertEquals(1, started)
            assertEquals(Place(7), r.chapterStart(1)); assertEquals(0, r.pagesLeft())
            assertEquals(Place(5), r.placeAt(r.far(r.place).toFloat()))
            r.turn(-1); assertEquals(Place(3), r.place)

            assertTrue(r.pick(3, Offset(105f / 400, 121f / 600), Offset(105f / 400, 121f / 600)))
            val m = assertNotNull(r.mark(Mark.Kind.GREEN))
            assertEquals("house", m.text); assertEquals(1, m.boxes.size)
            assertEquals(m.id, r.pickedMark?.id)
            assertEquals(m.id, r.mark(Mark.Kind.BLUE)!!.id)
            r.toggleBookmark(); assertNotNull(r.bookmark); r.turn(1); assertNull(r.bookmark)
            assertTrue("Page 4: “house”" in r.marksText(), r.marksText())

            val hits = ArrayList<Hit>()
            r.search("Page number 9", { hits += it }) { true }
            assertEquals("Chapter Two · Page 9", hits.single().label)
            hits.single().go(); assertEquals(8, r.place.part); r.goBack(); assertEquals(5, r.place.part)
        }
    }

    @Test fun scrollsFromPageToPage() {
        make()
        PcPdf(file).use { pdf ->
            val r = reader(pdf)
            fun by(d: Float) = r.scroll(d, trim = false, gap = 10f, room = 500f) { 600f }
            by(650f); assertEquals(1, r.place.part); assertEquals(40f / 600, r.down, .001f)
            by(-100f); assertEquals(0, r.place.part); assertEquals(550f / 600, r.down, .001f)
            by(-5000f); assertEquals(Place(0, 0), r.place)
            by(610f * 12 - 510f); assertFalse(r.ended)
            by(100f); assertTrue(r.ended); assertEquals(11, r.place.part)
            // Opened again at the same spot.
            val again = reader(pdf, r.reading); again.settle(false); assertEquals(r.down, again.down, .001f)
        }
    }
}
