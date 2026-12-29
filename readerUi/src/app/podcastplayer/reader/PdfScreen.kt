package app.podcastplayer.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.MarkBox
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/** A page on the screen: [part] of it fills [rect]. */
private class Put(val page: Int, val part: MarkBox, val rect: Rect) {
    private val w get() = part.right - part.left
    private val h get() = part.bottom - part.top
    fun rect(b: MarkBox) = Rect(rect.left + (b.left - part.left) / w * rect.width, rect.top + (b.top - part.top) / h * rect.height, rect.left + (b.right - part.left) / w * rect.width, rect.top + (b.bottom - part.top) / h * rect.height)
    fun spot(o: Offset) = Offset(part.left + (o.x - rect.left) / rect.width * w, part.top + (o.y - rect.top) / rect.height * h)
    /** The part of the page inside [r]. */
    fun inside(r: Rect): MarkBox? { val s = rect.intersect(r); if (s.width < 2 || s.height < 2) return null; val a = spot(s.topLeft); val b = spot(s.bottomRight); return MarkBox(a.x, a.y, b.x, b.y) }
    fun zoomed(z: Float, by: Offset) = Put(page, part, Rect(rect.left * z + by.x, rect.top * z + by.y, rect.right * z + by.x, rect.bottom * z + by.y))
}

/** A closer look at a part of a page. */
private class Sharp(val page: Int, val part: MarkBox, val picture: ImageBitmap)

/** Turns white paper and black letters into the colours of the page; other colours keep their hue. */
private fun Tint.filter(): ColorFilter? {
    if (back == androidx.compose.ui.graphics.Color.White) return null
    val b = floatArrayOf(back.red, back.green, back.blue); val t = floatArrayOf(text.red, text.green, text.blue)
    val lum = floatArrayOf(.3f, .59f, .11f)
    val m = FloatArray(20)
    for (i in 0..2) {
        if (dark) { for (j in 0..2) m[i * 5 + j] = (t[i] - b[i]) * ((if (i == j) 1f else 0f) - 2 * lum[j]); m[i * 5 + 4] = 255 * t[i] }
        else { m[i * 5 + i] = b[i] - t[i]; m[i * 5 + 4] = 255 * t[i] }
    }
    m[18] = 1f
    return ColorFilter.colorMatrix(ColorMatrix(m))
}

/** A PDF on the screen, with the same controls around it as other books. */
@Composable
fun PdfScreen(reader: PdfReader, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, night: Boolean, view: ReaderView, insets: PaddingValues = PaddingValues(), bars: PaddingValues = insets, modifier: Modifier = Modifier, onClose: () -> Unit, onFinished: (Int?) -> Unit) {
    val tint = Tint.of(if (night) look.night else look.paper)
    LaunchedEffect(reader) { reader.prepare() }
    MaterialTheme(colorScheme = remember(tint) { tint.scheme() }) {
        CompositionLocalProvider(LocalContentColor provides tint.text) {
            BoxWithConstraints(modifier.fillMaxSize().background(tint.back)) {
                val wide = maxWidth >= 640.dp
                val full = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                if (!reader.ready) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = tint.quiet) }
                else {
                    val zoom = remember(reader) { mutableFloatStateOf(1f) }
                    reader.two = look.twoPages && wide && !look.scroll && reader.upright
                    val area = with(LocalDensity.current) { Rect(if (look.trim) 10.dp.toPx() else 0f, (insets.calculateTopPadding() + 34.dp).toPx(), full.width - if (look.trim) 10.dp.toPx() else 0f, full.height - (insets.calculateBottomPadding() + 34.dp).toPx()) }
                    PdfSheets(reader, look, onLook, host, tint, view, full, area, zoom)
                    if (zoom.floatValue < 1.02f || look.scroll) Edges(reader, look, host, tint, insets, 18.dp, reader.chapterTitle ?: reader.title) {
                        val page = reader.spread().let { s -> (if (s.size > 1) "Pages ${s[0] + 1} and ${s[1] + 1}" else "Page ${s[0] + 1}") + " of ${reader.count}" }
                        when (look.footer) {
                            ReaderLook.Footer.PAGES -> reader.pagesLeft()?.let { if (it == 0) "Last page of chapter" else if (it == 1) "1 page left in chapter" else "$it pages left in chapter" } ?: page
                            ReaderLook.Footer.TIME -> reader.minutesLeft()?.let { ReadingPace.words(it) + " left in chapter" } ?: (ReadingPace.words(reader.bookMinutesLeft()) + " left in book")
                            ReaderLook.Footer.BOOK -> ReadingPace.words(reader.bookMinutesLeft()) + " left in book"
                            ReaderLook.Footer.PLACE -> page
                            ReaderLook.Footer.NONE -> ""
                        }
                    }
                }
                Around(reader, look, onLook, host, tint, night, view, bars, wide, onClose, onFinished)
            }
        }
    }
}

@Composable
private fun PdfSheets(reader: PdfReader, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, tint: Tint, view: ReaderView, full: Size, area: Rect, zoom: androidx.compose.runtime.MutableFloatState) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val gap = with(density) { 22.dp.toPx() }
    var z by zoom
    /** How far the page is moved while it's larger than the screen; from its middle when scrolling. */
    var pan by remember(reader) { mutableStateOf(Offset.Zero) }
    val moved = remember(reader) { Animatable(0f) }
    var sharp by remember(reader) { mutableStateOf<List<Sharp>>(emptyList()) }
    val fade = rememberSplineBasedDecay<Offset>()
    var gliding by remember { mutableStateOf<Job?>(null) }
    val trim = look.trim
    fun shape(p: Int): Size { val s = reader.size(p); val c = reader.part(p, trim); return Size(s.width * (c.right - c.left), s.height * (c.bottom - c.top)) }

    // One page or two, as large as they fit.
    fun base(pages: List<Int>): List<Put> {
        val shapes = pages.map(::shape)
        val room = if (pages.size > 1) (area.width - gap) / 2 else area.width
        val scale = shapes.minOf { minOf(room / it.width, area.height / it.height) }
        return pages.mapIndexed { i, p ->
            // Whole dots, so that a page is shown just as it was drawn.
            val w = round(shapes[i].width * scale); val h = round(shapes[i].height * scale)
            val x = if (pages.size == 1) area.center.x - w / 2 else if (i == 0) area.center.x - gap / 2 - w else area.center.x + gap / 2
            val y = area.center.y - shapes.maxOf { it.height } * scale / 2
            Put(p, reader.part(p, trim), Rect(Offset(round(x), round(y)), Size(w, h)))
        }
    }
    // Or all below each other.
    val width = round(minOf(area.width, full.height))
    fun height(p: Int): Float = shape(p).let { round(width * it.height / it.width) }
    if (look.scroll) reader.settle(trim)

    fun clamp(p: Offset): Offset {
        if (look.scroll) { val most = maxOf(0f, (width * z - full.width) / 2 + area.left); return Offset(p.x.coerceIn(-most, most), 0f) }
        if (z <= 1f) return Offset.Zero
        val all = base(reader.spread()).map { it.rect }
        fun fit(a: Float, b: Float, room: Float, p: Float) = if ((b - a) * z >= room) p.coerceIn(room - b * z, -a * z) else room / 2 - (a + b) / 2 * z
        val edge = 8 * density.density
        return Offset(fit(all.minOf { it.left } - edge, all.maxOf { it.right } + edge, full.width, p.x), fit(all.minOf { it.top } - edge, all.maxOf { it.bottom } + edge, full.height, p.y))
    }
    fun spread(pages: List<Int>, x: Float): List<Put> = base(pages).map { it.zoomed(z, (if (z > 1f) clamp(pan) else Offset.Zero) + Offset(x, 0f)) }
    fun shown(): List<Put> = if (!look.scroll) spread(reader.spread(), 0f) else buildList {
        var p = reader.place.part
        var y = area.top - reader.down * height(p) * z
        val x = round(full.width / 2 - width * z / 2 + clamp(pan).x)
        while (p < reader.count && y < area.bottom) { val h = height(p) * z; add(Put(p, reader.part(p, trim), Rect(x, y, x + width * z, y + h))); y += h + gap * z; p++ }
    }
    val now = shown()
    val clip = if (look.scroll) Rect(0f, area.top, full.width, area.bottom) else Rect(Offset.Zero, full)

    // Pictures of these pages and the ones beside them. A page that has begun is finished, wherever you go meanwhile.
    val want = (if (look.scroll) (now.map { it.page } + (now.last().page + 1) + (now.first().page - 1)).filter { it in 0..<reader.count }.map { it to Size(width, height(it)) } else listOfNotNull(reader.spread(), reader.next(1), reader.next(-1)).flatMap { s -> base(s).map { it.page to it.rect.size } })
    val wanted by rememberUpdatedState(want to trim)
    LaunchedEffect(reader) {
        while (true) {
            val (page, size, part) = snapshotFlow {
                val (all, cut) = wanted
                all.firstNotNullOfOrNull { (p, s) -> val c = reader.part(p, cut); val d = reader.drawn[p]; if (!reader.known(p) || d == null || d.part != c || d.width != s.width.toInt()) Triple(p, s, c) else null }
            }.filterNotNull().first()
            // What is on it decides how large it gets.
            if (!reader.known(page)) { reader.load(page); continue }
            reader.drawn[page] = PdfReader.Drawn(part, size.width.toInt(), reader.ask { draw(page, part, size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceIn(1, 12_000)) })
            reader.drawn.keys.filter { k -> wanted.first.none { it.first == k } }.forEach { reader.drawn.remove(it) }
        }
    }
    // Closer up, what's on the screen is drawn again as sharp as it can be.
    LaunchedEffect(z, now.map { it.page to it.rect }, trim) {
        if (z < 1.02f) { sharp = emptyList(); return@LaunchedEffect }
        delay(140)
        sharp = now.mapNotNull { p -> p.inside(clip)?.let { part -> reader.ask { p.rect(part).let { r -> draw(p.page, part, r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)) } }?.let { Sharp(p.page, part, it) } } }
    }

    fun ends(): Pair<Rect?, Rect?> {
        val s = reader.selected ?: return null to null
        val p = now.firstOrNull { it.page == s.page } ?: return null to null
        return p.rect(s.piece.lines.first()).let { Rect(it.left, it.top, it.left, it.bottom) } to p.rect(s.piece.lines.last()).let { Rect(it.right, it.top, it.right, it.bottom) }
    }
    LaunchedEffect(reader.selected, now.map { it.rect }) { view.spot = ends().let { (a, b) -> if (a == null || b == null) null else Rect(a.left, a.top, b.right, b.bottom) } }

    /** Larger or smaller, with [at] staying where it is. */
    fun zoom(to: Float, at: Offset, by: Offset = Offset.Zero) {
        val was = z
        val new = to.coerceIn(if (look.scroll) .5f else 1f, 8f)
        if (look.scroll) {
            val x = at.x - full.width / 2
            z = new
            pan = clamp(Offset(x + by.x - (x - pan.x) * new / was, 0f))
            reader.scroll((at.y - area.top) / was - (at.y + by.y - area.top) / new, trim, gap, area.height / new, ::height)
        } else { val from = if (was <= 1f) Offset.Zero else pan; z = new; pan = clamp(at + by - (at - from) * (new / was)) }
    }
    fun glideTo(to: Float, at: Offset) { gliding?.cancel(); gliding = scope.launch { Animatable(z).animateTo(to, tween(200)) { zoom(value, at) } } }

    fun turn(dir: Int, from: Float = 0f) {
        val can = reader.next(dir) != null && !reader.ended
        // A new page starts at its top, or at its end when going back.
        if (z > 1f && can) pan = clamp(Offset(if (dir > 0) Float.MAX_VALUE / 4 else -Float.MAX_VALUE / 4, if (dir > 0) Float.MAX_VALUE / 4 else -Float.MAX_VALUE / 4))
        if (!look.animate || !can || z > 1f) { reader.turn(dir); scope.launch { moved.snapTo(0f) }; return }
        scope.launch { reader.turn(dir); moved.snapTo(dir * full.width + from); moved.animateTo(0f, tween(220)) }
    }
    fun scrollBy(by: Float) = reader.scroll(by / z, trim, gap, area.height / z, ::height)
    view.turn = { dir ->
        if (look.scroll) scrollBy(dir * area.height * .9f)
        else if (z > 1f) { val to = clamp(pan - Offset(0f, dir * full.height * .85f)); 
            val pages = reader.spread()
            // Down the left page, then down the right one.
            val other = if (pages.size == 2) clamp(Offset(-dir * Float.MAX_VALUE / 4, dir * Float.MAX_VALUE / 4)) else pan
            if (abs(to.y - pan.y) > full.height * .04f) pan = to else if ((pan.x - other.x) * dir > full.width * .1f) pan = other else turn(dir)
        }
        
        else turn(dir)
    }
    view.zoom = { dir -> glideTo((if (dir > 0) z * 1.25f else if (dir < 0) z / 1.25f else 1f).let { if (abs(it - 1) < .06f) 1f else it }, if (z <= 1f && now.size > 1) area.topLeft else area.center) }

    fun find(at: Offset, near: Boolean = false): Pair<Put, Offset>? = (now.firstOrNull { it.rect.contains(at) } ?: if (near) now.minByOrNull { (it.rect.center - at).getDistance() } else null)?.let { it to it.spot(at) }
    // Words are read from the page by the device: only the last wish counts.
    var wish by remember(reader) { mutableStateOf<Triple<Int, Offset, Offset>?>(null) }
    LaunchedEffect(reader) { snapshotFlow { wish }.filterNotNull().collectLatest { (p, a, b) -> reader.pick(p, a, b) } }
    fun word(at: Offset) { find(at)?.let { (p, s) -> scope.launch { if (reader.pick(p.page, s, s)) { view.bars = false; haptic.performHapticFeedback(HapticFeedbackType.LongPress) } } } }

    var lastTap by remember { mutableStateOf(0L to Offset.Zero) }
    var waiting by remember { mutableStateOf<Job?>(null) }
    fun tapped(at: Offset, mouse: Boolean) {
        val twice = host.now() - lastTap.first < 320 && (at - lastTap.second).getDistance() < (if (mouse) 12 else 40) * density.density
        lastTap = if (twice) 0L to at else host.now() to at
        val waited = waiting?.isActive == true
        waiting?.cancel()
        if (reader.selected != null) { wish = null; reader.selected = null; return }
        if (view.panel != null) { view.panel = null; return }
        val x = at.x / full.width
        val middle = look.scroll || z > 1f || x in Zones.LEFT..Zones.RIGHT
        if (twice && middle) {
            if (mouse) { view.bars = false; word(at); return }
            if (waited) { glideTo(if (abs(z - 1) > .02f) 1f else 2f, at); return }
        }
        find(at)?.let { (p, s) ->
            val near = 6 * density.density
            reader.links(p.page).firstOrNull { l -> l.boxes.any { p.rect(it).inflate(near).contains(at) } }?.let { l -> l.page?.let { reader.jump(app.podcastplayer.core.reader.Place(it.coerceIn(0, reader.count - 1))) } ?: l.url?.let(host::browse); return }
            reader.marks.firstOrNull { m -> m.kind != Mark.Kind.BOOKMARK && m.part == p.page && m.boxes.any { s.x in it.left..it.right && s.y in it.top..it.bottom } }?.let { reader.pick(it); return }
        }
        if (z <= 1.02f || look.scroll) {
            if (at.x > full.width - 52 * density.density && at.y < area.top + 8 * density.density) { reader.toggleBookmark(); return }
            if (look.footer != ReaderLook.Footer.NONE && x < .5f && at.y > area.bottom + 2 * density.density) { val all = ReaderLook.Footer.entries - ReaderLook.Footer.NONE; onLook(look.copy(footer = all[(all.indexOf(look.footer) + 1) % all.size])); return }
        }
        when {
            view.bars -> view.bars = false
            // The second tap of two would mean: closer.
            middle -> if (mouse) view.bars = true else waiting = scope.launch { delay(230); view.bars = true }
            else -> turn(look.taps.way(x < .5f))
        }
    }

    val state = rememberScrollableState { d -> scrollBy(-d); d }
    val tap by rememberUpdatedState<(Offset, Boolean) -> Unit> { at, mouse -> tapped(at, mouse) }
    val turnNow by rememberUpdatedState<(Int, Float) -> Unit> { d, f -> turn(d, f) }
    val zoomNow by rememberUpdatedState<(Float, Offset, Offset) -> Unit> { t, a, b -> zoom(t, a, b) }
    val panNow by rememberUpdatedState<(Offset) -> Offset> { by -> val to = clamp(pan + by); val d = to - pan; pan = to; d }
    val findNow by rememberUpdatedState<(Offset, Boolean) -> Pair<Put, Offset>?> { at, near -> find(at, near) }
    val endsNow by rememberUpdatedState<() -> Pair<Rect?, Rect?>> { ends() }
    val pick by rememberUpdatedState<(Offset) -> Unit> { word(it) }
    val lookNow by rememberUpdatedState(look)
    val setLook by rememberUpdatedState(onLook)
    val filter = remember(tint) { tint.filter() }

    Canvas(
        Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = now.joinToString(", ") { "Page ${it.page + 1}" } }
            .then(if (look.scroll) Modifier.scrollable(state, Orientation.Vertical) else Modifier)
            .pointerInput(reader) {
                awaitPointerEventScope {
                    var last = 0L
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.first()
                        if (e.type == PointerEventType.Scroll) {
                            val d = if (abs(c.scrollDelta.y) >= abs(c.scrollDelta.x)) c.scrollDelta.y else c.scrollDelta.x
                            if (e.keyboardModifiers.isCtrlPressed) zoomNow((z * if (d < 0) 1.12f else 1 / 1.12f).let { if (abs(it - 1) < .05f) 1f else it }, c.position, Offset.Zero)
                            else if (lookNow.scroll) { if (z <= 1f || abs(c.scrollDelta.x) <= abs(c.scrollDelta.y)) continue; panNow(Offset(c.scrollDelta.x * -64 * density.density, 0f)) }
                            else if (z > 1f) panNow(c.scrollDelta * (-64 * density.density))
                            else if (d != 0f && c.uptimeMillis - last > 180) { last = c.uptimeMillis; turnNow(if (d > 0) 1 else -1, 0f) }
                            e.changes.forEach { it.consume() }
                        }
                        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) pick(c.position)
                    }
                }
            }
            .pointerInput(reader, full, area, look.scroll) {
                val slop = viewConfiguration.touchSlop
                val scrolling = look.scroll
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    gliding?.cancel()
                    val mouse = down.type == PointerType.Mouse
                    fun two(e: PointerEvent) = !mouse && e.changes.count { it.pressed } > 1
                    // Two fingers: closer or further away, and along with them.
                    suspend fun AwaitPointerEventScope.pinch(first: PointerEvent) {
                        fun hold(e: PointerEvent) = e.changes.filter { it.pressed }.let { p -> if (p.size < 2) null else (p[0].position + p[1].position) / 2f to (p[0].position - p[1].position).getDistance().coerceAtLeast(1f) }
                        var was = hold(first) ?: return
                        reader.selected = null
                        scope.launch { moved.snapTo(0f) }
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            if (e.changes.none { it.pressed }) break
                            val h = hold(e) ?: continue
                            // A finger was put down or lifted: go on from there.
                            if (e.changes.count { it.pressed } != 2 || e.changes.any { it.pressed != it.previousPressed }) { was = h; continue }
                            zoomNow(z * h.second / was.second, was.first, h.first - was.first)
                            was = h
                            view.setting = "${(z * 100).roundToInt()}%"
                        }
                        view.setting = null
                        if (abs(z - 1) < .06f) zoomNow(1f, was.first, Offset.Zero)
                    }
                    /** Follows the finger that picks words, from the end that stays. */
                    suspend fun AwaitPointerEventScope.picking(page: Int, fixed: Offset, up: Float) {
                        view.dragging = true
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            c.consume()
                            val at = c.position - Offset(0f, up)
                            if (!mouse) view.finger = at
                            findNow(at, true)?.let { (p, s) -> if (p.page == page) wish = Triple(page, fixed, s) }
                        }
                        view.finger = null
                        view.dragging = false
                    }
                    val s = reader.selected
                    if (s != null) {
                        val (a, b) = endsNow()
                        val reach = (if (mouse) 14 else 30).dp.toPx()
                        val dA = a?.let { (Offset(it.left, it.bottom + 8.dp.toPx()) - down.position).getDistance() } ?: Float.MAX_VALUE
                        val dB = b?.let { (Offset(it.left, it.bottom + 8.dp.toPx()) - down.position).getDistance() } ?: Float.MAX_VALUE
                        if (minOf(dA, dB) < reach) { down.consume(); picking(s.page, if (dA < dB) s.to else s.from, if (mouse) 0f else 18.dp.toPx()); return@awaitEachGesture }
                    }
                    val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var at = down.position
                    var drag = false
                    var up = false
                    var pinched: PointerEvent? = null
                    val held = try {
                        withTimeout(if (mouse) Long.MAX_VALUE / 4 else viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (two(e)) { pinched = e; return@withTimeout }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: return@withTimeout
                                if (!c.pressed) { up = !c.isConsumed; return@withTimeout }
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
                    if (held || drag && mouse && reader.hasText) {
                        val (p, spot) = findNow(down.position, false) ?: return@awaitEachGesture
                        reader.selected = null
                        if (held) pick(down.position)
                        view.bars = false
                        picking(p.page, spot, 0f)
                        return@awaitEachGesture
                    }
                    if (!drag) return@awaitEachGesture
                    if (scrolling) {
                        // Up and down is the list's; to the side is ours.
                        while (z > 1f) { val e = awaitPointerEvent(); if (two(e)) { pinch(e); break }; val c = e.changes.firstOrNull { it.id == down.id } ?: break; if (!c.pressed) break; panNow(Offset(c.positionChangeIgnoreConsumed().x, 0f)) }
                        return@awaitEachGesture
                    }
                    if (z > 1f) {
                        reader.selected = null
                        // A pull past the edge turns the page.
                        var over = 0f
                        var was = down.position
                        while (true) {
                            val by = at - was
                            was = at
                            val did = panNow(by)
                            over = if (abs(did.x) > .5f) 0f else over + by.x
                            val e = awaitPointerEvent()
                            if (two(e)) { pinch(e); return@awaitEachGesture }
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            speed.addPosition(c.uptimeMillis, c.position)
                            at = c.position
                            if (!c.pressed) break
                            c.consume()
                        }
                        val all = at - down.position
                        if (abs(over) > full.width * .22f && abs(all.x) > abs(all.y) * 1.5f) turnNow(if (over < 0) 1 else -1, 0f)
                        else {
                            val v = speed.calculateVelocity()
                            gliding = scope.launch { var last = Offset.Zero; Animatable(Offset.Zero, Offset.VectorConverter).animateDecay(Offset(v.x, v.y), fade) { panNow(value - last); last = value } }
                        }
                        return@awaitEachGesture
                    }
                    if (abs(at.x - down.position.x) <= abs(at.y - down.position.y)) {
                        if (!mouse && lookNow.edgeLight && down.position.x < full.width * .1f) slideLight(down.id, at, full.height, { lookNow }, { setLook(it) }, host, view)
                        else if (at.y != down.position.y) view.bars = !view.bars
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
        val beside = if (look.scroll || x == 0f) emptyList() else (if (x < 0) 1 else -1).let { d -> reader.next(d)?.let { spread(it, d * full.width) }.orEmpty() }
        fun DrawScope.all() = (now + beside).forEach { draw(it, reader, tint, filter, sharp) }
        clipRect(clip.left, clip.top, clip.right, clip.bottom) {
            translate(x) { all() }
            if (look.scroll) now.dropLast(1).forEach { p -> val y = p.rect.bottom + gap * z / 2; drawLine(tint.text.copy(alpha = .14f), Offset(p.rect.left, y), Offset(p.rect.right, y), 1.dp.toPx()) }
        }
        if (now.size == 2 && !look.scroll && z <= 1f) drawLine(tint.text.copy(alpha = .08f), Offset(size.width / 2, now[0].rect.top), Offset(size.width / 2, now[0].rect.bottom), 1.dp.toPx())
        if (reader.selected != null) handles(ends(), tint)
        view.finger?.let { magnify(it, tint) { all() } }
    }
}

private fun DrawScope.draw(p: Put, reader: PdfReader, tint: Tint, filter: ColorFilter?, sharp: List<Sharp>) = clipRect(p.rect.left, p.rect.top, p.rect.right, p.rect.bottom) {
    fun picture(b: ImageBitmap, r: Rect) { val l = r.left.roundToInt(); val t = r.top.roundToInt(); drawImage(b, dstOffset = IntOffset(l, t), dstSize = IntSize(r.right.roundToInt() - l, r.bottom.roundToInt() - t), colorFilter = filter, filterQuality = FilterQuality.Medium) }
    val d = reader.drawn[p.page]
    if (d?.picture != null) picture(d.picture, p.rect(d.part))
    else drawRect(tint.text.copy(alpha = .12f), p.rect.topLeft + Offset(1f, 1f), Size(p.rect.width - 2, p.rect.height - 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
    sharp.filter { it.page == p.page }.forEach { picture(it.picture, p.rect(it.part)) }
    // Over the letters, which stay as dark as they are.
    val blend = if (tint.dark) BlendMode.Screen else BlendMode.Multiply
    fun back(boxes: List<MarkBox>, c: androidx.compose.ui.graphics.Color) = boxes.forEach { b -> p.rect(b).let { drawRect(c, it.topLeft, it.size, blendMode = blend) } }
    reader.marks.forEach { m ->
        if (m.part == p.page && m.kind != Mark.Kind.BOOKMARK) {
            back(m.boxes, tint.mark(m.kind))
            if (m.note.isNotBlank()) m.boxes.lastOrNull()?.let { b -> p.rect(b).let { drawCircle(tint.link, 3.dp.toPx(), Offset(it.right + 2.dp.toPx(), it.top + 2.dp.toPx())) } }
        }
    }
    reader.found?.let { (page, h) -> if (page == p.page) back(h.boxes, tint.mark(Mark.Kind.YELLOW)) }
    reader.selected?.let { if (it.page == p.page) back(it.piece.lines, tint.chosen) }
}
