package app.podcastplayer.pc.player

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.reader.BookFile
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.PdfLine
import app.podcastplayer.core.reader.ReadingFile
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.core.reader.ReadingStore
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import app.podcastplayer.reader.Panel
import app.podcastplayer.reader.Reader
import app.podcastplayer.reader.ReaderHost
import app.podcastplayer.reader.BookScreen
import app.podcastplayer.reader.OpenBook
import app.podcastplayer.reader.PdfReader
import app.podcastplayer.reader.ReaderView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.Dimension
import java.io.File
import java.net.URI
import java.time.LocalDate

/** The books you read here: where you are in each, and the one that's open. */
class ReadingRoom(private val shelves: Shelves, private val server: BookServer, private val syncSoon: () -> Unit) {
    val store = ReadingStore(File(AppFiles.dir, "reading.json"), ReadingFile.PC, ReadingFile.PHONE)
    class Open(val id: String, val title: String, val file: File)
    var open by mutableStateOf<Open?>(null); private set
    /** Goes up when the book has to come to the front. */
    var raised by mutableStateOf(0); private set

    init { server.ebooks = ::file; server.ebooksWanted = ::wanted }

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.IO) { while (isActive) { delay(5_000); runCatching { store.save() } } }

    fun read(b: LibraryBook, e: Ebook, file: File) {
        if (open?.id != e.id) open = Open(e.id, b.title, file)
        raised++
        // The phone may have got further.
        syncSoon()
    }

    fun close() { open = null; runCatching { store.save() }; syncSoon() }

    fun started(id: String) {
        val b = book(id) ?: return
        if (b.status == ReadStatus.UNREAD || b.status == ReadStatus.READ && (store.book(id)?.far ?: 1.0) < .1) shelves.setStatus(listOf(b), ReadStatus.READING)
    }

    fun finished(id: String, stars: Int?) {
        val b = book(id) ?: return
        shelves.setStatus(listOf(b), ReadStatus.READ)
        if (stars != null) shelves.setStars(b, stars)
    }
    private fun book(id: String): LibraryBook? = shelves.data.value.let { d -> d.books + d.next.mapNotNull { it.second } }.firstOrNull { b -> b.ebooks.any { it.id == id } }

    // Books for the phone

    /** The file of a book the phone may have: an open EPUB or PDF. */
    private fun file(id: String): File? = book(id)?.readable?.takeIf { it.id == id }?.let(shelves::file)?.takeIf { it.exists() }
    private fun wanted(): Boolean = store.other.value.let { it.want.isNotEmpty() || it.have.isNotEmpty() } || store.saved.value.reading.send.isNotEmpty()

    fun send(books: List<LibraryBook>) {
        val ids = books.mapNotNull { it.readable?.id }.filter { it !in store.other.value.have || it in store.saved.value.reading.take }
        store.edit { f -> f.copy(send = f.send + ids.associateWith { System.currentTimeMillis() }, take = f.take - ids.toSet()) }; syncSoon()
    }
    /** Doesn't send it after all, or takes it off the phone. Your place and marks stay. */
    fun unsend(books: List<LibraryBook>) {
        val ids = books.flatMap { b -> b.ebooks.map { it.id } }.toSet()
        store.edit { f -> f.copy(send = f.send - ids, take = f.take + ids.filter { it in store.other.value.have }.associateWith { System.currentTimeMillis() }) }; syncSoon()
    }

    /** The contents of the PDFs that are for the phone, each read once. A few at a time: they may be large and far away. */
    private fun contents(f: ReadingFile): Map<String, List<PdfLine>> {
        val phone = store.other.value
        val ids = f.send.keys + phone.want + phone.have
        val new = ids.filter { it !in f.contents }.filter { id -> book(id)?.readable?.let { it.id == id && it.form == BookForm.PDF } == true }.take(5)
        return f.contents.filterKeys { it in ids } + new.mapNotNull { id -> file(id)?.let { id to runCatching { PcPdf.contents(it) }.getOrDefault(emptyList()) } }
    }

    /** If a book's ebook or audiobook is on the phone, on its way there, or could go. */
    fun onPhone(b: LibraryBook, mine: ReadingFile, phone: ReadingFile, audio: BooksData): String? {
        val e = b.readable?.id
        return when {
            e != null && e in phone.have && e !in mine.take || b.audio.any { it.id in audio.onPhone } -> LibraryShelf.THERE
            e != null && (e in mine.send || e in phone.want) || b.audio.any { audio.wanted(it.id) } -> LibraryShelf.COMING
            e != null || b.audio.isNotEmpty() -> LibraryShelf.READY
            else -> null
        }
    }

    /** How far you are in a book, or null when it wasn't opened yet. */
    fun far(b: LibraryBook, reading: ReadingFile): BookReading? = b.ebooks.mapNotNull { reading.books[it.id] }.maxByOrNull { it.at }

    fun sync(dropbox: Dropbox) = sync(dropbox::readText, dropbox::write)
    internal fun sync(read: (String) -> String?, write: (String, ByteArray) -> Unit) = store.sync(read, write) {
        val phone = store.other.value
        val info = if (wanted()) server.info() else null
        val contents = contents(store.saved.value.reading)
        store.edit { f -> f.copy(send = f.send.filter { (id, at) -> (phone.done[id] ?: 0) < at }, take = f.take.filterKeys { it in phone.have }, server = info, contents = contents) }
    }
}

private object PcHost : ReaderHost {
    override val device = "PC"
    override val touch = false
    private fun load(name: String) = FontFamily(listOf("Regular" to (FontWeight.Normal to FontStyle.Normal), "Italic" to (FontWeight.Normal to FontStyle.Italic), "Bold" to (FontWeight.Bold to FontStyle.Normal), "BoldItalic" to (FontWeight.Bold to FontStyle.Italic)).map { (cut, how) ->
        Font("$name-$cut", PcHost::class.java.getResourceAsStream("/fonts/$name-$cut.ttf")!!.use { it.readBytes() }, how.first, how.second)
    })
    private val literata by lazy { load("Literata") }
    private val atkinson by lazy { load("Atkinson") }
    override fun font(f: ReaderLook.Font): FontFamily = when (f) { ReaderLook.Font.LITERATA -> literata; ReaderLook.Font.ATKINSON -> atkinson; ReaderLook.Font.SERIF -> FontFamily.Serif; ReaderLook.Font.SANS -> FontFamily.SansSerif }

    override fun picture(bytes: ByteArray, width: Int, height: Int): ImageBitmap? {
        val img = runCatching { Image.makeFromEncoded(bytes) }.getOrNull() ?: return null
        val share = minOf(width.toFloat() / img.width, height.toFloat() / img.height)
        if (share >= .75f) return img.toComposeImageBitmap()
        val w = (img.width * share).toInt().coerceAtLeast(1); val h = (img.height * share).toInt().coerceAtLeast(1)
        return Surface.makeRasterN32Premul(w, h).use { s -> s.canvas.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true); s.makeImageSnapshot().toComposeImageBitmap() }
    }
    override fun copy(text: String) { copyText(text) }
    override fun browse(url: String) { runCatching { java.awt.Desktop.getDesktop().browse(URI(url)) } }
    override fun fetch(url: String): String? = runCatching { Net.text(url) }.getOrNull()
    override fun today(): String = LocalDate.now().toString()
}

/** The open book, in a window of its own. */
@Composable
fun ReaderWindow(room: ReadingRoom, icon: Painter) {
    val open = room.open ?: return
    val state = rememberWindowState(size = DpSize(1180.dp, 860.dp))
    val view = remember(open.id) { ReaderView() }
    var book by remember(open.id) { mutableStateOf<OpenBook?>(null) }
    var problem by remember(open.id) { mutableStateOf<String?>(null) }
    val saved by room.store.saved.collectAsState()
    val look = saved.look
    fun full(on: Boolean) { state.placement = if (on) WindowPlacement.Fullscreen else WindowPlacement.Floating }

    fun key(ev: KeyEvent): Boolean {
        val r = book ?: return false
        if (ev.type != KeyEventType.KeyDown) return false
        val sizes = ReaderLook.SIZES
        when {
            ev.key == Key.Escape -> if (!view.back(r)) { if (state.placement == WindowPlacement.Fullscreen) full(false) else return false }
            r is PdfReader && ev.isCtrlPressed && (ev.key == Key.Equals || ev.key == Key.NumPadAdd) -> view.zoom(1)
            r is PdfReader && ev.isCtrlPressed && (ev.key == Key.Minus || ev.key == Key.NumPadSubtract) -> view.zoom(-1)
            r is PdfReader && ev.isCtrlPressed && (ev.key == Key.Zero || ev.key == Key.NumPad0) -> view.zoom(0)
            ev.key == Key.F11 -> full(state.placement != WindowPlacement.Fullscreen)
            ev.isCtrlPressed && ev.key == Key.F -> { view.bars = true; view.panel = Panel.SEARCH }
            ev.isCtrlPressed && (ev.key == Key.Equals || ev.key == Key.NumPadAdd) -> room.store.look(look.copy(size = sizes.firstOrNull { it > look.size } ?: look.size))
            ev.isCtrlPressed && (ev.key == Key.Minus || ev.key == Key.NumPadSubtract) -> room.store.look(look.copy(size = sizes.lastOrNull { it < look.size } ?: look.size))
            view.typing -> return false
            ev.isCtrlPressed && ev.key == Key.D -> if (r.ready) r.toggleBookmark()
            ev.isCtrlPressed && ev.key == Key.C -> r.picked?.let(PcHost::copy)
            ev.isCtrlPressed || view.panel != null -> return false
            ev.key == Key.DirectionRight || ev.key == Key.PageDown || ev.key == Key.DirectionDown || ev.key == Key.Spacebar && !ev.isShiftPressed -> view.turn(1)
            ev.key == Key.DirectionLeft || ev.key == Key.PageUp || ev.key == Key.DirectionUp || ev.key == Key.Spacebar -> view.turn(-1)
            ev.key == Key.Backspace -> r.goBack()
            else -> return false
        }
        return true
    }

    Window(onCloseRequest = room::close, state = state, title = open.title, icon = icon, onPreviewKeyEvent = ::key) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(420, 420) }
        LaunchedEffect(room.raised) { state.isMinimized = false; window.toFront(); window.requestFocus() }
        LaunchedEffect(open.id) {
            var file: AutoCloseable? = null
            try {
                val start = room.store.book(open.id) ?: BookReading()
                val pace = room.store.saved.value.pace
                val started = { room.started(open.id) }
                val keep = { r: BookReading, p: ReadingPace -> room.store.keep(open.id, r, p) }
                book = if (withContext(Dispatchers.IO) { BookFile.isPdf(open.file) }) {
                    val (pdf, contents) = withContext(Dispatchers.IO) { PcPdf(open.file).let { file = it; it to it.contents } }
                    PdfReader(pdf, contents, open.id, open.title, start, pace, PcHost, started, keep)
                } else Reader(withContext(Dispatchers.IO) { BookFile(open.file).let { file = it; Epub(it) } }, open.id, open.title, start, pace, PcHost, started, keep)
                room.store.other.collect { o -> o.books[open.id]?.let { book?.arrived(it) } }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = "This book can't be opened: " + (e.message ?: "its file is damaged.") } finally { runCatching { file?.close() } }
        }
        val here = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(here) { if (here) book?.resume() }
        val r = book
        when {
            problem != null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(Modifier.padding(32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { Text(problem!!); TextButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(open.file) }; room.close() }) { Text("Open it in another program") } }
            }
            r == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            else -> BookScreen(r, look, room.store::look, PcHost, isSystemInDarkTheme(), view, onClose = room::close, onFinished = { room.finished(open.id, it) })
        }
    }
}

/** If a book is on the phone, on its way there, or can be sent. */
@Composable
fun OnPhone(room: ReadingRoom, b: LibraryBook, id: String) {
    val mine by room.store.saved.collectAsState()
    val phone by room.store.other.collectAsState()
    when {
        id in mine.reading.send -> TextButton(onClick = { room.unsend(listOf(b)) }) { Text("Waiting for the Books app on the phone. Cancel", fontSize = 12.sp) }
        id in mine.reading.take -> TextButton(onClick = { room.send(listOf(b)) }) { Text("Leaves the phone once it's online. Keep it there", fontSize = 12.sp) }
        id in phone.have -> TextButton(onClick = { room.unsend(listOf(b)) }) { Text("On the phone. Take it off", fontSize = 12.sp) }
        id in phone.want -> Text("The phone asked for it. It goes over your home Wi-Fi.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        else -> TextButton(onClick = { room.send(listOf(b)) }) { Text("Send to the phone", fontSize = 12.sp) }
    }
}
