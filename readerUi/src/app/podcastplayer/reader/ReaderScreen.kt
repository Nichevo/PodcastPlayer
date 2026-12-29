package app.podcastplayer.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.reader.Block
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.PictureSize
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.core.reader.Span
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lines on the screen: of which part, and where their page's corner is. */
private class Shown(val part: Int, val slices: List<Slice>, val corner: Offset)

private val MARGINS = listOf(10, 18, 28, 44, 64)
private const val GAP = 48

/** A book of either kind on the screen: see [ReaderScreen]. */
@Composable
fun BookScreen(book: OpenBook, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, night: Boolean, view: ReaderView, insets: PaddingValues = PaddingValues(), bars: PaddingValues = insets, modifier: Modifier = Modifier, onClose: () -> Unit, onFinished: (Int?) -> Unit) = when (book) {
    is Reader -> ReaderScreen(book, look, onLook, host, night, view, insets, bars, modifier, onClose, onFinished)
    is PdfReader -> PdfScreen(book, look, onLook, host, night, view, insets, bars, modifier, onClose, onFinished)
    else -> {}
}

/**
 * A book on the screen, with everything around it. [insets] is what a camera hole covers, [bars]
 * what the system's bars cover once they show. [onFinished] gets the stars when a book is done, or null for none.
 */
@Composable
fun ReaderScreen(reader: Reader, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, night: Boolean, view: ReaderView, insets: PaddingValues = PaddingValues(), bars: PaddingValues = insets, modifier: Modifier = Modifier, onClose: () -> Unit, onFinished: (Int?) -> Unit) {
    val tint = Tint.of(if (night) look.night else look.paper)
    MaterialTheme(colorScheme = remember(tint) { tint.scheme() }) {
        CompositionLocalProvider(LocalContentColor provides tint.text) {
            BoxWithConstraints(modifier.fillMaxSize().background(tint.back)) {
                val wide = maxWidth >= 640.dp
                val two = look.twoPages && wide && !look.scroll
                val density = LocalDensity.current
                val fonts = LocalFontFamilyResolver.current
                val top = insets.calculateTopPadding() + 34.dp
                val bottom = insets.calculateBottomPadding() + 34.dp
                val side = MARGINS[look.margin.coerceIn(0, 4)].dp + if (wide) 14.dp else 0.dp
                val full = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                val shape = with(density) {
                    val em = look.size.sp.toPx()
                    val room = (if (two) (full.width / 2 - side.toPx() * 1.75f) else full.width - side.toPx() * 2)
                    // Lines longer than about 85 letters are tiring to read.
                    PageShape(minOf(room, em * (if (two) 36 else 38)).toInt().coerceAtLeast(100), (full.height - top.toPx() - bottom.toPx()).toInt().coerceAtLeast(100), em, host.font(look.font), look.size.sp, look.lines, look.justify, look.hyphens, tint.link, reader.book.language)
                }
                reader.two = two
                val sizes = remember(reader) { HashMap<String, Pair<Int, Int>?>() }
                LaunchedEffect(shape, reader.place.part) {
                    val set = reader.set?.takeIf { it.shape == shape } ?: Reader.Set(shape)
                    val here = reader.place.part
                    suspend fun get(i: Int) {
                        if (i !in reader.book.spine.indices || i in set.parts) return
                        set.parts[i] = withContext(Dispatchers.Default) {
                            Pages.lay(reader.book.part(i), shape, TextMeasurer(fonts, density, LayoutDirection.Ltr, 0), { n -> synchronized(sizes) { sizes.getOrPut(n) { reader.book.bytes(n)?.let { PictureSize.of(it) } } } }) { ensureActive() }
                        }
                    }
                    get(here)
                    reader.set = set
                    val l = set.parts[here]!!
                    if (l.pieces.isEmpty() && reader.next(reader.way) != null) { reader.put(Place(here + reader.way, if (reader.way > 0) 0 else Int.MAX_VALUE)); return@LaunchedEffect }
                    if (reader.place.at == Int.MAX_VALUE) reader.put(Place(here, l.pages[reader.page(l)].start)) else reader.note()
                    get(here + 1); get(here - 1)
                    set.parts.keys.filter { abs(it - here) > 2 }.forEach { set.parts.remove(it) }
                }

                val laid = reader.laid()
                if (laid == null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = tint.quiet) }
                else Pages(reader, laid, look, onLook, host, tint, view, full, with(density) { top.toPx() }, two)

                if (laid != null) Edges(reader, look, host, tint, insets, side, reader.chapterTitle ?: reader.title) {
                    when (look.footer) {
                        ReaderLook.Footer.PAGES -> if (look.scroll) ReadingPace.words(reader.minutesLeft(laid)) + " left in chapter" else reader.pagesLeft(laid).let { if (it == 0) "Last page of chapter" else if (it == 1) "1 page left in chapter" else "$it pages left in chapter" }
                        ReaderLook.Footer.TIME -> ReadingPace.words(reader.minutesLeft(laid)) + " left in chapter"
                        ReaderLook.Footer.BOOK -> ReadingPace.words(reader.bookMinutesLeft(laid)) + " left in book"
                        ReaderLook.Footer.PLACE -> reader.bookPage(laid).let { (p, n) -> "Page $p of $n" }
                        ReaderLook.Footer.NONE -> ""
                    }
                }
                TextAround(reader, look, host, view, bars)
                Around(reader, look, onLook, host, tint, night, view, bars, wide, onClose, onFinished)
            }
        }
    }
}

/** The lines above and below the page. */
@Composable
internal fun BoxScope.Edges(reader: OpenBook, look: ReaderLook, host: ReaderHost, tint: Tint, insets: PaddingValues, side: Dp, title: String, footer: () -> String) {
    val quiet = MaterialTheme.typography.labelMedium.copy(color = tint.quiet)
    Text(title, Modifier.align(Alignment.TopCenter).padding(top = insets.calculateTopPadding() + 9.dp).padding(horizontal = 78.dp), style = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (look.clock ?: host.touch) {
        val time by produceState(host.clock(), host) { while (true) { value = host.clock(); delay(10_000) } }
        Text(time, Modifier.align(Alignment.TopStart).padding(top = insets.calculateTopPadding() + 9.dp, start = maxOf(side, 14.dp)), style = quiet, maxLines = 1)
    }
    if (reader.bookmark != null) Box(Modifier.align(Alignment.TopEnd).padding(end = 18.dp)) { Pic(Icons.bookmark, "Bookmark", 26.dp, if (tint.dark) Color(0xFFB9553F) else Color(0xFFC9563C)) }
    Row(Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + 9.dp).padding(horizontal = side).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(footer(), Modifier.weight(1f), style = quiet, maxLines = 1)
        if (look.footer != ReaderLook.Footer.NONE) Text("${(reader.far(reader.place) * 100).toInt()}%", style = quiet)
    }
}

@Composable
private fun Pages(reader: Reader, laid: Laid, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, tint: Tint, view: ReaderView, full: Size, top: Float, two: Boolean) {
    val shape = reader.set!!.shape
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val gap = with(density) { GAP.dp.toPx() }
    val pictures = remember(reader) { mutableStateMapOf<String, ImageBitmap>() }
    /** How far the pages are moved while one is being turned. */
    val moved = remember(reader) { Animatable(0f) }
    val left = if (two) floatArrayOf((full.width / 2 - shape.width) / 2, full.width / 2 + (full.width / 2 - shape.width) / 2) else floatArrayOf((full.width - shape.width) / 2)

    if (look.scroll) reader.settleDown(laid)
    fun spread(l: Laid, part: Int, at: Int, x: Float): List<Shown> { val p = reader.page(l, at); return left.indices.mapNotNull { i -> l.pages.getOrNull(p + i)?.let { Shown(part, it.slices, Offset(left[i] + x, top)) } } }
    fun near(dir: Int): List<Shown> { val to = reader.next(dir) ?: return emptyList(); val l = reader.laid(to.part) ?: return emptyList(); return spread(l, to.part, to.at, dir * full.width) }
    val shown = if (!look.scroll) spread(laid, reader.place.part, reader.place.at, 0f) else buildList {
        val h = shape.height.toFloat()
        add(Shown(reader.place.part, laid.slices(reader.down, reader.down + h), Offset(left[0], top)))
        val below = laid.height + gap - reader.down
        if (below < h) reader.laid(reader.place.part + 1)?.let { n -> add(Shown(reader.place.part + 1, n.slices(0f, h - below), Offset(left[0], top + below))) }
    }
    val now by rememberUpdatedState(shown)

    // Pictures on these pages and the next.
    val names = (shown + if (look.scroll) emptyList() else near(1)).flatMap { it.slices }.filter { it.piece.block.kind == Block.Kind.IMAGE }.map { Triple(it.piece.block.image!!, it.piece.width.roundToInt(), it.piece.height.roundToInt()) }.distinct()
    LaunchedEffect(names) {
        pictures.keys.filter { k -> names.none { it.first == k } }.forEach { pictures.remove(it) }
        names.filter { it.first !in pictures && it.second > 0 }.forEach { (n, w, h) -> withContext(Dispatchers.Default) { runCatching { reader.book.bytes(n)?.let { host.picture(it, w, h) } }.getOrNull() }?.let { pictures[n] = it } }
    }

    fun turn(dir: Int, from: Float = 0f) {
        val can = reader.next(dir) != null && !reader.ended
        if (!look.animate || look.scroll || !can) { reader.turn(dir); scope.launch { moved.snapTo(0f) }; return }
        scope.launch {
            // The new page is the page now, standing where the finger left it.
            reader.turn(dir)
            moved.snapTo(dir * full.width + from)
            moved.animateTo(0f, tween(220))
        }
    }
    fun move(dir: Int) { if (look.scroll) reader.scroll(dir * shape.height * .9f, shape.height.toFloat(), gap) else turn(dir) }
    view.turn = ::move

    fun find(at: Offset, near: Boolean): Pair<Int, Int>? {
        val s = now.filter { near || at.x >= it.corner.x - 30 && at.x <= it.corner.x + shape.width + 30 }.minByOrNull { abs(at.x - it.corner.x - shape.width / 2) + if (look.scroll && (at.y < it.corner.y || it.slices.lastOrNull()?.let { l -> at.y > it.corner.y + l.y + l.height } != false)) full.width else 0f } ?: return null
        return s.slices.letter(at - s.corner, near)?.let { s.part to it }
    }
    fun word(part: Int, at: Int): Selected? {
        val t = reader.laid(part)?.part?.text ?: return null
        fun inside(c: Char) = c.isLetterOrDigit() || c == '’' || c == '\'' || c == '-'
        var a = at.coerceIn(0, maxOf(t.length - 1, 0)); var b = a
        if (t.isEmpty()) return null
        if (!inside(t[a]) && a > 0 && inside(t[a - 1])) { a--; b = a }
        if (!inside(t[a])) return null
        while (a > 0 && inside(t[a - 1])) a--
        while (b < t.length && inside(t[b])) b++
        while (a < b && !t[a].isLetterOrDigit()) a++
        while (b > a && !t[b - 1].isLetterOrDigit()) b--
        return if (b > a) Selected(part, a, b) else null
    }
    /** Where the ends of the selection are, on the screen. */
    fun ends(): Pair<Rect?, Rect?> {
        val s = reader.selected ?: return null to null
        fun end(at: Int, last: Boolean): Rect? = now.firstNotNullOfOrNull { sh -> if (sh.part == s.part) sh.slices.spot(at, last)?.translate(sh.corner) else null }
        return end(s.from, false) to end(s.to, true)
    }
    LaunchedEffect(reader.selected, shown.size, reader.place) { view.spot = ends().let { (a, b) -> if (a == null && b == null) null else Rect((a ?: b)!!.left, (a ?: b)!!.top, (b ?: a)!!.right, (b ?: a)!!.bottom) } }

    var lastTap by remember { mutableStateOf(0L to Offset.Zero) }
    fun tapped(at: Offset, mouse: Boolean) {
        val twice = mouse && host.now() - lastTap.first < 350 && (at - lastTap.second).getDistance() < 12
        lastTap = host.now() to at
        // Clicked twice, as in any text. A click at the side has turned the page by then.
        if (twice && view.bars && view.panel == null) { find(at, false)?.let { (p, l) -> word(p, l) }?.let { view.bars = false; reader.selected = it; return } }
        if (reader.selected != null) { reader.selected = null; return }
        if (view.panel != null) { view.panel = null; return }
        val hit = find(at, false)
        val block = now.firstNotNullOfOrNull { s -> s.slices.firstOrNull { it.piece.block.kind == Block.Kind.IMAGE && Rect(it.piece.left, it.y, it.piece.left + it.piece.width, it.y + it.height).contains(at - s.corner) } }
        if (hit != null) {
            val b = reader.laid(hit.first)!!.part.let { it.blocks[it.block(hit.second)] }
            // A note's number is small: a tap right beside it counts.
            val link = b.spans.filter { it.link != null }.minByOrNull { p -> val o = hit.second - b.at; if (o in p.from..p.to) 0 else minOf(abs(o - p.from), abs(o - p.to)) }?.takeIf { p -> hit.second - b.at in p.from - (if (p.style and Span.NOTE != 0) 2 else 0)..p.to + (if (p.style and Span.NOTE != 0) 1 else -1) }
            if (link != null) { view.link(link.link!!, link.style and Span.NOTE != 0); return }
            reader.marks.firstOrNull { it.kind != Mark.Kind.BOOKMARK && it.part == hit.first && hit.second in it.from..<it.to }?.let { reader.selected = Selected(it.part, it.from, it.to); return }
        }
        val x = at.x / full.width
        // The corner sets a bookmark, as on a Kindle; the line below shows something else each time.
        if (at.x > full.width - 52 * density.density && at.y < top + 8 * density.density) { reader.toggleBookmark(laid); return }
        if (look.footer != ReaderLook.Footer.NONE && x < .5f && at.y > top + shape.height + 2 * density.density) { val all = ReaderLook.Footer.entries - ReaderLook.Footer.NONE; onLook(look.copy(footer = all[(all.indexOf(look.footer) + 1) % all.size])); return }
        if (block != null && x in .2f..(.8f)) { view.picture = block.piece.block.image; return }
        when { view.bars -> view.bars = false; look.scroll || x in Zones.LEFT..Zones.RIGHT -> view.bars = true; else -> turn(look.taps.way(x < .5f)) }
    }

    val state = rememberScrollableState { d -> reader.scroll(-d, shape.height.toFloat(), gap); d }
    // Not ::tapped: references to a local function count as equal, and the first one would stay.
    val tap by rememberUpdatedState<(Offset, Boolean) -> Unit> { at, mouse -> tapped(at, mouse) }
    val turnNow by rememberUpdatedState<(Int, Float) -> Unit> { d, f -> turn(d, f) }
    val scrolling by rememberUpdatedState(look.scroll)
    val lookNow by rememberUpdatedState(look)
    val setLook by rememberUpdatedState(onLook)
    val pick by rememberUpdatedState<(Offset) -> Unit> { at -> find(at, false)?.let { (p, l) -> word(p, l) }?.let { reader.selected = it; view.bars = false } }
    Canvas(
        Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = shown.joinToString("\n") { s -> s.slices.joinToString("\n") { it.piece.block.text.substring((it.start - it.piece.block.at).coerceIn(0, it.piece.block.text.length), (it.end - it.piece.block.at).coerceIn(0, it.piece.block.text.length)) } } }
            .then(if (look.scroll) Modifier.scrollable(state, Orientation.Vertical) else Modifier)
            .pointerInput(reader, shape, full, top, look.scroll) {
                awaitPointerEventScope {
                    var last = 0L
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Scroll && !scrolling) {
                            val d = e.changes.first().let { if (abs(it.scrollDelta.y) >= abs(it.scrollDelta.x)) it.scrollDelta.y else it.scrollDelta.x }
                            // One page for a turn of the wheel, however many clicks it reports.
                            if (d != 0f && e.changes.first().uptimeMillis - last > 180) { last = e.changes.first().uptimeMillis; turnNow(if (d > 0) 1 else -1, 0f) }
                            e.changes.forEach { it.consume() }
                        }
                        // The right button picks the word under it, with its menu.
                        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) pick(e.changes.first().position)
                    }
                }
            }
            .pointerInput(reader, shape, full, top, look.scroll) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val mouse = down.type == PointerType.Mouse
                    fun extend(fixed: Int, part: Int, at: Offset) { find(at, true)?.let { (p, l) -> if (p == part) { val s = reader.selected; val e = if (l == fixed) (if (s != null && s.from == fixed) l + 1 else l - 1).coerceAtLeast(0) else l; reader.selected = Selected(part, minOf(fixed, e), maxOf(fixed, e)) } } }
                    // Half a word is never what was meant.
                    fun whole() {
                        val t = reader.selected?.let { reader.laid(it.part)?.part?.text } ?: return
                        val y = reader.selected!!.let { x -> var f = x.from; var e = x.to; while (f < e - 1 && t[f].isWhitespace()) f++; while (e > f + 1 && t[e - 1].isWhitespace()) e--; Selected(x.part, f, e) }
                        reader.selected = y.let { x -> Selected(x.part, word(x.part, x.from)?.from?.takeIf { it < x.from } ?: x.from, word(x.part, x.to - 1)?.to?.takeIf { it > x.to } ?: x.to) }
                    }
                    // Two fingers: the size of the text.
                    suspend fun AwaitPointerEventScope.pinch(first: PointerEvent) {
                        fun wide(e: PointerEvent) = e.changes.filter { it.pressed }.let { if (it.size < 2) null else (it[0].position - it[1].position).getDistance() }
                        val from = wide(first)?.coerceAtLeast(1f) ?: return
                        val was = lookNow.size
                        var size = was
                        reader.selected = null
                        scope.launch { moved.animateTo(0f, tween(120)) }
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            if (e.changes.none { it.pressed }) break
                            val now = wide(e) ?: continue
                            size = ReaderLook.SIZES.minBy { abs(it - was * (1 + (now / from - 1) * .7f)) }
                            view.setting = "Text size $size"
                        }
                        view.setting = null
                        if (size != was) setLook(lookNow.copy(size = size))
                    }
                    fun two(e: PointerEvent) = !mouse && e.changes.count { it.pressed } > 1
                    /** The next move of the finger. Held in the last corner, it turns the page and goes on picking there. */
                    suspend fun AwaitPointerEventScope.picking(at: Offset): PointerInputChange? {
                        val corner = !scrolling && at.x > full.width * .84f && at.y > top + shape.height - shape.em * 2
                        var e: PointerEvent? = null
                        if (corner) {
                            e = withTimeoutOrNull(700) { awaitPointerEvent() }
                            if (e == null && reader.pickOn()) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        if (e == null) e = awaitPointerEvent()
                        return e.changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed }?.also { it.consume() }
                    }
                    // An end of the selection is picked up.
                    val s = reader.selected
                    if (s != null) {
                        val (a, b) = ends()
                        val reach = (if (mouse) 14 else 30).dp.toPx()
                        val dA = a?.let { (Offset(it.left, it.bottom + 8.dp.toPx()) - down.position).getDistance() } ?: Float.MAX_VALUE
                        val dB = b?.let { (Offset(it.left, it.bottom + 8.dp.toPx()) - down.position).getDistance() } ?: Float.MAX_VALUE
                        if (minOf(dA, dB) < reach) {
                            down.consume()
                            view.dragging = true
                            val fixed = if (dA < dB) s.to else s.from
                            var at = down.position
                            while (true) { val c = picking(at) ?: break; at = c.position; val spot = at - Offset(0f, if (mouse) 0f else 18.dp.toPx()); if (!mouse) view.finger = spot; extend(fixed, s.part, spot) }
                            whole()
                            view.finger = null
                            view.dragging = false
                            return@awaitEachGesture
                        }
                    }
                    val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var at = down.position
                    var drag = false
                    var up = false
                    var pinched: PointerEvent? = null
                    fun ended(c: androidx.compose.ui.input.pointer.PointerInputChange) = c.changedToUp() || !c.pressed
                    // Waits for a finger that stays, moves or lifts.
                    val held = try {
                        withTimeout(if (mouse) Long.MAX_VALUE / 4 else viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (two(e)) { pinched = e; return@withTimeout }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: return@withTimeout
                                if (ended(c)) { up = !c.isConsumed; return@withTimeout }
                                speed.addPosition(c.uptimeMillis, c.position)
                                at = c.position
                                if (c.isConsumed) return@withTimeout
                                if ((at - down.position).getDistance() > slop) { drag = true; return@withTimeout }
                            }
                        }
                        false
                    } catch (_: PointerEventTimeoutCancellationException) { true }
                    pinched?.let { pinch(it); return@awaitEachGesture }
                    if (up) { tap(down.position, mouse); return@awaitEachGesture }
                    if (held || drag && mouse) {
                        val first = find(down.position, false) ?: return@awaitEachGesture
                        if (held) { reader.selected = word(first.first, first.second) ?: return@awaitEachGesture; haptic.performHapticFeedback(HapticFeedbackType.LongPress) } else reader.selected = null
                        view.bars = false
                        view.dragging = true
                        val start = reader.selected
                        while (true) {
                            val c = picking(at) ?: break
                            at = c.position
                            if (!mouse) view.finger = at
                            if (start == null) extend(first.second, first.first, c.position)
                            else find(c.position, true)?.let { (p, l) -> if (p == start.part) { val w = word(p, l); reader.selected = if (l < start.from) Selected(p, w?.from ?: l, start.to) else if (l > start.to) Selected(p, start.from, w?.to ?: l) else start } }
                        }
                        whole()
                        view.finger = null
                        view.dragging = false
                        return@awaitEachGesture
                    }
                    if (!drag || scrolling) return@awaitEachGesture
                    // A page follows the finger.
                    val across = abs(at.x - down.position.x) > abs(at.y - down.position.y)
                    if (!across) {
                        if (!mouse && lookNow.edgeLight && down.position.x < full.width * .1f) {
                            slideLight(down.id, at, full.height, { lookNow }, { setLook(it) }, host, view)
                            return@awaitEachGesture
                        }
                        // Down from the top or up from the bottom: the bars, as on other readers.
                        if (at.y != down.position.y) view.bars = !view.bars
                        return@awaitEachGesture
                    }
                    reader.selected = null
                    while (true) {
                        val e = awaitPointerEvent()
                        if (two(e)) { pinch(e); return@awaitEachGesture }
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        speed.addPosition(c.uptimeMillis, c.position)
                        at = c.position
                        if (!c.pressed) break
                        c.consume()
                        val x = at.x - down.position.x
                        val can = reader.next(if (x < 0) 1 else -1) != null
                        scope.launch { moved.snapTo(if (can) x else x / 4) }
                    }
                    val x = at.x - down.position.x
                    val v = speed.calculateVelocity().x
                    if (abs(x) > full.width / 4 || abs(v) > 500 && v * x > 0 && abs(x) > slop) turnNow(if (x < 0) 1 else -1, x) else scope.launch { moved.animateTo(0f, tween(160)) }
                }
            },
    ) {
        val x = moved.value
        val all = shown + if (x < 0) near(1) else if (x > 0) near(-1) else emptyList()
        val clip = if (look.scroll) top - 2f to top + shape.height else 0f to size.height
        clipRect(0f, clip.first, size.width, clip.second) { translate(x) { all.forEach { draw(it, reader, shape, tint, pictures, look.bold) } } }
        // A shadow of the fold between two pages.
        if (two) drawLine(tint.text.copy(alpha = .08f), Offset(size.width / 2, top), Offset(size.width / 2, top + shape.height), 1.dp.toPx())
        if (reader.selected != null) handles(ends(), tint)
        view.finger?.let { magnify(it, tint) { all.forEach { draw(it, reader, shape, tint, pictures, look.bold) } } }
    }
}

/** A finger going up and down the left edge sets the brightness. */
internal suspend fun AwaitPointerEventScope.slideLight(id: PointerId, start: Offset, height: Float, look: () -> ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, view: ReaderView) {
    val from = Light.shown(look().brightness ?: host.brightness())
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: break
        if (!c.pressed) break
        c.consume()
        val now = (from + (start.y - c.position.y) / (height * .6f)).coerceIn(0f, 1f)
        onLook(look().copy(brightness = Light.set(now)))
        view.setting = "Brightness ${(now * 100).roundToInt()}%"
    }
    view.setting = null
}

/** What to drag at both ends of the picked words. */
internal fun DrawScope.handles(ends: Pair<Rect?, Rect?>, tint: Tint) = ends.toList().forEach { r -> if (r != null) { drawLine(tint.link, Offset(r.left, r.top), Offset(r.left, r.bottom), 2.dp.toPx()); drawCircle(tint.link, 6.dp.toPx(), Offset(r.left, r.bottom + 5.dp.toPx())) } }

/** The words under the finger, larger and above it. */
internal fun DrawScope.magnify(f: Offset, tint: Tint, page: DrawScope.() -> Unit) {
    val r = 46.dp.toPx()
    val at = Offset(f.x.coerceIn(r, size.width - r), if (f.y > r * 3) f.y - r * 1.9f else f.y + r * 2.2f)
    val circle = Path().apply { addOval(Rect(at, r)) }
    drawCircle(tint.quiet, r + 1.5f.dp.toPx(), at)
    clipPath(circle) { drawRect(tint.back); translate(at.x - f.x * 1.35f, at.y - f.y * 1.35f) { scale(1.35f, Offset.Zero) { page() } } }
}

private fun DrawScope.draw(s: Shown, reader: Reader, shape: PageShape, tint: Tint, pictures: Map<String, ImageBitmap>, bold: Boolean) {
    val marks = reader.marks.filter { it.part == s.part && it.kind != Mark.Kind.BOOKMARK }
    for (l in s.slices) {
        val p = l.piece
        translate(s.corner.x + p.left, s.corner.y + l.origin) {
            when (p.block.kind) {
                Block.Kind.RULE -> { val w = shape.em * 3; drawLine(tint.quiet, Offset((p.width - w) / 2, p.height / 2), Offset((p.width + w) / 2, p.height / 2), 1.dp.toPx()) }
                Block.Kind.IMAGE -> pictures[p.block.image]?.let { drawImage(it, dstOffset = IntOffset.Zero, dstSize = IntSize(p.width.roundToInt(), p.height.roundToInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) }
                else -> {
                    val t = p.text!!
                    // Room at the sides and for tails of letters on the last line.
                    clipRect(-shape.em * 3, p.top(l.first) - if (l.first == 0) shape.em else 0f, p.width + shape.em, p.bottom(l.last) + if (l.last == p.lines - 1) shape.em else 0f) {
                        fun back(from: Int, to: Int, c: Color) {
                            val a = (from - p.block.at).coerceIn(0, p.block.text.length); val b = (to - p.block.at).coerceIn(0, p.block.text.length)
                            t.boxes(a, b).forEach { drawRect(c, it.topLeft, it.size) }
                        }
                        marks.forEach { m -> back(m.from, m.to, tint.mark(m.kind)) }
                        reader.found?.let { f -> if (f.place.part == s.part) back(f.place.at, f.place.at + f.length, tint.mark(Mark.Kind.YELLOW)) }
                        reader.selected?.let { if (it.part == s.part) back(it.from, it.to, tint.chosen) }
                        drawText(t, color = tint.text)
                        // The fonts have no weight in between: drawn again a hair to the side.
                        if (bold) drawText(t, color = tint.text, topLeft = Offset(shape.em * .018f, 0f))
                        marks.forEach { m -> if (m.note.isNotBlank() && m.to - p.block.at in 1..p.block.text.length) t.cursor(m.to - p.block.at, true).let { r -> drawCircle(tint.link, 3.dp.toPx(), Offset(r.left + 3.dp.toPx(), r.top + 4.dp.toPx())) } }
                    }
                    if (l.first == 0) p.marker?.let { m -> drawText(m, color = tint.text, topLeft = Offset(-m.size.width - shape.em * .5f, 0f)) }
                }
            }
        }
    }
}
