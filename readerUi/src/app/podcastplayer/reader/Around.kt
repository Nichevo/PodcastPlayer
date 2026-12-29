package app.podcastplayer.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.reader.Dictionary
import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.Found
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.Meaning
import app.podcastplayer.core.reader.Place
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.math.abs

enum class Panel { CONTENTS, LOOK, SEARCH }

/** What's open around the page. Outside the screen, so that keys and the window can work it too. */
class ReaderView {
    var bars by mutableStateOf(false)
    var panel by mutableStateOf<Panel?>(null)
    var picture by mutableStateOf<String?>(null)
    /** Where the selection stands, for its menu. */
    internal var spot by mutableStateOf<Rect?>(null)
    internal var dragging by mutableStateOf(false)
    internal var tapped by mutableStateOf<Pair<String, Boolean>?>(null)
    internal var note by mutableStateOf<Pair<String, String>?>(null)
    internal var writing by mutableStateOf<Mark?>(null)
    /** The note as it's being typed. */
    internal var draft by mutableStateOf("")
    internal fun write(m: Mark) { draft = m.note; writing = m }
    /** A tap beside the note or the back key keeps what was typed; only Cancel drops it. */
    internal fun keepNote(reader: OpenBook) { writing?.let { m -> if (draft.trim() != m.note) reader.edit(m) { it.copy(note = draft.trim()) } }; writing = null }
    internal var word by mutableStateOf<String?>(null)
    /** The finger that picks words, for the magnifier. */
    internal var finger by mutableStateOf<Offset?>(null)
    /** What a pinch or a slide is setting, in words. */
    internal var setting by mutableStateOf<String?>(null)
    internal var lookTab by mutableStateOf(0)
    /** The guide to the controls, asked for again. */
    internal var guide by mutableStateOf(false)
    /** Nothing but the page is on the screen. */
    val quiet: Boolean get() = !bars && panel == null && picture == null && word == null && note == null && writing == null && !guide
    /** Turns a page, one way or the other. */
    var turn: (Int) -> Unit = {}
    /** Closer (1), further away (-1) or as large as the screen (0): pages of a PDF only. */
    var zoom: (Int) -> Unit = {}
    internal fun link(target: String, isNote: Boolean) { tapped = target to isNote }

    /** Closes what's open on top. False if nothing was. [bars]: they count too. */
    fun back(reader: OpenBook, bars: Boolean = true): Boolean = when {
        guide -> { guide = false; true }
        picture != null -> { picture = null; true }
        word != null -> { word = null; true }
        note != null -> { note = null; true }
        writing != null -> { keepNote(reader); true }
        panel != null -> { panel = null; true }
        reader.unselect() -> true
        reader.ended -> { reader.ended = false; true }
        bars && this.bars -> { this.bars = false; true }
        else -> false
    }
    /** Typing goes to a field now, not to the pages. */
    val typing: Boolean get() = panel == Panel.SEARCH || writing != null
}

private val NO_RIPPLE = MutableInteractionSource()

@Composable
internal fun BoxScope.Around(reader: OpenBook, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, tint: Tint, night: Boolean, view: ReaderView, insets: PaddingValues, wide: Boolean, onClose: () -> Unit, onFinished: (Int?) -> Unit) {
    val top = insets.calculateTopPadding(); val bottom = insets.calculateBottomPadding()

    AnimatedVisibility(view.bars, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(top = top).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Pic(Icons.back, "Close the book") }
                Text(reader.title, Modifier.weight(1f).padding(horizontal = 6.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                fun toggle(p: Panel) { view.panel = if (view.panel == p) null else p }
                IconButton({ toggle(Panel.SEARCH) }) { Pic(Icons.search, "Search in the book") }
                IconButton({ toggle(Panel.LOOK) }, Modifier.semantics { contentDescription = "Text and light" }) { Text("Aa", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                IconButton({ toggle(Panel.CONTENTS) }) { Pic(Icons.contents, "Contents and notes") }
                if (reader.ready) { val on = reader.bookmark != null; IconButton(reader::toggleBookmark) { Pic(if (on) Icons.bookmark else Icons.noBookmark, if (on) "Take the bookmark off" else "Bookmark this page") } }
            }
        }
    }
    AnimatedVisibility(view.bars && reader.ready && (look.slider || reader.back.isNotEmpty()), Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) { if (reader.ready) Slide(reader, look.slider, bottom.value) }

    reader.elsewhere?.let { e ->
        Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 44.dp, start = 16.dp, end = 16.dp), RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, shadowElevation = 4.dp) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("You read on to ${reader.label(e.place).replaceFirstChar { it.lowercase() }} on the ${e.on.ifEmpty { "other device" }}.", Modifier.weight(1f, fill = false))
                TextButton({ reader.elsewhere = null; reader.jump(e.place) }) { Text("Go there") }
                TextButton({ reader.elsewhere = null; reader.note(stay = true) }) { Text("Stay here") }
            }
        }
    }

    if (!view.dragging) reader.picked?.let { SelectionMenu(reader, it, view, host, tint, top.value, bottom.value) }

    view.panel?.let { p ->
        // A tap beside the panel closes it.
        Box(Modifier.fillMaxSize().clickable(NO_RIPPLE, null) { view.panel = null })
        val shape = if (wide) RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp) else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        val place = if (wide) Modifier.align(Alignment.CenterEnd).width(400.dp).fillMaxHeight() else Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (p == Panel.LOOK) Modifier.heightIn(max = 440.dp) else Modifier.fillMaxHeight(.86f))
        Surface(place.clickable(NO_RIPPLE, null) {}, shape, color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp) {
            Column(Modifier.padding(top = if (wide) top + 8.dp else 12.dp, bottom = bottom)) {
                when (p) {
                    Panel.LOOK -> LookPanel(view, look, onLook, host, night, wide, reader is PdfReader)
                    Panel.CONTENTS -> ContentsPanel(reader, host, tint) { view.panel = null; view.bars = false }
                    Panel.SEARCH -> SearchPanel(reader, tint) { view.panel = null; view.bars = false }
                }
            }
        }
    }

    view.word?.let { w -> Word(w, host, bottom.value) { view.word = null } }
    view.writing?.let { m ->
        val focus = remember { FocusRequester() }
        LaunchedEffect(m.id) { runCatching { focus.requestFocus() } }
        Card(bottom.value, { view.keepNote(reader) }) {
            Text("“${m.text.take(160)}${if (m.text.length > 160) "…" else ""}”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(view.draft, { view.draft = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 96.dp, max = 220.dp).focusRequester(focus), placeholder = { Text("Your note") })
            Row { Button({ view.keepNote(reader) }) { Text("Save") }; TextButton({ view.writing = null }) { Text("Cancel") } }
        }
    }
    if (reader.ended) End(reader, tint, onClose, onFinished)
    view.setting?.let { Surface(Modifier.align(Alignment.Center), RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shadowElevation = 6.dp) { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium) } }
    if (host.touch && reader.ready && (view.guide || !look.guided)) Guide(look, reader is PdfReader, insets) { view.guide = false; if (!look.guided) onLook(look.copy(guided = true)) }
}

/** What only a book of text has: its notes, links and pictures. */
@Composable
internal fun BoxScope.TextAround(reader: Reader, look: ReaderLook, host: ReaderHost, view: ReaderView, insets: PaddingValues) {
    LaunchedEffect(view.tapped) {
        val (target, isNote) = view.tapped ?: return@LaunchedEffect
        if (Regex("^(https?|mailto):").containsMatchIn(target)) host.browse(target)
        else {
            val text = if (isNote) withContext(Dispatchers.Default) { reader.note(target) } else null
            if (text != null) view.note = target to text else withContext(Dispatchers.Default) { reader.find(target) }?.let { view.bars = false; reader.jump(it) }
        }
        view.tapped = null
    }
    val bottom = insets.calculateBottomPadding()
    view.note?.let { (target, text) ->
        Card(bottom.value, { view.note = null }) {
            Text(text, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), fontFamily = host.font(look.font), fontSize = (look.size - 1).sp, lineHeight = (look.size * 1.4f).sp)
            Row { TextButton({ view.note = null; view.bars = false; reader.find(target)?.let(reader::jump) }) { Text("Go to the note") }; TextButton({ view.note = null }) { Text("Close") } }
        }
    }
    view.picture?.let { Picture(reader, it, host) { view.picture = null } }
}

/** A card at the bottom, over everything else. */
@Composable
private fun BoxScope.Card(bottom: Float, onClose: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f)).clickable(NO_RIPPLE, null, onClick = onClose))
    Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp).padding(bottom = bottom.dp).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = 440.dp).clickable(NO_RIPPLE, null) {}, RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp) { Column(Modifier.padding(20.dp), content = content) }
}

/** The bar below: where you are, a slider through the book, and the way back. Without the [slider], only the way back after a jump. */
@Composable
private fun Slide(reader: OpenBook, slider: Boolean, bottom: Float) {
    var pulled by remember { mutableStateOf<Float?>(null) }
    val far = pulled ?: reader.far(reader.place).toFloat()
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 10.dp, bottom = (bottom + 8).dp)) {
            if (slider) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(pulled?.let(reader::titleAt) ?: reader.chapterTitle ?: reader.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (reader is PdfReader) reader.label(pulled?.let(reader::placeAt) ?: reader.place) else "${(far * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val before = reader.chapterStart(-1); val after = reader.chapterStart(1)
                    IconButton({ before?.let(reader::jump) }, enabled = before != null) { Pic(Icons.before, "Chapter before") }
                    Slider(far, { pulled = it }, Modifier.weight(1f).semantics { contentDescription = "Place in the book" }, onValueChangeFinished = { pulled?.let { reader.jump(reader.placeAt(it)) }; pulled = null })
                    IconButton({ after?.let(reader::jump) }, enabled = after != null) { Pic(Icons.after, "Next chapter") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(reader.left, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                if (reader.back.isNotEmpty()) TextButton(reader::goBack) { Pic(Icons.undo, null, 18.dp); Text("  Back to ${reader.label(reader.back.last()).replaceFirstChar { it.lowercase() }}") }
            }
        }
    }
}

/** What to do with the words you picked, right above or below them. */
@Composable
private fun SelectionMenu(reader: OpenBook, text: String, view: ReaderView, host: ReaderHost, tint: Tint, top: Float, bottom: Float) {
    val spot = view.spot ?: return
    val old = reader.pickedMark
    Surface(
        Modifier.layout { m, c ->
            val p = m.measure(Constraints(maxWidth = c.maxWidth - 24))
            layout(c.maxWidth, c.maxHeight) {
                val gap = 22.dp.roundToPx()
                val above = spot.top.toInt() - p.height - gap
                val y = if (above > top.dp.roundToPx()) above else (spot.bottom.toInt() + gap + 10).coerceAtMost(c.maxHeight - p.height - bottom.dp.roundToPx() - 12)
                p.place(((spot.left + spot.right) / 2 - p.width / 2).toInt().coerceIn(12, maxOf(12, c.maxWidth - p.width - 12)), y)
            }
        }, RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                Mark.Kind.entries.filter { it != Mark.Kind.BOOKMARK }.forEach { k ->
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { reader.mark(k); reader.unselect() }.semantics { contentDescription = "Highlight ${k.name.lowercase()}" }, Alignment.Center) {
                        Box(Modifier.size(26.dp).background(tint.mark(k), CircleShape).border(if (old?.kind == k) 2.5.dp else 1.dp, if (old?.kind == k) tint.text else tint.quiet.copy(alpha = .4f), CircleShape))
                    }
                }
                if (old != null) TextButton({ reader.remove(old); reader.unselect() }) { Text("Remove") }
            }
            Row {
                TextButton({ (old ?: reader.mark(Mark.Kind.YELLOW))?.let { view.write(it) }; reader.unselect() }) { Text(if (old?.note?.isNotBlank() == true) "Change note" else "Note") }
                TextButton({ view.word = text.trim().take(80); reader.unselect() }) { Text("Look up") }
                TextButton({ host.copy(text); reader.unselect() }) { Text("Copy") }
                TextButton({ reader.searched = text.trim().take(80); reader.unselect(); view.bars = true; view.panel = Panel.SEARCH }) { Text("Search") }
            }
        }
    }
}

/** What a word means, from Wiktionary, with a way to the web for the rest. */
@Composable
private fun BoxScope.Word(word: String, host: ReaderHost, bottom: Float, onClose: () -> Unit) {
    val found by produceState<List<Meaning>?>(null, word) { value = withContext(Dispatchers.IO) { runCatching { Dictionary.look(word, host::fetch) }.getOrDefault(emptyList()) } }
    Card(bottom, onClose) {
        Text(word, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f, fill = false).padding(vertical = 8.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val l = found
            when {
                l == null -> Text("Looking it up")
                l.isEmpty() -> Text(if (' ' in word) "The dictionary only knows single words and common phrases." else "Not in the dictionary, or no connection.")
                else -> l.forEach { m -> Text(m.kind, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary); m.meanings.forEachIndexed { i, t -> Text("${i + 1}. $t") } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            fun open(url: String) { host.browse(url + word.encodeToByteArray().joinToString("") { b -> (b.toInt() and 0xFF).let { c -> if (c.toChar().isLetterOrDigit() && c < 128) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') } }) }
            TextButton({ open("https://en.wikipedia.org/wiki/Special:Search?search=") }) { Text("Wikipedia") }
            TextButton({ open("https://translate.google.com/?sl=auto&text=") }) { Text("Translate") }
            Spacer(Modifier.weight(1f))
            TextButton(onClose) { Text("Close") }
        }
    }
}

// Text and light

@Composable
private fun LookLine(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) { Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp)); content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choose(options: List<Pair<T, String>>, picked: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            val on = v == picked
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable { onPick(v) }.padding(horizontal = 14.dp, vertical = 9.dp)) { Text(label, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun Tick(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(on, onChange) }
}

/** Three short pages, so that the text stays in sight above them. */
@Composable
private fun LookPanel(view: ReaderView, look: ReaderLook, onLook: (ReaderLook) -> Unit, host: ReaderHost, night: Boolean, wide: Boolean, pdf: Boolean) {
    // A PDF's letters are as they are.
    if (pdf && view.lookTab == 0) view.lookTab = 1
    Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp)) { Choose(listOf(0 to "Text", 1 to "Page", 2 to "Controls").drop(if (pdf) 1 else 0), view.lookTab) { view.lookTab = it } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        when (view.lookTab) {
            0 -> {
                LookLine("Size") {
                    val i = ReaderLook.SIZES.indexOfFirst { it >= look.size }.coerceAtLeast(0)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ onLook(look.copy(size = ReaderLook.SIZES[maxOf(i - 1, 0)])) }, Modifier.semantics { contentDescription = "Smaller text" }) { Text("A", fontSize = 15.sp) }
                        Slider(i.toFloat(), { onLook(look.copy(size = ReaderLook.SIZES[it.toInt()])) }, Modifier.weight(1f).semantics { contentDescription = "Text size" }, valueRange = 0f..ReaderLook.SIZES.lastIndex.toFloat())
                        TextButton({ onLook(look.copy(size = ReaderLook.SIZES[minOf(i + 1, ReaderLook.SIZES.lastIndex)])) }, Modifier.semantics { contentDescription = "Larger text" }) { Text("A", fontSize = 24.sp) }
                    }
                }
                LookLine("Font") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderLook.Font.entries.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { f ->
                                    val on = f == look.font
                                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable { onLook(look.copy(font = f)) }.padding(vertical = 10.dp), Alignment.Center) { Text(f.label, fontFamily = host.font(f), fontSize = 17.sp, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                                }
                            }
                        }
                    }
                }
                LookLine("Line spacing") { Choose(ReaderLook.LINES.mapIndexed { i, l -> l to listOf("Tight", "Close", "Normal", "Wide", "Widest")[i] }, look.lines) { onLook(look.copy(lines = it)) } }
                LookLine("Margins") { Choose(listOf("None", "Small", "Normal", "Wide", "Widest").mapIndexed { i, l -> i to l }, look.margin) { onLook(look.copy(margin = it)) } }
                Tick("Bolder letters", look.bold) { onLook(look.copy(bold = it)) }
                Tick("Straight right edge", look.justify) { onLook(look.copy(justify = it)) }
                if (host.touch) Tick("Break long words", look.hyphens) { onLook(look.copy(hyphens = it)) }
            }
            1 -> {
                LookLine(if (night) "Colour, while your device is in dark mode" else "Colour") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReaderLook.Paper.entries.forEach { p ->
                            val t = Tint.of(p); val on = p == (if (night) look.night else look.paper)
                            Box(Modifier.size(46.dp).clip(CircleShape).background(t.back).border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape).clickable { onLook(if (night) look.copy(night = p) else look.copy(paper = p)) }.semantics { contentDescription = "${p.label} page" }, Alignment.Center) { Text("A", color = t.text, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
                if (host.touch) LookLine("Brightness") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(Light.shown(look.brightness ?: host.brightness()), { onLook(look.copy(brightness = Light.set(it))) }, Modifier.weight(1f).semantics { contentDescription = "Brightness" })
                        Spacer(Modifier.width(10.dp))
                        Choose(listOf(true to "Phone's own"), look.brightness == null) { onLook(look.copy(brightness = null)) }
                    }
                }
                LookLine("Moving through the book") { Choose(listOf(false to "Pages", true to "Scrolling"), look.scroll) { onLook(look.copy(scroll = it)) } }
                if (wide && !look.scroll) LookLine("On a wide screen") { Choose(listOf(true to "Two pages", false to "One bigger page"), look.twoPages) { onLook(look.copy(twoPages = it)) } }
                if (pdf) Tick("Cut off the white edges", look.trim) { onLook(look.copy(trim = it)) }
                LookLine("Below the page") { Choose(ReaderLook.Footer.entries.map { it to it.label }, look.footer) { onLook(look.copy(footer = it)) } }
                Tick(if (host.touch) "Slider through the book, with the menu" else "Slider through the book", look.slider) { onLook(look.copy(slider = it)) }
                Tick("The time above the page", look.clock ?: host.touch) { onLook(look.copy(clock = it)) }
            }
            else -> {
                if (!look.scroll) LookLine(if (host.touch) "A tap at the side" else "A click at the side") { Choose(ReaderLook.Taps.entries.map { it to it.label }, look.taps) { onLook(look.copy(taps = it)) } }
                if (!look.scroll) Tick("Pages slide when they turn", look.animate) { onLook(look.copy(animate = it)) }
                if (host.touch) {
                    Tick("Volume keys turn pages", look.volumeKeys) { onLook(look.copy(volumeKeys = it)) }
                    Tick("Slide along the left edge for brightness", look.edgeLight) { onLook(look.copy(edgeLight = it)) }
                    Tick("Keep the screen from turning", look.lockRotation) { onLook(look.copy(lockRotation = it)) }
                    TextButton({ view.panel = null; view.bars = false; view.guide = true }) { Text("Show the guide to the controls") }
                }
            }
        }
    }
}

/** Brightness as a slider shows it: the eye tells dark steps apart better than bright ones. */
internal object Light {
    fun shown(b: Float): Float = kotlin.math.sqrt(b.coerceIn(0f, 1f))
    fun set(s: Float): Float = (s.coerceIn(0f, 1f).let { it * it }).coerceAtLeast(.004f)
}

/** What each part of the screen does, over the first page you read on a device. */
@Composable
internal fun BoxScope.Guide(look: ReaderLook, pdf: Boolean, insets: PaddingValues, onClose: () -> Unit) {
    val ink = Color.White
    Box(Modifier.fillMaxSize().background(Color(0xF01B1A2E)).clickable(NO_RIPPLE, null, onClick = onClose)) {
        @Composable fun say(title: String, more: String?, modifier: Modifier) = Column(modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (more != null) Text(more, color = ink.copy(alpha = .8f), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        fun way(left: Boolean) = if (look.taps.way(left) > 0) "Next page" else "Page back"
        val top = insets.calculateTopPadding(); val bottom = insets.calculateBottomPadding()
        if (!look.scroll) Row(Modifier.fillMaxSize().padding(top = top + 88.dp, bottom = bottom + 250.dp), Arrangement.spacedBy(6.dp)) {
            listOf(Zones.LEFT to way(true), Zones.RIGHT - Zones.LEFT to "Menu", 1 - Zones.RIGHT to way(false)).forEach { (w, t) -> Box(Modifier.weight(w).fillMaxHeight().background(ink.copy(alpha = .1f), RoundedCornerShape(16.dp)), Alignment.Center) { say(t, if (t == "Menu") "Size, colours, contents, search" else "Tap", Modifier) } }
        }
        say("Bookmark", "Tap the corner", Modifier.align(Alignment.TopEnd).padding(top = top + 8.dp, end = 6.dp))
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = bottom + 20.dp), Arrangement.spacedBy(9.dp)) {
            listOfNotNull(
                "Hold a word to highlight it, add a note or look it up", if (pdf) "Pinch or tap twice to see the page closer up" else "Pinch to change the size of the text", if (look.edgeLight) "Slide along the left edge for brightness" else null,
                "Tap the words at the bottom left to see pages or time left",
            ).forEach { Row { Text("•  ", color = ink); Text(it, color = ink, style = MaterialTheme.typography.bodyMedium) } }
            Button(onClose, Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color(0xFF2E2A6B))) { Text("Start reading") }
        }
    }
}

/** Where a tap goes back, opens the menu or goes on, from left to right. Going on has the most room. */
internal object Zones { const val LEFT = .26f; const val RIGHT = .66f }

// Contents, bookmarks, highlights

@Composable
private fun ContentsPanel(reader: OpenBook, host: ReaderHost, tint: Tint, onGone: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val marks = reader.marks
    val bookmarks = marks.filter { it.kind == Mark.Kind.BOOKMARK }
    val lines = marks.filter { it.kind != Mark.Kind.BOOKMARK }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Choose(listOf(0 to "Contents", 1 to "Bookmarks ${bookmarks.size}", 2 to "Highlights ${lines.size}"), tab) { tab = it } }
    if (tab == 0) {
        val toc = remember(reader.place) { reader.contents() }
        val at = toc.indexOfLast { it.here }.coerceAtLeast(0)
        val list = rememberLazyListState(maxOf(at - 3, 0))
        if (toc.isEmpty()) Text(if (reader is PdfReader) "This file has no list of contents here." else "This book has no list of contents.", Modifier.padding(20.dp), color = quiet)
        LazyColumn(Modifier.fillMaxWidth(), list) {
            itemsIndexed(toc) { _, t ->
                val on = t.here
                Row(Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).clickable { t.go(); onGone() }.padding(start = (20 + t.depth.coerceAtMost(4) * 18).dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
                    Text(t.title, Modifier.weight(1f), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
                    Text(t.label, color = quiet, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        return
    }
    val shown = if (tab == 1) bookmarks else lines
    if (shown.isEmpty()) Text(if (tab == 1) "No bookmarks yet. The ribbon in the bar at the top sets one." else if (host.touch) "Nothing highlighted yet. Hold a word, then drag to pick more." else "Nothing highlighted yet. Drag over words with the mouse.", Modifier.padding(20.dp), color = quiet)
    else TextButton({ host.copy(reader.marksText()) }, Modifier.padding(horizontal = 8.dp)) { Text("Copy all as text") }
    LazyColumn(Modifier.fillMaxWidth()) {
        items(shown, key = { it.id }) { m ->
            Row(Modifier.fillMaxWidth().clickable { reader.jump(m.place); onGone() }.padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tab == 2) Box(Modifier.padding(end = 12.dp).size(14.dp).background(tint.mark(m.kind), CircleShape))
                Column(Modifier.weight(1f)) {
                    if (m.text.isNotBlank()) Text(m.text, maxLines = if (tab == 1) 2 else 4, overflow = TextOverflow.Ellipsis)
                    if (m.note.isNotBlank()) Text(m.note, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                    Text(reader.at(m), color = quiet, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ reader.remove(m) }) { Pic(Icons.close, "Remove", 18.dp, quiet) }
            }
        }
    }
}

// Search

@Composable
private fun SearchPanel(reader: OpenBook, tint: Tint, onGone: () -> Unit) {
    var words by remember { mutableStateOf(reader.searched) }
    var found by remember { mutableStateOf<List<Hit>>(emptyList()) }
    var busy by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(words) {
        found = emptyList(); reader.searched = words
        if (words.trim().length < 2) { busy = null; return@LaunchedEffect }
        busy = 0
        delay(350)
        reader.search(words.trim(), { if (found.size <= 500) found = found + it }) { busy = it; yield(); found.size <= 500 }
        busy = null
    }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus), placeholder = { Text("Search in the book") }, singleLine = true, leadingIcon = { Pic(Icons.search, null, color = quiet) }, trailingIcon = if (words.isEmpty()) null else { { IconButton({ words = "" }) { Pic(Icons.close, "Clear", 20.dp, quiet) } } })
    if (words.trim().length >= 2) Text((if (found.size > 500) "More than 500 places" else if (found.size == 1) "1 place" else "${found.size} places") + (busy?.let { ", searching $it%" } ?: ""), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = quiet, style = MaterialTheme.typography.bodySmall)
    LazyColumn(Modifier.fillMaxWidth()) {
        items(found) { f ->
            Column(Modifier.fillMaxWidth().clickable { f.go(); onGone() }.padding(horizontal = 20.dp, vertical = 9.dp)) {
                Text(buildAnnotatedString { append(f.around.substring(0, f.from)); withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = tint.mark(Mark.Kind.YELLOW))) { append(f.around.substring(f.from, minOf(f.from + f.length, f.around.length))) }; append(f.around.substring(minOf(f.from + f.length, f.around.length))) }, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(f.label, color = quiet, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A picture over the whole screen: pinch or double tap to look closer. */
@Composable
private fun Picture(reader: Reader, name: String, host: ReaderHost, onClose: () -> Unit) {
    val img by produceState<ImageBitmap?>(null, name) { value = withContext(Dispatchers.Default) { runCatching { reader.book.bytes(name)?.let { host.picture(it, 3000, 3000) } }.getOrNull() } }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .93f)).pointerInput(Unit) { detectTransformGestures { _, pan, z, _ -> zoom = (zoom * z).coerceIn(1f, 8f); shift = if (zoom == 1f) Offset.Zero else shift + pan } }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 2.5f; shift = Offset.Zero }) { onClose() } }, Alignment.Center) {
        img?.let { Image(it, "Picture", Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y }) }
    }
}

/** After the last page: how you liked it. */
@Composable
private fun End(reader: OpenBook, tint: Tint, onClose: () -> Unit, onFinished: (Int?) -> Unit) {
    var stars by remember { mutableStateOf<Int?>(null) }
    Box(Modifier.fillMaxSize().background(tint.back).clickable(NO_RIPPLE, null) {}, Alignment.Center) {
        Column(Modifier.padding(32.dp).widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("The end", style = MaterialTheme.typography.labelLarge, color = tint.quiet)
            Text(reader.title, style = MaterialTheme.typography.headlineSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row { (1..5).forEach { n -> IconButton({ stars = if (stars == n) null else n }) { Pic(Icons.star, "$n stars", 32.dp, if (n <= (stars ?: 0)) Color(0xFFE0A030) else tint.quiet.copy(alpha = .35f)) } } }
            Button({ onFinished(stars); onClose() }) { Text("I've read it") }
            TextButton(onClose) { Text("Close without marking it read") }
            TextButton({ reader.ended = false }) { Text("Back to the last page") }
        }
    }
}
