package app.podcastplayer.pc.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookFilter
import app.podcastplayer.core.books.BookShelf
import app.podcastplayer.core.books.BookSort
import app.podcastplayer.core.books.BookState
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.GoodreadsMatch
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesRow
import app.podcastplayer.core.books.SeriesView
import app.podcastplayer.core.export.HtmlText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.time.LocalDate
import java.util.Locale
import javax.swing.JFileChooser

private val Border = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)

/** What the audiobook screens work with. */
class BookDesk(val books: Books, val player: BookPlayer, val server: BookServer, val turn: Turn, val syncSoon: () -> Unit) {
    /** The keys, the tray and the player bar belong to a loaded book until a podcast is started. */
    val inFront: Boolean get() = player.now.value.book != null && turn.holder != Turn.Who.PODCAST
}

private object BookCovers {
    private val recent = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 300
    }

    suspend fun load(file: File): ImageBitmap? = withContext(Dispatchers.IO) {
        synchronized(recent) { recent[file.path] } ?: runCatching {
            org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        }.getOrNull()?.also { synchronized(recent) { recent[file.path] = it } }
    }
}

@Composable
private fun Cover(books: Books, b: Book, made: Int, modifier: Modifier, small: Boolean = true) {
    var img by remember(b.id, small) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(b.id, small, made) { if (img == null) img = BookCovers.load(books.cover(b.id, small)) }
    val i = img
    val shape = RoundedCornerShape(8.dp)
    if (i != null) Image(i, null, modifier.clip(shape), contentScale = ContentScale.Crop)
    else Box(modifier.clip(shape).background(Lavender), contentAlignment = Alignment.Center) {
        Text(b.title, color = Color.White, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(6.dp))
    }
}

/** "On phone", "Sending 64%", "Waiting for the phone", or null if it's only here. */
private fun phoneLabel(id: String, d: BooksData, sending: Map<String, Sending>): String? = when {
    !d.wanted(id) -> if (id in d.onPhone) "Leaving the phone" else null
    id in d.onPhone -> "On phone"
    else -> sending[id]?.takeIf { System.currentTimeMillis() - it.at < 60_000 }?.let { "Sending ${(it.fraction * 100).toInt()}%" } ?: "Waiting for the phone"
}

private fun leftLabel(b: Book, s: BookState): String = when (s.status) {
    BookStatus.PLAYING -> "${hm((b.durationMs - s.positionMs).coerceAtLeast(0))} left"
    BookStatus.FINISHED -> "Finished" + (s.finishedAt?.let { date(it) }?.let { " $it" } ?: "")
    BookStatus.NOT_STARTED -> hm(b.durationMs)
}

private fun size(bytes: Long): String =
    if (bytes >= 1_000_000_000) String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text, fontSize = 13.sp, color = if (on) Color.White else Indigo, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(CircleShape).background(if (on) Indigo else Soft).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** The Audiobooks page: every book in the chosen folders, with the picked one on the right. */
@Composable
fun BooksPage(desk: BookDesk, dropbox: Boolean, seriesFirst: Boolean = false) {
    val books = desk.books
    val d by books.data.collectAsState()
    val now by desk.player.now.collectAsState()
    val sending by desk.server.sending.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    var filter by remember { mutableStateOf(BookFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var bySeries by remember { mutableStateOf(seriesFirst) }
    val today = remember(d.series) { LocalDate.now().toString() }
    val views = remember(d.series, d.books, d.notes) { Series.views(d.series, d.books, d.notes, today) }
    var picked by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf(false) }
    var goodreads by remember { mutableStateOf<List<GoodreadsMatch>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = 16.dp, top = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Audiobooks", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    val from = books.folders().size
                    Text(
                        d.scanning ?: d.looking ?: "${d.books.size} ${if (d.books.size == 1) "book" else "books"} from $from ${if (from == 1) "folder" else "folders"}",
                        color = Quiet, fontSize = 13.sp,
                    )
                }
                OutlinedButton(onClick = {
                    problem = null
                    val file = pickCsv() ?: return@OutlinedButton
                    scope.launch {
                        val found = withContext(Dispatchers.IO) { runCatching { Goodreads.parse(file.readText()) }.getOrNull() }
                        if (found == null) problem = "That isn't a Goodreads export. On goodreads.com: My Books, Import and export, Export Library."
                        else {
                            withContext(Dispatchers.IO) { books.keepGoodreads(found) }
                            val all = withContext(Dispatchers.Default) { Goodreads.match(d.books, found) }
                            goodreads = all.filter { d.state(it.book.id).status != BookStatus.FINISHED }
                        }
                    }
                }) { Text("From Goodreads") }
                OutlinedButton(onClick = { folders = !folders }) { Text("Book folders") }
            }
            problem?.let { Text(it, color = Red, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            if (folders || (d.books.isEmpty() && d.scanning == null)) Folders(books, d) { folders = false }
            val matches = goodreads
            if (matches != null) {
                GoodreadsList(matches, d, onCancel = { goodreads = null }) { chosen ->
                    books.markRead(chosen)
                    desk.syncSoon()
                    goodreads = null
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BookFilter.entries.forEach { f -> Pill(f.label, f == filter && !bySeries) { filter = f; bySeries = false } }
                    if (views.isNotEmpty()) Pill("Series", bySeries) { bySeries = true }
                    Spacer(Modifier.weight(1f))
                    if (!bySeries) Picker("Sort: ${prefs.bookSort.label}", BookSort.entries.map { it to it.label }) { s -> Prefs.change { it.copy(bookSort = s) } }
                }
                OutlinedTextField(
                    query, { query = it }, placeholder = { Text("Search titles, authors, narrators and series") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).typing(),
                )
                val sections = remember(d.books, d.states, d.onPhone, d.wishes, filter, prefs.bookSort, query) {
                    BookShelf.arrange(d.books, d.states, filter, prefs.bookSort, query, onPhone = d.onPhone + d.wishes.filter { it.value.onPhone }.keys)
                }
                if (bySeries) SeriesList(views, d, query, today, onOpen = { picked = it }) { key, on -> books.setPaper(key, on); desk.syncSoon() }
                else {
                val news = views.flatMap { v -> v.rows.filter { Series.isNews(it, d.notes, today) } }
                if (news.isNotEmpty() && filter == BookFilter.ALL && query.isBlank()) Text(
                    "New in your series: " + news.take(3).joinToString(", ") { it.title } + (if (news.size > 3) " and ${news.size - 3} more" else ""),
                    color = Indigo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Soft).clickable { bySeries = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                if (sections.isEmpty() && d.books.isNotEmpty()) Text("No books here.", color = Quiet, modifier = Modifier.padding(top = 20.dp))
                LazyVerticalGrid(GridCells.Adaptive(150.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    sections.forEachIndexed { n, section ->
                        section.title?.let { t ->
                            item(key = "title:$n", span = { GridItemSpan(maxLineSpan) }) { Text(t, fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.padding(top = 6.dp)) }
                        }
                        items(section.books, key = { it.id }) { b ->
                            BookTile(books, b, d, phoneLabel(b.id, d, sending), picked == b.id, now.playing && now.book?.id == b.id, onClick = { picked = b.id }, onPlay = { desk.player.play(b.id) })
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(12.dp)) }
                }
                }
            }
        }
        val b = (picked ?: now.book?.id ?: d.states.values.filter { it.status == BookStatus.PLAYING }.maxByOrNull { it.lastPlayedAt }?.id)?.let { id -> d.books.firstOrNull { it.id == id } }
        if (b != null) key(b.id) { BookPane(desk, b, d, now, sending, dropbox, views.firstOrNull { v -> v.have.any { it.book?.id == b.id } }, today) { picked = it } }
    }
}

@Composable
private fun BookTile(books: Books, b: Book, d: BooksData, phone: String?, picked: Boolean, playing: Boolean, onClick: () -> Unit, onPlay: () -> Unit) {
    val s = d.state(b.id)
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (picked) Soft else Color.Transparent).clickable(onClick = onClick).padding(8.dp),
    ) {
        Box {
            Cover(books, b, d.coversMade, Modifier.fillMaxWidth().aspectRatio(1f))
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(34.dp).background(Indigo, CircleShape).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) { Text(if (playing) "❚❚" else "▶", color = Color.White, fontSize = 13.sp) }
        }
        if (s.status == BookStatus.PLAYING && b.durationMs > 0) {
            LinearProgressIndicator({ (s.positionMs.toFloat() / b.durationMs).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp))
        }
        Text(b.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(b.author, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(leftLabel(b, s), color = Quiet, fontSize = 12.sp, maxLines = 1)
        Text(phone ?: "PC only", color = if (phone != null) Accent else Quiet, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun Folders(books: Books, d: BooksData, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Border, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Book folders", fontWeight = FontWeight.SemiBold, color = Indigo)
        Text(
            "Books are found in these folders and the ones inside them. An .m4b is one book; a folder of .mp3 or other files is one book too. The files are only read, never changed.",
            color = Quiet, fontSize = 13.sp,
        )
        books.folders().forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (f in d.missing) Text("not there now", color = Red, fontSize = 12.sp)
                TextButton(onClick = { books.removeFolder(f) }) { Text("Remove") }
            }
        }
        val prefs by Prefs.flow.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(prefs.bookSeries, onCheckedChange = { on -> Prefs.change { it.copy(bookSeries = on) }; if (on) books.rescan() })
            Text("Look up series and their new books in Audible's public catalogue. It gets the books' Audible numbers, or title and author, nothing else.", color = Quiet, fontSize = 12.sp)
        }
        if (d.locked > 0) Text("${d.locked} Audible ${if (d.locked == 1) "file is" else "files are"} still locked (.aax, .aaxc) and can't be played here.", color = Quiet, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickFolder()?.let { books.addFolder(it) } }) { Text("Add a folder") }
            OutlinedButton(onClick = { books.rescan() }) { Text("Look again") }
            if (d.books.isNotEmpty()) TextButton(onClick = onClose) { Text("Close") }
        }
    }
}

private fun pickFolder(): File? {
    val c = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Folder with audiobooks" }
    return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
}

private fun pickCsv(): File? {
    val f = FileDialog(null as Frame?, "Goodreads export (.csv)", FileDialog.LOAD).apply { file = "*.csv"; isVisible = true }
    return f.file?.let { File(f.directory, it) }
}

/** The books found on the Goodreads "read" shelf: nothing is marked until it's confirmed here. */
@Composable
private fun GoodreadsList(matches: List<GoodreadsMatch>, d: BooksData, onCancel: () -> Unit, onMark: (List<GoodreadsMatch>) -> Unit) {
    // One you're in the middle of here may be a second listen: left for you to tick.
    var off by remember(matches) { mutableStateOf(matches.filter { !it.sure || d.state(it.book.id).status == BookStatus.PLAYING }.map { it.book.id }.toSet()) }
    val chosen = matches.filter { it.book.id !in off }
    Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
        Text(
            if (matches.isEmpty()) "No other books here are on your Goodreads \"read\" shelf."
            else "${matches.size} of your books are on your Goodreads \"read\" shelf and not marked finished here. The ones that aren't a sure match aren't ticked.",
            fontSize = 14.sp,
        )
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (matches.isNotEmpty()) Button(enabled = chosen.isNotEmpty(), onClick = { onMark(chosen) }) { Text("Mark ${chosen.size} finished") }
            OutlinedButton(onClick = onCancel) { Text(if (matches.isEmpty()) "Close" else "Cancel") }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(matches, key = { it.book.id }) { m ->
                Row(Modifier.fillMaxWidth().clickable { off = if (m.book.id in off) off - m.book.id else off + m.book.id }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(m.book.id !in off, onCheckedChange = { on -> off = if (on) off - m.book.id else off + m.book.id })
                    Column(Modifier.weight(1f)) {
                        Text(listOfNotNull(m.book.title, m.book.subtitle).joinToString(": "), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Goodreads: ${m.read.title}, ${m.read.authors.firstOrNull().orEmpty()}" + (m.read.dateRead?.let { ", read $it" } ?: "") + if (m.sure) "" else " (check this one)",
                            color = if (m.sure) Quiet else Color(0xFF8A5A12), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Every series with your books in their places. Long ones start with what you have and what's new. */
@Composable
private fun SeriesList(views: List<SeriesView>, d: BooksData, query: String, today: String, onOpen: (String) -> Unit, onPaper: (String, Boolean) -> Unit) {
    var open by remember { mutableStateOf(emptySet<String>()) }
    val shown = views.filter { v -> query.isBlank() || Series.matches(v, query) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (shown.isEmpty()) item { Text("No series here.", color = Quiet) }
        items(shown, key = { it.id }) { v ->
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Border, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Text(v.title, fontWeight = FontWeight.SemiBold, color = Indigo)
                Text(Series.summary(v, d.states), color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                val few = if (v.rows.size <= 8 || v.id in open) v.rows else v.rows.filter { it.book != null || Series.isNews(it, d.notes, today) }
                few.forEach { r -> SeriesLine(r, d, today, false, onOpen, onPaper) }
                if (few.size < v.rows.size) TextButton(onClick = { open = open + v.id }) { Text("Show all ${v.rows.size}") }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SeriesLine(r: SeriesRow, d: BooksData, today: String, current: Boolean, onOpen: (String) -> Unit, onPaper: (String, Boolean) -> Unit) {
    val news = Series.news(r, today)
    val paper = Series.onPaper(r.key, d.paper, d.notes)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (current) Soft else Color.Transparent)
            .clickable { r.book?.let { onOpen(it.id) } ?: r.shop?.let { runCatching { java.awt.Desktop.getDesktop().browse(URI("https://www.audible.com/pd/${it.asin}")) } } }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(r.part.orEmpty(), color = Quiet, fontSize = 13.sp, modifier = Modifier.width(34.dp), maxLines = 1)
        Column(Modifier.weight(1f)) {
            Text(r.title, fontSize = 13.sp, fontWeight = if (r.book != null) FontWeight.Medium else FontWeight.Normal, color = if (r.book != null) Color.Unspecified else Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Series.label(r, d.states, d.paper, d.notes, today), color = if (news != null) Accent else Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (paper) "✓ Paper" else "Paper", fontSize = 11.sp, color = if (paper) Color.White else Quiet, maxLines = 1,
            modifier = Modifier.clip(CircleShape).background(if (paper) Accent else Soft).clickable { onPaper(r.key, !paper) }.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

private enum class BookTab(val label: String) { CHAPTERS("Chapters"), SERIES("Series"), ABOUT("About"), BOOKMARKS("Bookmarks") }

@Composable
private fun BookPane(desk: BookDesk, b: Book, d: BooksData, now: BookNow, sending: Map<String, Sending>, dropbox: Boolean, series: SeriesView?, today: String, onPick: (String) -> Unit) {
    val books = desk.books
    val s = d.state(b.id)
    val loaded = now.book?.id == b.id
    val at = if (loaded) now.positionMs else s.positionMs
    var tab by remember { mutableStateOf(BookTab.CHAPTERS) }
    var more by remember { mutableStateOf(false) }
    fun status(to: BookStatus) {
        if (loaded && to != BookStatus.PLAYING) desk.player.close()
        books.setStatus(b.id, to)
        desk.syncSoon()
    }
    fun jump(ms: Long) {
        if (!loaded) desk.player.play(b.id) else if (!now.playing) desk.player.toggle()
        desk.player.seekTo(ms)
    }
    Column(Modifier.width(360.dp).fillMaxHeight().background(Color.White).padding(16.dp)) {
        Row {
            Cover(books, b, d.coversMade, Modifier.size(120.dp), small = false)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(b.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                b.subtitle?.let { Text(it, fontSize = 12.sp, color = Quiet, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text(b.author, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (b.narrator.isNotBlank()) Text("Read by ${b.narrator}", color = Quiet, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                b.seriesLabel?.let { Text(it, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Text(
            listOfNotNull(hm(b.durationMs), b.chapters.size.takeIf { it > 1 }?.let { "$it chapters" }, size(b.bytes), leftLabel(b, s).takeIf { s.status != BookStatus.NOT_STARTED }, "on paper too".takeIf { Series.onPaper(b.id, d.paper, d.notes) }).joinToString(" · "),
            color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
        )
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { desk.player.play(b.id) }) {
                Text(if (loaded && now.playing) "Pause" else if (s.status == BookStatus.PLAYING) "Carry on" else if (s.status == BookStatus.FINISHED) "Play again" else "Play")
            }
            if (s.status == BookStatus.FINISHED) OutlinedButton(onClick = { status(BookStatus.NOT_STARTED) }) { Text("Not finished") }
            else OutlinedButton(onClick = { status(BookStatus.FINISHED) }) { Text("Mark finished") }
            Box {
                TextButton(onClick = { more = true }) { Text("⋯") }
                DropdownMenu(more, onDismissRequest = { more = false }) {
                    if (s.status != BookStatus.NOT_STARTED) DropdownMenuItem(text = { Text("Mark not started") }, onClick = { more = false; status(BookStatus.NOT_STARTED) })
                    if (s.status != BookStatus.PLAYING) DropdownMenuItem(text = { Text("Mark playing") }, onClick = { more = false; status(BookStatus.PLAYING) })
                    val paper = Series.onPaper(b.id, d.paper, d.notes)
                    DropdownMenuItem(text = { Text(if (paper) "I don't have it on paper" else "I have it on paper") }, onClick = { more = false; books.setPaper(b.id, !paper); desk.syncSoon() })
                    DropdownMenuItem(text = { Text("Open its folder") }, onClick = {
                        more = false
                        runCatching { books.files(b.id).firstOrNull()?.parentFile?.let { java.awt.Desktop.getDesktop().open(it) } }
                    })
                }
            }
        }
        PhoneBox(desk, b, d, sending, dropbox)
        Row(Modifier.padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BookTab.entries.filter { it != BookTab.SERIES || series != null }.forEach { t -> Pill(t.label, t == tab) { tab = t } }
        }
        when (tab) {
            BookTab.CHAPTERS -> {
                val cur = b.chapterAt(at)
                val list = rememberLazyListState(initialFirstVisibleItemIndex = (cur - 2).coerceAtLeast(0))
                if (b.chapters.isEmpty()) Text("This book has no chapter marks.", color = Quiet, fontSize = 13.sp)
                LazyColumn(state = list) {
                    itemsIndexed(b.chapters) { i, c ->
                        val on = i == cur && s.status == BookStatus.PLAYING
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) Soft else Color.Transparent)
                                .clickable { jump(c.startMs) }.padding(horizontal = 8.dp, vertical = 7.dp),
                        ) {
                            Text(c.title, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(clock(b.chapterEnd(i) - c.startMs), color = Quiet, fontSize = 12.sp)
                        }
                    }
                }
            }
            BookTab.SERIES -> if (series != null) LazyColumn {
                item { Text("${series.title}: ${Series.summary(series, d.states)}", color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp)) }
                items(series.rows) { r -> SeriesLine(r, d, today, r.book?.id == b.id, onPick) { key, on -> books.setPaper(key, on); desk.syncSoon() } }
            }
            BookTab.ABOUT -> Column(Modifier.verticalScroll(rememberScrollState())) {
                val about = remember(b.id) { b.about?.let { HtmlText.toMarkdown(it) }.orEmpty() }
                Text(about.ifBlank { "The file has no description." }, fontSize = 13.sp, color = if (about.isBlank()) Quiet else Color.Unspecified)
                b.year?.let { Text("Released $it", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
            BookTab.BOOKMARKS -> {
                val marks = s.bookmarks
                if (marks.isEmpty()) Text("None yet. The Bookmark button in the player bar saves the place you're at.", color = Quiet, fontSize = 13.sp)
                LazyColumn {
                    items(marks, key = { it.at }) { m ->
                        Row(Modifier.fillMaxWidth().clickable { jump(m.positionMs) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.note.ifBlank { b.chapters.getOrNull(b.chapterAt(m.positionMs))?.title ?: "Bookmark" }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(clock(m.positionMs), color = Quiet, fontSize = 12.sp)
                            }
                            TextButton(onClick = { books.change(b.id) { it.withoutMark(m.at, System.currentTimeMillis()) }; desk.syncSoon() }) { Text("✕") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneBox(desk: BookDesk, b: Book, d: BooksData, sending: Map<String, Sending>, dropbox: Boolean) {
    val label = phoneLabel(b.id, d, sending)
    val wanted = d.wanted(b.id)
    val error by desk.server.error.collectAsState()
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(Soft, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label ?: "Only on this PC", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
                when {
                    !dropbox -> "Connect Dropbox in Settings first: that's how the two find each other."
                    error != null -> error.orEmpty()
                    b.id in d.onPhone && wanted -> "Same place on both."
                    wanted -> "It goes over your home Wi-Fi while the phone is on it. If Windows asks, allow private networks."
                    else -> "${size(b.bytes)} on the phone, sent over your home Wi-Fi."
                },
                color = Quiet, fontSize = 12.sp,
            )
        }
        TextButton(enabled = dropbox || wanted, onClick = {
            desk.books.wantOnPhone(b.id, !wanted)
            desk.syncSoon()
        }) { Text(if (!wanted) "Send to phone" else if (b.id in d.onPhone) "Remove from phone" else "Cancel") }
    }
}

/** The player bar while a book is loaded: the slider is the chapter, the whole book is in words. */
@Composable
fun BookBar(desk: BookDesk, now: BookNow) {
    val b = now.book ?: return
    val player = desk.player
    val i = now.chapter
    val start = b.chapters.getOrNull(i)?.startMs ?: 0
    val end = if (i >= 0) b.chapterEnd(i) else b.durationMs
    val length = (end - start).coerceAtLeast(1)
    var dragging by remember(b.id, i) { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    val prefs by Prefs.flow.collectAsState()
    val d by desk.books.data.collectAsState()
    val pos = dragging?.let { start + (it * length).toLong() } ?: now.positionMs
    Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = i >= 0, onClick = { player.chapter(-1) }) { Text("|◀") }
        TextButton(onClick = { player.skip(-prefs.skipBackSec * 1000L) }) { Text("⟲ ${prefs.skipBackSec}") }
        Box(Modifier.size(48.dp).background(Indigo, CircleShape).clickable { player.toggle() }, contentAlignment = Alignment.Center) {
            Text(if (now.playing) "❚❚" else "▶", color = Color.White, fontSize = 18.sp)
        }
        TextButton(onClick = { player.skip(prefs.skipForwardSec * 1000L) }) { Text("${prefs.skipForwardSec} ⟳") }
        TextButton(enabled = i in 0 until b.chapters.lastIndex, onClick = { player.chapter(1) }) { Text("▶|") }
        Spacer(Modifier.width(8.dp))
        Cover(desk.books, b, d.coversMade, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(b.title, b.chapters.getOrNull(i)?.title).distinct().joinToString(" · "),
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Slider(
                value = ((pos - start).toFloat() / length).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { player.seekTo(start + (it * length).toLong()) }; dragging = null },
                modifier = Modifier.height(24.dp),
            )
            Row {
                Text(clock(pos - start), color = Quiet, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                val error = now.error
                if (error != null) Text(error, color = Red, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else Text(
                    listOfNotNull(
                        if (i >= 0) "Chapter ${i + 1} of ${b.chapters.size}" else null,
                        "Whole book ${(pos * 100 / b.durationMs.coerceAtLeast(1))}%",
                        "${hm(((b.durationMs - pos) / now.speed).toLong().coerceAtLeast(0))} left at ${speedLabel(now.speed)}",
                    ).joinToString(" · "),
                    color = Quiet, fontSize = 12.sp, maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text("−${clock(end - pos)}", color = Quiet, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Box {
            OutlinedButton(onClick = { speedMenu = true }) { Text(speedLabel(now.speed)) }
            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                SPEEDS.forEach { s -> DropdownMenuItem(text = { Text(speedLabel(s)) }, onClick = { player.setSpeed(s); speedMenu = false }) }
            }
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { player.bookmark(); desk.syncSoon() }) { Text("Bookmark") }
        TextButton(onClick = { player.close() }) { Text("✕") }
    }
}
