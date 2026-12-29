package app.podcastplayer.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.reader.Align
import app.podcastplayer.core.reader.Block
import app.podcastplayer.core.reader.Part
import app.podcastplayer.core.reader.Span
import kotlin.math.roundToInt

/** Everything that decides where lines and pages end. Sizes in pixels. */
data class PageShape(
    val width: Int, val height: Int, /** One letter m. */ val em: Float, val font: FontFamily, val size: TextUnit, val lines: Float, val justify: Boolean, val hyphens: Boolean, val link: Color, val language: String?,
)

/** A paragraph or picture, measured. */
class Piece(val block: Block, val text: TextLayoutResult?, val marker: TextLayoutResult?, val left: Float, val width: Float, val height: Float, /** Room above it, when it isn't the first on a page. */ val above: Float) {
    val lines: Int get() = text?.lineCount ?: 1
    fun top(line: Int): Float = text?.getLineTop(line) ?: 0f
    fun bottom(line: Int): Float = text?.getLineBottom(line) ?: height
}

/** Some lines of a piece, standing at [y] on a page. */
class Slice(val piece: Piece, val first: Int, val last: Int, val y: Float) {
    val height: Float get() = piece.bottom(last) - piece.top(first)
    val start: Int get() = piece.block.at + (piece.text?.getLineStart(first) ?: 0)
    val end: Int get() = piece.block.at + (piece.text?.getLineEnd(last) ?: piece.block.text.length)
    /** How far down the piece would start if it were all there. */
    val origin: Float get() = y - piece.top(first)
}

class Page(val slices: List<Slice>) {
    val start: Int get() = slices.firstOrNull()?.start ?: 0
    val end: Int get() = slices.lastOrNull()?.end ?: 0
}

/** A part of the book, cut into pages. */
class Laid(val part: Part, val pieces: List<Piece>, val pages: List<Page>) {
    /** Where each piece starts when it's one long page. */
    val tops: FloatArray = FloatArray(pieces.size + 1).also { t -> var y = 0f; pieces.forEachIndexed { i, p -> if (i > 0) y += p.above; t[i] = y; y += p.height }; t[pieces.size] = y }
    val height: Float get() = tops.last()

    /** The page with this letter. */
    fun page(at: Int): Int { var i = pages.binarySearch { it.start.compareTo(at) }; if (i < 0) i = -i - 2; return i.coerceIn(0, maxOf(pages.lastIndex, 0)) }

    /** How far down the long page this letter is, and the letter that's there. */
    fun down(at: Int): Float {
        if (pieces.isEmpty()) return 0f
        val i = part.block(at)
        val p = pieces[i]
        return tops[i] + (p.text?.let { t -> t.getLineTop(t.getLineForOffset((at - p.block.at).coerceIn(0, p.block.text.length))) } ?: 0f)
    }
    fun letter(y: Float): Int {
        if (pieces.isEmpty()) return 0
        val i = tops.asList().subList(0, pieces.size).binarySearch { it.compareTo(y) }.let { if (it >= 0) it else maxOf(-it - 2, 0) }
        val p = pieces[i]
        // Just below a paragraph: the next one is what's at the top of the screen.
        if (y - tops[i] >= p.height && i + 1 < pieces.size) return pieces[i + 1].block.at
        return p.block.at + (p.text?.let { t -> t.getLineStart(t.getLineForVerticalPosition(y - tops[i] + 1f)) } ?: 0)
    }

    /** The slices to draw of the long page between [from] and [to], with [from] at the top. */
    fun slices(from: Float, to: Float): List<Slice> = pieces.indices.filter { tops[it] + pieces[it].height > from && tops[it] < to }.map { Slice(pieces[it], 0, pieces[it].lines - 1, tops[it] - from) }
}

object Pages {
    /** The words of a paragraph with their looks. */
    fun words(b: Block, s: PageShape): AnnotatedString {
        if (b.spans.isEmpty()) return AnnotatedString(b.text)
        return AnnotatedString(b.text, b.spans.filter { it.from < it.to }.map { p ->
            fun has(f: Int) = p.style and f != 0
            val small = if (has(Span.UP) || has(Span.DOWN)) p.size.coerceAtMost(.75f) else p.size
            AnnotatedString.Range(SpanStyle(
                color = if (p.link != null) s.link else Color.Unspecified, fontSize = if (small != 1f) small.em else TextUnit.Unspecified,
                fontWeight = if (has(Span.BOLD)) FontWeight.Bold else null, fontStyle = if (has(Span.ITALIC)) FontStyle.Italic else null, fontFamily = if (has(Span.MONO)) FontFamily.Monospace else null,
                fontFeatureSettings = if (has(Span.SMALL_CAPS)) "smcp" else null, baselineShift = if (has(Span.UP)) BaselineShift(.35f) else if (has(Span.DOWN)) BaselineShift(-.15f) else null,
                textDecoration = listOfNotNull(TextDecoration.Underline.takeIf { has(Span.UNDERLINE) }, TextDecoration.LineThrough.takeIf { has(Span.STRIKE) }).takeIf { it.isNotEmpty() }?.let { TextDecoration.combine(it) },
            ), p.from, p.to)
        })
    }

    private fun style(b: Block, s: PageShape): TextStyle {
        val head = b.kind == Block.Kind.HEADING
        val size = if (head) s.size * when (b.level) { 1 -> 1.5f; 2 -> 1.35f; 3 -> 1.2f; else -> 1.08f } else s.size
        // With few words on a line the gaps get too wide.
        val justify = s.justify && s.width > s.em * 13
        val align = when (b.align) {
            Align.CENTER -> TextAlign.Center; Align.END -> TextAlign.End; Align.START -> if (justify && !head && b.text.length > 200) TextAlign.Justify else TextAlign.Start
            else -> if (justify && !head && !b.keepSpaces && b.text.length > 110) TextAlign.Justify else TextAlign.Start
        }
        return TextStyle(
            fontFamily = s.font, fontSize = size, lineHeight = size * (if (head) minOf(s.lines, 1.25f) else s.lines), textAlign = align,
            textIndent = if (b.indent != 0f && !head && align != TextAlign.Center && align != TextAlign.End) TextIndent(firstLine = b.indent.coerceAtLeast(0f).em) else null,
            hyphens = if (s.hyphens && !head && align == TextAlign.Justify) Hyphens.Auto else Hyphens.None, lineBreak = if (head) LineBreak.Heading else LineBreak.Paragraph,
            localeList = s.language?.let { runCatching { LocaleList(it) }.getOrNull() },
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
    }

    /** Measures every paragraph. Takes a moment: not for the screen's own thread. [picture] gives the size of a picture, [check] stops when it's no longer needed. */
    fun lay(part: Part, s: PageShape, measurer: TextMeasurer, picture: (String) -> Pair<Int, Int>?, check: () -> Unit = {}): Laid {
        val line = s.em * s.lines
        val pieces = ArrayList<Piece>(part.blocks.size)
        var last = 0f
        for (b in part.blocks) {
            check()
            // Room between paragraphs in lines: books often ask for more than a small screen has.
            val above = maxOf(last, b.before).coerceAtMost(3f) * s.em * if (b.kind == Block.Kind.HEADING) 1.3f else 1f
            last = if (b.kind == Block.Kind.HEADING) maxOf(b.after, .9f) else b.after
            val left = (b.left * s.em).coerceAtMost(s.width * .3f)
            when (b.kind) {
                Block.Kind.RULE -> pieces += Piece(b, null, null, 0f, s.width.toFloat(), line, above)
                Block.Kind.IMAGE -> {
                    val (w, h) = b.image?.let(picture) ?: (0 to 0)
                    if (w == 0) { pieces += Piece(b, null, null, 0f, 0f, 0f, 0f); continue }
                    // Small pictures keep their size (a web pixel is about a sixteenth of a letter), large ones fit the page.
                    val scale = minOf(s.em / 16f, s.width.toFloat() / w, s.height.toFloat() / h)
                    pieces += Piece(b, null, null, (s.width - w * scale) / 2, w * scale, h * scale, above)
                }
                else -> {
                    val st = style(b, s)
                    val room = (s.width - left).roundToInt().coerceAtLeast(40)
                    val t = measurer.measure(words(b, s), st, constraints = Constraints(minWidth = room, maxWidth = room), skipCache = true)
                    val m = b.marker?.let { measurer.measure(it, st.copy(textAlign = TextAlign.Start, textIndent = null, hyphens = Hyphens.None), maxLines = 1, softWrap = false, skipCache = true) }
                    pieces += Piece(b, t, m, left, room.toFloat(), t.size.height.toFloat(), above)
                }
            }
        }
        return Laid(part, pieces, cut(pieces, s.height.toFloat()))
    }

    /** Deals the lines out over pages of [height]. */
    fun cut(pieces: List<Piece>, height: Float): List<Page> {
        val pages = ArrayList<Page>()
        var page = ArrayList<Slice>()
        var y = 0f
        fun turn() { if (page.isNotEmpty()) pages += Page(page); page = ArrayList(); y = 0f }
        pieces.forEachIndexed { i, p ->
            if (p.block.newPage) turn()
            if (page.isNotEmpty()) y += p.above
            var first = 0
            val n = p.lines
            // A heading needs the start of its text below it on the same page.
            if (p.block.kind == Block.Kind.HEADING && page.isNotEmpty()) {
                var need = p.height
                var k = i + 1
                while (k < pieces.size && pieces[k].block.kind == Block.Kind.HEADING && k < i + 4) { need += pieces[k].above + pieces[k].height; k++ }
                pieces.getOrNull(k)?.let { need += it.above + it.bottom(minOf(1, it.lines - 1)) }
                if (y + need > height && need < height) turn()
            }
            while (first < n) {
                var last = first - 1
                while (last + 1 < n && y + p.bottom(last + 1) - p.top(first) <= height + .5f) last++
                if (last < first) {
                    if (page.isNotEmpty()) { turn(); continue }
                    // Taller than a page: it's cut off rather than lost.
                    last = first
                }
                // No single line of a paragraph alone at the bottom or at the top of the next page.
                if (last < n - 1) {
                    if (last == n - 2 && last - first >= 1 && n > 2) last--
                    if (first == 0 && last == 0 && page.isNotEmpty() && n > 1) { turn(); continue }
                }
                page += Slice(p, first, last, y)
                y += p.bottom(last) - p.top(first)
                first = last + 1
                if (first < n) turn()
            }
        }
        turn()
        return pages.ifEmpty { listOf(Page(emptyList())) }
    }
}

/** The letter of the part under [at], or null beside the text. [origin] is where the page's corner is. */
fun List<Slice>.letter(at: Offset, near: Boolean): Int? {
    val s = filter { it.piece.text != null }.minByOrNull { val d = if (at.y < it.y) it.y - at.y else if (at.y > it.y + it.height) at.y - it.y - it.height else 0f; d } ?: return null
    if (!near && (at.y < s.y || at.y > s.y + s.height)) return null
    val t = s.piece.text!!
    val inside = Offset(at.x - s.piece.left, at.y.coerceIn(s.y, s.y + s.height - 1f) - s.origin)
    if (!near) { val l = t.getLineForVerticalPosition(inside.y); if (inside.x < t.getLineLeft(l) - 20 || inside.x > t.getLineRight(l) + 20) return null }
    return s.piece.block.at + t.letter(inside)
}

/** Where letter [at] stands: its place against the page's corner. */
fun List<Slice>.spot(at: Int, end: Boolean = false): Rect? {
    val s = firstOrNull { it.piece.text != null && if (end) at in it.start + 1..it.end else at in it.start..<maxOf(it.end, it.start + 1) } ?: return null
    return s.piece.text!!.cursor((at - s.piece.block.at).coerceIn(0, s.piece.block.text.length), end).translate(s.piece.left, s.origin)
}
