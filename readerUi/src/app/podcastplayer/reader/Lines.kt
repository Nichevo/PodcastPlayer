package app.podcastplayer.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign

// On lines with a straight right edge Android draws the letters in one place and says they're in
// another: it forgets how much the spaces were stretched. These add that. On the PC there's nothing to add.

/** How much wider each space of a line is drawn than Android says. */
private fun TextLayoutResult.stretch(line: Int): Float {
    if (layoutInput.style.textAlign != TextAlign.Justify || line == lineCount - 1) return 0f
    val text = layoutInput.text.text
    val a = getLineStart(line); val b = getLineEnd(line, visibleEnd = true)
    if (b - a < 2 || getParagraphDirection(a) == ResolvedTextDirection.Rtl) return 0f
    val spaces = (a..<b).count { text[it] == ' ' }
    if (spaces == 0) return 0f
    return ((getLineRight(line) - plainEnd(line)) / spaces).let { if (it > .3f) it else 0f }
}

/** Where a line would end without stretching. A word that was broken has a hyphen there that isn't in the text, and Android gives the end of the page for its last letter. */
private fun TextLayoutResult.plainEnd(line: Int): Float {
    val b = getLineEnd(line, visibleEnd = true)
    return if (broken(line)) getHorizontalPosition(b - 1, true) + layoutInput.run { density.run { style.fontSize.toPx() } } * .87f else getBoundingBox(b - 1).right
}
private fun TextLayoutResult.broken(line: Int): Boolean { val text = layoutInput.text.text; val b = getLineEnd(line); return b in 1..<text.length && text[b].isLetter() && text[b - 1].isLetter() }

/** Where a letter begins on [line], which it's on or right behind. */
private fun TextLayoutResult.x(at: Int, line: Int, stretch: Float): Float {
    val a = getLineStart(line)
    val end = getLineEnd(line, visibleEnd = true)
    val i = at.coerceIn(a, end)
    val plain = if (i == end && end > a) { if (broken(line)) return getLineRight(line); getBoundingBox(end - 1).right } else getHorizontalPosition(i, true)
    if (stretch == 0f) return plain
    val text = layoutInput.text.text
    return plain + stretch * (a..<i).count { text[it] == ' ' }
}

/** The boxes behind the letters from [from] to [to], one for each line. */
internal fun TextLayoutResult.boxes(from: Int, to: Int): List<Rect> {
    if (to <= from) return emptyList()
    return (getLineForOffset(from)..getLineForOffset(to - 1)).mapNotNull { l ->
        val s = stretch(l)
        val x1 = x(maxOf(from, getLineStart(l)), l, s); val x2 = x(minOf(to, getLineEnd(l)), l, s)
        if (x1 == x2) null else Rect(minOf(x1, x2), getLineTop(l), maxOf(x1, x2), getLineBottom(l))
    }
}

/** The line to draw at one end of a selection. The [end] of one stays on the line of its last letter. */
internal fun TextLayoutResult.cursor(at: Int, end: Boolean): Rect {
    val l = getLineForOffset(if (end && at > 0) at - 1 else at)
    val x = x(at, l, stretch(l))
    return Rect(x, getLineTop(l), x, getLineBottom(l))
}

/** The letter under [p], or the nearest. */
internal fun TextLayoutResult.letter(p: Offset): Int {
    val l = getLineForVerticalPosition(p.y)
    val s = stretch(l)
    if (s == 0f) return getOffsetForPosition(p)
    var low = getLineStart(l); var high = getLineEnd(l, visibleEnd = true)
    while (high - low > 1) { val mid = (low + high) / 2; if (x(mid, l, s) <= p.x) low = mid else high = mid }
    return if (p.x - x(low, l, s) <= x(high, l, s) - p.x) low else high
}
