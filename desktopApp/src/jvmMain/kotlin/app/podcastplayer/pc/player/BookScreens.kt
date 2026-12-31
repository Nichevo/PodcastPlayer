package app.podcastplayer.pc.player

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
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
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.GoodreadsMatch
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesRow
import app.podcastplayer.core.books.SeriesView
import app.podcastplayer.core.books.WatchedSeries
import app.podcastplayer.core.export.HtmlText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.time.LocalDate
import java.util.Locale

private val Border = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)

/** What the audiobook screens work with. */
class BookDesk(val books: Books, val shelves: Shelves, val room: ReadingRoom, val maker: BookMaker, val player: BookPlayer, val server: BookServer, val turn: Turn, val syncSoon: () -> Unit) {
    /** The keys, the tray and the player bar belong to a loaded book until a podcast is started. */
    val inFront: Boolean get() = player.now.value.book != null && turn.sound != Turn.Who.PODCAST

    // The page as it was left, when you come back to it from another one.
    var query by mutableStateOf("")
    var picked by mutableStateOf<String?>(null)
    val grid = LazyGridState()
    val seriesList = LazyListState()
    /** The tab to open in the pane of the book that's picked next. */
    var openTab by mutableStateOf<BookTab?>(null)
    /** Books picked to do something with together; null when that's not going on. */
    var chosen by mutableStateOf<Set<String>?>(null)

    fun choose(id: String) { chosen = chosen.orEmpty().let { if (id in it) it - id else it + id } }

    fun setStatus(id: String, to: BookStatus) {
        if (player.now.value.book?.id == id && to != BookStatus.PLAYING) player.close()
        books.setStatus(id, to)
        syncSoon()
    }

    fun setStatus(ids: Collection<String>, to: BookStatus) {
        if (player.now.value.book?.id in ids && to != BookStatus.PLAYING) player.close()
        books.setStatus(ids, to)
        syncSoon()
    }

    /** What a right click on a book offers. */
    fun menu(b: Book, d: BooksData, dropbox: Boolean): List<ContextMenuItem> = buildList {
        val s = d.state(b.id)
        val now = player.now.value
        val playing = now.playing && now.book?.id == b.id
        add(ContextMenuItem(if (playing) "Pause" else if (s.status == BookStatus.PLAYING) "Carry on" else "Play") { player.play(b.id) })
        if (s.status != BookStatus.FINISHED) add(ContextMenuItem("Mark as listened to") { setStatus(b.id, BookStatus.FINISHED) })
        if (s.status != BookStatus.NOT_STARTED) add(ContextMenuItem(if (s.status == BookStatus.FINISHED) "Mark as not listened to" else "Mark as not started") { setStatus(b.id, BookStatus.NOT_STARTED) })
        val wanted = d.wanted(b.id)
        if (dropbox || wanted) add(ContextMenuItem(if (!wanted) "Send to phone" else if (b.id in d.onPhone) "Remove from phone" else "Don't send to phone") { books.wantOnPhone(b.id, !wanted); syncSoon() })
        val paper = Series.onPaper(b.id, d.paper, d.notes)
        add(ContextMenuItem(if (paper) "I don't have it on paper" else "I have it on paper") { books.setPaper(b.id, !paper); syncSoon() })
        b.series?.let { add(shelves.watchItem(WatchedSeries(it, BookText.authors(b.author).firstOrNull().orEmpty()))) }
        BookText.authors(b.author).firstOrNull()?.let { a -> add(ContextMenuItem("More by $a") { picked = b.id; openTab = BookTab.AUTHOR }) }
        add(ContextMenuItem("Pick several books") { choose(b.id) })
        add(ContextMenuItem("Open its folder") { openFolder(b.id) })
    }

    fun openFolder(id: String) {
        runCatching { books.files(id).firstOrNull()?.parentFile?.let { java.awt.Desktop.getDesktop().open(it) } }
    }
}

internal object BookCovers {
    private val recent = LinkedHashMap<String, ImageBitmap>(64, 0.75f, true)
    private var dots = 0L

    /** Keeps the last ones, by their size: a hundred big ones weigh as much as six hundred small ones. */
    private fun keep(path: String, img: ImageBitmap) = synchronized(recent) {
        dots += img.width.toLong() * img.height - (recent.put(path, img)?.let { it.width.toLong() * it.height } ?: 0)
        val old = recent.entries.iterator()
        while (dots > 30_000_000 && recent.size > 1 && old.hasNext()) { dots -= old.next().value.let { it.width.toLong() * it.height }; old.remove() }
    }

    suspend fun load(file: File): ImageBitmap? = withContext(Dispatchers.IO) {
        synchronized(recent) { recent[file.path] } ?: runCatching {
            org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        }.getOrNull()?.also { keep(file.path, it) }
    }
}

@Composable
internal fun Cover(books: Books, b: Book, made: Int, modifier: Modifier, small: Boolean = true) {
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
internal fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text, fontSize = 13.sp, color = if (on) Color.White else Indigo, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(CircleShape).background(if (on) Indigo else Soft).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** The Audiobooks page: every book in the chosen folders, with the picked one on the right. */
@Composable
fun BooksPage(desk: BookDesk, dropbox: Boolean) {
    val books = desk.books
    val d by books.data.collectAsState()
    val now by desk.player.now.collectAsState()
    val sending by desk.server.sending.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val filter = prefs.bookFilter
    val query = desk.query
    val today = remember(d.series) { LocalDate.now().toString() }
    val views = remember(d.series, d.books, d.notes) { Series.views(d.series, d.books, d.notes, today) }
    val bySeries = prefs.booksBySeries && views.isNotEmpty()
    val picked = desk.picked
    var folders by remember { mutableStateOf(false) }
    var goodreads by remember { mutableStateOf<List<GoodreadsMatch>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var goodreadsMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = 16.dp, top = 20.dp)) {
            PageTop("Audiobooks", query, { desk.query = it }, "Search titles, authors, narrators and series") {
                fun fromGoodreads() {
                    problem = null; said = null
                    scope.launch {
                        val file = FileWindows.file("Goodreads export (.csv)") ?: return@launch
                        val found = withContext(Dispatchers.IO) { runCatching { Goodreads.parse(file.readText()) }.getOrNull() }
                        if (found == null) problem = "That isn't a Goodreads export. On goodreads.com: My Books, Import and export, Export Library."
                        else {
                            withContext(Dispatchers.IO) { books.keepGoodreads(found) }
                            val all = withContext(Dispatchers.Default) { Goodreads.match(d.books, found) }
                            goodreads = all.filter { d.state(it.book.id).status != BookStatus.FINISHED }
                        }
                    }
                }
                fun toGoodreads() {
                    problem = null; said = null
                    val list = books.notOnGoodreads()
                    if (list.isEmpty()) { said = "Every finished book here is on your Goodreads \"read\" shelf already."; return }
                    scope.launch {
                        val file = FileWindows.save("Save the file for Goodreads", "books-for-goodreads.csv") ?: return@launch
                        runCatching { file.writeText(books.goodreadsFile(list)) }
                            .onSuccess {
                                said = "${list.size} finished ${if (list.size == 1) "book" else "books"} written to ${file.name}. On goodreads.com: My Books, Import and export, choose the file." +
                                    if (books.goodreadsKnown) " Ones already on your \"read\" shelf were left out." else ""
                            }
                            .onFailure { problem = "Couldn't write the file: ${it.message}" }
                    }
                }
                Box {
                    OutlinedButton(onClick = { goodreadsMenu = true }) { Text("Goodreads ▾") }
                    DropdownMenu(goodreadsMenu, onDismissRequest = { goodreadsMenu = false }) {
                        DropdownMenuItem(text = { Text("Mark what you've read, from your export") }, onClick = { goodreadsMenu = false; fromGoodreads() })
                        DropdownMenuItem(text = { Text("Make a file of finished books for Goodreads") }, onClick = { goodreadsMenu = false; toGoodreads() })
                    }
                }
                OutlinedButton(onClick = { folders = !folders }) { Text("Book folders") }
            }
            val from = books.folders().size
            Text(
                d.scanning ?: d.looking ?: "${d.books.size} ${if (d.books.size == 1) "book" else "books"} from $from ${if (from == 1) "folder" else "folders"}",
                color = Quiet, fontSize = 13.sp,
            )
            problem?.let { Text(it, color = Red, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            said?.let { Text(it, color = Indigo, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            MakingLines(desk.maker)
            if (folders || (d.books.isEmpty() && d.scanning == null)) BookFolders(books, desk.shelves, d) { folders = false }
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
                    BookFilter.entries.forEach { f -> Pill(f.label, f == filter && !bySeries) {
                        Prefs.change { it.copy(bookFilter = f, booksBySeries = false) }
                        scope.launch { desk.grid.scrollToItem(0) }
                    } }
                    if (views.isNotEmpty()) Pill("Series", bySeries) { Prefs.change { it.copy(booksBySeries = true) } }
                    Spacer(Modifier.weight(1f))
                    if (!bySeries) Pill(if (desk.chosen == null) "Pick several" else "Stop picking", desk.chosen != null) { desk.chosen = if (desk.chosen == null) emptySet() else null }
                    if (!bySeries) Picker("Sort: ${prefs.bookSort.label}", BookSort.entries.map { it to it.label }) { s -> Prefs.change { it.copy(bookSort = s) } }
                }
                Spacer(Modifier.height(8.dp))
                val sections = remember(d.books, d.states, d.onPhone, d.wishes, filter, prefs.bookSort, query) {
                    BookShelf.arrange(d.books, d.states, filter, prefs.bookSort, query, onPhone = d.onPhone + d.wishes.filter { it.value.onPhone }.keys)
                }
                desk.chosen?.takeIf { !bySeries }?.let { ChosenBar(desk, d, it, sections.flatMap { s -> s.books }, dropbox) }
                if (bySeries) SeriesList(desk, views, d, query, today, dropbox)
                else {
                val news = views.flatMap { v -> v.rows.filter { Series.isNews(it, d.notes, today) } }
                if (news.isNotEmpty() && filter == BookFilter.ALL && query.isBlank()) Text(
                    "New in your series: " + news.take(3).joinToString(", ") { it.title } + (if (news.size > 3) " and ${news.size - 3} more" else ""),
                    color = Indigo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Soft).clickable { Prefs.change { it.copy(booksBySeries = true) } }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                if (sections.isEmpty() && d.books.isNotEmpty()) Text("No books here.", color = Quiet, modifier = Modifier.padding(top = 20.dp))
                LazyVerticalGrid(GridCells.Adaptive(150.dp), state = desk.grid, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    sections.forEachIndexed { n, section ->
                        section.title?.let { t ->
                            item(key = "title:$n", span = { GridItemSpan(maxLineSpan) }) { Text(t, fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.padding(top = 6.dp)) }
                        }
                        items(section.books, key = { it.id }) { b ->
                            ContextMenuArea(items = { desk.menu(b, d, dropbox) }) { BookTile(books, b, d, phoneLabel(b.id, d, sending), picked == b.id, desk.chosen?.contains(b.id), now.playing && now.book?.id == b.id, onClick = { if (desk.chosen != null) desk.choose(b.id) else desk.picked = b.id }, onPlay = { desk.player.play(b.id) }) }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(12.dp)) }
                }
                }
            }
        }
        val b = (picked ?: now.book?.id ?: d.states.values.filter { it.status == BookStatus.PLAYING }.maxByOrNull { it.lastPlayedAt }?.id)?.let { id -> d.books.firstOrNull { it.id == id } }
        if (b != null) key(b.id) { BookPane(desk, b, d, now, sending, dropbox, views.firstOrNull { v -> v.have.any { it.book?.id == b.id } }, today) }
    }
}

@Composable
private fun BookTile(books: Books, b: Book, d: BooksData, phone: String?, picked: Boolean, chosen: Boolean?, playing: Boolean, onClick: () -> Unit, onPlay: () -> Unit) {
    val s = d.state(b.id)
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (chosen ?: picked) Soft else Color.Transparent).clickable(onClick = onClick).padding(8.dp),
    ) {
        Box {
            Cover(books, b, d.coversMade, Modifier.fillMaxWidth().aspectRatio(1f))
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(34.dp).background(Indigo, CircleShape).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) { Text(if (playing) "❚❚" else "▶", color = Color.White, fontSize = 13.sp) }
            if (chosen != null) Box(
                Modifier.align(Alignment.TopStart).padding(6.dp).size(26.dp).background(if (chosen) Accent else Color.White, CircleShape).border(2.dp, Accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (chosen) Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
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

/** What can be done with the books picked together. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChosenBar(desk: BookDesk, d: BooksData, chosen: Set<String>, shown: List<Book>, dropbox: Boolean) {
    val list = d.books.filter { it.id in chosen }
    val toSend = list.filter { !d.wanted(it.id) }
    val onPhone = list.filter { d.wanted(it.id) }
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(if (list.isEmpty()) "Click the books you want" else "${list.size} picked", fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.align(Alignment.CenterVertically))
        if (list.isNotEmpty()) {
            fun done() { desk.chosen = null }
            Button(onClick = { desk.setStatus(chosen, BookStatus.FINISHED); done() }) { Text("Mark as listened to") }
            OutlinedButton(onClick = { desk.setStatus(chosen, BookStatus.NOT_STARTED); done() }) { Text("Mark as not listened to") }
            if (dropbox && toSend.isNotEmpty()) OutlinedButton(onClick = { desk.books.wantOnPhone(toSend.map { it.id }, true); desk.syncSoon(); done() }) { Text("Send ${toSend.size} to phone, ${size(toSend.sumOf { it.bytes })}") }
            if (onPhone.isNotEmpty()) OutlinedButton(onClick = { desk.books.wantOnPhone(onPhone.map { it.id }, false); desk.syncSoon(); done() }) { Text("Remove ${onPhone.size} from phone") }
        }
        if (shown.any { it.id !in chosen }) TextButton(onClick = { desk.chosen = chosen + shown.map { it.id } }) { Text("Pick all ${shown.size} shown") }
        if (list.isNotEmpty()) TextButton(onClick = { desk.chosen = emptySet() }) { Text("Pick none") }
    }
}

@Composable
internal fun BookFolders(books: Books, shelves: Shelves, d: BooksData, onClose: () -> Unit) {
    val shelf by shelves.data.collectAsState()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Border, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Book folders", fontWeight = FontWeight.SemiBold, color = Indigo)
        Text(
            "One list for audiobooks and ebooks: each folder gives whatever is in it and in the folders inside it. An .m4b is one book; a folder of .mp3 or other files is one book too. The files are only read, never changed.",
            color = Quiet, fontSize = 13.sp,
        )
        books.folders().forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val n = shelf.folders[f] ?: FolderCount()
                Column(Modifier.weight(1f)) {
                    Text(f, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            "${n.ebooks} ${if (n.ebooks == 1) "ebook" else "ebooks"}", "${n.audio} ${if (n.audio == 1) "audiobook" else "audiobooks"}",
                            n.checkedAt.takeIf { it > 0 }?.let { "checked ${ago(it)}" },
                        ).joinToString(" · "),
                        color = Quiet, fontSize = 12.sp, maxLines = 1,
                    )
                }
                if (n.fresh > 0) Text("+${n.fresh} new", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 6.dp))
                if (f in d.missing) Text("not there now, its books stay listed", color = Red, fontSize = 12.sp)
                TextButton(onClick = { books.removeFolder(f) }) { Text("Remove") }
            }
        }
        val prefs by Prefs.flow.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(prefs.bookSeries, onCheckedChange = { on -> Prefs.change { it.copy(bookSeries = on) }; if (on) books.rescan() })
            Text("Look up series, new books and an author's other books in Audible's public catalogue. It gets the books' Audible numbers, or title and author, nothing else.", color = Quiet, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(prefs.bookDetails, onCheckedChange = { on -> Prefs.change { it.copy(bookDetails = on) } })
            Text("Look up what your books don't say (author, pages, year, genre, cover, description) in Open Library, a free catalogue, and then in Audible's catalogue. Covers also come from Amazon, by a book's number. They get the title and author or the number, nothing else.", color = Quiet, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(prefs.bookPrices, onCheckedChange = { on -> Prefs.change { it.copy(bookPrices = on) } })
            Text("Look up what the books on Read next that you don't have cost, and which are DRM-free. Apple's shop gets their title and author, nothing else. Smashwords' whole list of books is downloaded once a week (about 150 MB) and looked through here.", color = Quiet, fontSize = 12.sp)
        }
        if (d.locked > 0) Text("${d.locked} Audible ${if (d.locked == 1) "file is" else "files are"} still locked (.aax, .aaxc) and can't be played here.", color = Quiet, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { choosing = true; scope.launch { try { FileWindows.folder("Folder with books")?.let(books::addFolder) } finally { choosing = false } } },
                enabled = !choosing,
            ) { Text("Add a folder") }
            OutlinedButton(onClick = { books.rescan() }) { Text("Check all now") }
            if (books.folders().isNotEmpty()) TextButton(onClick = onClose) { Text("Close") }
        }
    }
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
private fun SeriesList(desk: BookDesk, views: List<SeriesView>, d: BooksData, query: String, today: String, dropbox: Boolean) {
    var open by remember { mutableStateOf(emptySet<String>()) }
    val shelf by desk.shelves.data.collectAsState()
    val shown = views.filter { v -> query.isBlank() || Series.matches(v, query) }
    LazyColumn(state = desk.seriesList, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (shown.isEmpty()) item { Text("No series here.", color = Quiet) }
        items(shown, key = { it.id }) { v ->
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Border, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v.title, fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.weight(1f))
                    WatchPill(desk.shelves, shelf, WatchedSeries(v.title, v.have.firstOrNull()?.book?.author?.let(BookText::authors)?.firstOrNull().orEmpty(), id = v.id))
                }
                Text(Series.summary(v, d.states), color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                val few = Series.short(v, d.notes, today, whole = v.id in open)
                few.forEach { r -> SeriesLine(desk, r, d, today, false, dropbox) }
                if (few.size < v.rows.size) TextButton(onClick = { open = open + v.id }) { Text("Show all ${v.rows.size}") }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SeriesLine(desk: BookDesk, r: SeriesRow, d: BooksData, today: String, current: Boolean, dropbox: Boolean, lead: String = r.part.orEmpty()) {
    val news = Series.news(r, today)
    val paper = Series.onPaper(r.key, d.paper, d.notes)
    fun shop() { r.shop?.let { runCatching { java.awt.Desktop.getDesktop().browse(URI("https://www.audible.com/pd/${it.asin}")) } } }
    fun paper() { desk.books.setPaper(r.key, !paper); desk.syncSoon() }
    val menu = {
        r.book?.let { desk.menu(it, d, dropbox) }
            ?: listOf(ContextMenuItem("Look at it on Audible") { shop() }, ContextMenuItem(if (paper) "I don't have it on paper" else "I have it on paper") { paper() })
    }
    ContextMenuArea(items = menu) { Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (current) Soft else Color.Transparent)
            .clickable { r.book?.let { desk.picked = it.id } ?: shop() }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lead, color = Quiet, fontSize = 12.sp, modifier = Modifier.width(42.dp), maxLines = 1, softWrap = false)
        Column(Modifier.weight(1f)) {
            Text(r.title, fontSize = 13.sp, fontWeight = if (r.book != null) FontWeight.Medium else FontWeight.Normal, color = if (r.book != null) Color.Unspecified else Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(Series.label(r, d.states, d.paper, d.notes, today), r.inSeries).joinToString(" · "), color = if (news != null) Accent else Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (paper) "✓ Paper" else "Paper", fontSize = 11.sp, color = if (paper) Color.White else Quiet, maxLines = 1,
            modifier = Modifier.clip(CircleShape).background(if (paper) Accent else Soft).clickable { paper() }.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    } }
}

/** Everything by the author: what you have, and what else there is, newest first. */
@Composable
private fun AuthorTab(desk: BookDesk, b: Book, d: BooksData, today: String, dropbox: Boolean) {
    val names = remember(b.author) { BookText.authors(b.author) }
    var name by remember(b.author) { mutableStateOf(names.firstOrNull().orEmpty()) }
    var found by remember(name) { mutableStateOf<AuthorBooks?>(null) }
    var asking by remember(name) { mutableStateOf(true) }
    LaunchedEffect(name, d.books) {
        if (name.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            found = desk.books.byAuthor(name, ask = false)
            found = desk.books.byAuthor(name)
        }
        asking = false
    }
    val f = found
    LazyColumn {
        if (names.size > 1) item {
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Picker(name, names.map { it to it }) { name = it } }
        }
        item {
            val have = f?.rows.orEmpty().count { it.book != null }
            Text(
                when {
                    name.isEmpty() -> "The file doesn't say who wrote it."
                    f == null || (asking && f.rows.size == have) -> "Looking up what else there is by $name"
                    !f.asked && !asking && f.rows.size == have -> "$name: you have $have. " + if (Prefs.value.bookSeries) "The catalogue can't be reached now." else "Looking up books is switched off under Book folders."
                    else -> "$name: you have $have of ${f.rows.size}"
                },
                color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (f != null) items(f.rows) { r ->
            SeriesLine(desk, r, d.copy(notes = f.notes + d.notes), today, r.book?.id == b.id, dropbox, lead = (r.shop?.releasedOn?.take(4) ?: r.book?.year?.take(4)).orEmpty())
        }
    }
}

enum class BookTab(val label: String) { CHAPTERS("Chapters"), SERIES("Series"), AUTHOR("Author"), ABOUT("About"), BOOKMARKS("Bookmarks") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookPane(desk: BookDesk, b: Book, d: BooksData, now: BookNow, sending: Map<String, Sending>, dropbox: Boolean, series: SeriesView?, today: String) {
    val books = desk.books
    val s = d.state(b.id)
    val loaded = now.book?.id == b.id
    val at = if (loaded) now.positionMs else s.positionMs
    var tab by remember { mutableStateOf(desk.openTab ?: BookTab.CHAPTERS) }
    LaunchedEffect(desk.openTab) { desk.openTab?.let { tab = it; desk.openTab = null } }
    var more by remember { mutableStateOf(false) }
    fun status(to: BookStatus) = desk.setStatus(b.id, to)
    fun jump(ms: Long) {
        if (!loaded) desk.player.play(b.id) else if (!now.playing) desk.player.toggle()
        desk.player.seekTo(ms)
    }
    Column(Modifier.width(380.dp).fillMaxHeight().background(Color.White).padding(16.dp)) {
        Row {
            Cover(books, b, d.coversMade, Modifier.size(120.dp), small = false)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(b.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                b.subtitle?.let { Text(it, fontSize = 12.sp, color = Quiet, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text(b.author, fontSize = 13.sp, color = Accent, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { tab = BookTab.AUTHOR })
                if (b.narrator.isNotBlank()) Text("Read by ${b.narrator}", color = Quiet, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                b.seriesLabel?.let { Text(it, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Text(
            listOfNotNull(hm(b.durationMs), b.chapters.size.takeIf { it > 1 }?.let { "$it chapters" }, size(b.bytes), leftLabel(b, s).takeIf { s.status != BookStatus.NOT_STARTED }, "on paper too".takeIf { Series.onPaper(b.id, d.paper, d.notes) }).joinToString(" · "),
            color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
        )
        BookStars(desk, b.id, 20, Modifier.padding(top = 6.dp))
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
                        desk.openFolder(b.id)
                    })
                }
            }
        }
        PhoneBox(desk, b, d, sending, dropbox)
        FlowRow(Modifier.padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                items(series.rows) { r -> SeriesLine(desk, r, d, today, r.book?.id == b.id, dropbox) }
            }
            BookTab.AUTHOR -> AuthorTab(desk, b, d, today, dropbox)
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
        BookStars(desk, b.id, 19)
        OutlinedButton(onClick = { player.bookmark(); desk.syncSoon() }) { Text("Bookmark") }
        PlayOnButton()
        VolumeControl()
        MiniButton()
        TextButton(onClick = { player.close() }) { Text("✕") }
    }
}

/** The stars of an audiobook: the same ones the library has for the book. */
@Composable
internal fun BookStars(desk: BookDesk, id: String, size: Int = 15, modifier: Modifier = Modifier) {
    val shelf by desk.shelves.data.collectAsState()
    val b = remember(shelf.books, id) { shelf.books.firstOrNull { l -> l.audio.any { it.id == id } } } ?: return
    Stars(b.stars, size, modifier) { desk.shelves.setStars(b, it); desk.syncSoon() }
}
