package app.podcastplayer.core.reader

import kotlin.math.abs

/** The words on a page of a PDF, and where each letter stands: [boxes] has one for every letter of [text], or null for a gap. */
class PdfText(val text: String, val boxes: List<MarkBox?>) {
    /** Some words of the page, and the lines they stand on. */
    class Piece(val text: String, val lines: List<MarkBox>)

    /** The whole words from one spot to another, whichever comes first; one word when they are the same. Null when there are none near. */
    fun pick(ax: Float, ay: Float, bx: Float, by: Float): Piece? {
        val one = ax == bx && ay == by
        val a = letter(ax, ay, one) ?: return null
        val b = if (one) a else letter(bx, by, false) ?: return null
        var from = minOf(a, b); var to = maxOf(a, b) + 1
        if (inside(text[from])) while (from > 0 && inside(text[from - 1])) from-- else if (one) return null
        if (inside(text[to - 1])) while (to < text.length && inside(text[to])) to++
        while (from < to && one && !text[from].isLetterOrDigit()) from++
        while (to > from && one && !text[to - 1].isLetterOrDigit()) to--
        return if (to > from) piece(from, to) else null
    }

    fun piece(from: Int, to: Int): Piece = Piece(clean(text.substring(from, to)), lines(from, to))

    /** The letter at a spot, or the nearest one unless it has to be [close]. */
    private fun letter(x: Float, y: Float, close: Boolean): Int? {
        var best: Int? = null
        var least = if (close) .03f else Float.MAX_VALUE
        boxes.forEachIndexed { i, b ->
            if (b == null || text[i].isWhitespace()) return@forEachIndexed
            val dx = maxOf(b.left - x, x - b.right, 0f); val dy = maxOf(b.top - y, y - b.bottom, 0f)
            // The line counts for more than how far along it is.
            val far = dx + dy * 6 + abs((b.left + b.right) / 2 - x) * .01f
            if (far < least) { least = far; best = i }
        }
        return best
    }

    /** One box for each line, not one for each letter. */
    fun lines(from: Int, to: Int): List<MarkBox> {
        val out = ArrayList<MarkBox>()
        for (i in from..<to) {
            val b = boxes[i] ?: continue
            val l = out.lastOrNull()
            val same = l != null && minOf(l.bottom, b.bottom) - maxOf(l.top, b.top) > (b.bottom - b.top) * .4f && b.right > l.left && b.left < l.right + .12f
            if (same) out[out.lastIndex] = MarkBox(minOf(l.left, b.left), minOf(l.top, b.top), maxOf(l.right, b.right), maxOf(l.bottom, b.bottom)) else out += b
        }
        return out
    }

    fun search(page: Int, words: String): List<Found> = Epub.search(text.replace('\n', ' '), page, words)

    companion object {
        private fun inside(c: Char) = c.isLetterOrDigit() || c == '’' || c == '\'' || c == '-'

        /** Words as you'd type them: a word that was split at the end of a line in one piece, and no line breaks. */
        fun clean(s: String): String = s.replace("\r", "").replace(Regex("""(?<=\p{L})[-\u00AD\u0002]\n(?=\p{Ll})"""), "").replace(Regex("""\s+"""), " ").trim()
    }
}

/** The parts of pages that have something on them. */
object PageInk {
    val ALL = MarkBox(0f, 0f, 1f, 1f)

    /** Where the ink is, in a small picture of a page: its colours by rows, as 0xRRGGBB. */
    fun of(pixels: IntArray, width: Int, height: Int): MarkBox {
        if (width < 8 || height < 8) return ALL
        val light = IntArray(width * height) { i -> pixels[i].let { ((it shr 16 and 255) * 3 + (it shr 8 and 255) * 6 + (it and 255)) / 10 } }
        // Paper that was photographed isn't quite white.
        val counts = IntArray(256).also { c -> light.forEach { c[it]++ } }
        var paper = 255; var seen = 0
        while (paper > 0 && seen + counts[paper] < light.size * .2f) seen += counts[paper--]
        fun ink(i: Int) = (paper - 25 - light[i]).coerceAtLeast(0)
        val rows = IntArray(height); val columns = IntArray(width)
        for (y in 0..<height) for (x in 0..<width) { val d = ink(y * width + x); rows[y] += d; columns[x] += d }
        fun first(a: IntArray) = a.indexOfFirst { it > 60 }
        val l = first(columns); val t = first(rows)
        if (l < 0 || t < 0) return ALL
        val r = columns.indexOfLast { it > 60 } + 1; val b = rows.indexOfLast { it > 60 } + 1
        return MarkBox(l.toFloat() / width, t.toFloat() / height, r.toFloat() / width, b.toFloat() / height)
    }

    /** The middle one of each side, so that a page with a picture to its edges doesn't count. */
    fun usual(all: List<MarkBox>): MarkBox? {
        if (all.isEmpty()) return null
        fun mid(f: (MarkBox) -> Float) = all.map(f).sorted()[all.size / 2]
        return MarkBox(mid { it.left }, mid { it.top }, mid { it.right }, mid { it.bottom })
    }

    /** What to show of a page: the same part as of the others, and always all of its own ink. */
    fun cut(own: MarkBox, usual: MarkBox?): MarkBox {
        val u = usual ?: own
        val edge = .012f
        val b = MarkBox((minOf(own.left, u.left) - edge).coerceAtLeast(0f), (minOf(own.top, u.top) - edge).coerceAtLeast(0f), (maxOf(own.right, u.right) + edge).coerceAtMost(1f), (maxOf(own.bottom, u.bottom) + edge).coerceAtMost(1f))
        return if (b.right - b.left < .3f || b.bottom - b.top < .3f) ALL else b
    }
}
