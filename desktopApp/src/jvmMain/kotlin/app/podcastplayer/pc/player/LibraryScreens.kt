package app.podcastplayer.pc.player

import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import app.podcastplayer.core.books.Bets
import app.podcastplayer.core.books.Bet
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookLink
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Facet
import app.podcastplayer.core.books.FacetOption
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryFiles
import app.podcastplayer.core.books.LibraryGroup
import app.podcastplayer.core.books.LibraryPageData
import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.books.LibrarySort
import app.podcastplayer.core.books.LibraryView
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.Reading
import app.podcastplayer.core.books.SavedView
import app.podcastplayer.core.books.Series
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.time.LocalDate

private val Line = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)
private val Green = Color(0xFF1A6B45)
private val GreenSoft = Color(0xFFE3F4EC)
private val Amber = Color(0xFF8A5200)
private val AmberSoft = Color(0xFFFFF1DA)

/** Books that are in the library as an ebook: a file, or on the Kindle. */
fun isEbook(b: LibraryBook): Boolean = b.forms.any { it == BookForm.EPUB || it == BookForm.PDF || it == BookForm.KINDLE }

/** The Library, Ebooks and Read next pages as they were left. */
class ShelfDesk(val shelves: Shelves, val room: ReadingRoom, val maker: BookMaker) {
    var query by mutableStateOf("")
    var picked by mutableStateOf<String?>(null)
    /** Books picked to do something with together; null when that's not going on. */
    var chosen by mutableStateOf<Set<String>?>(null)
    /** The facets of which every option is shown. */
    var whole by mutableStateOf(emptySet<Facet>())
    var shut by mutableStateOf(setOf(Facet.SHELF, Facet.AUTHOR, Facet.YEAR_READ, Facet.FOLDER, Facet.STARS))
    var adding by mutableStateOf("")
    /** Read next with the best bets on top, instead of your own order. */
    var bestFirst by mutableStateOf(false)
    /** Which books are on the phone, by their id: see [LibraryShelf.THERE]. */
    var phone by mutableStateOf<Map<String, String>>(emptyMap())
    val list = LazyListState()
    val grid = LazyGridState()
    /** The book an audiobook is about to be made of, while its voice and chapters are chosen. */
    var making by mutableStateOf<String?>(null)

    /** Only asked of a book without a recording. */
    fun canMake(b: LibraryBook) = b.audio.isEmpty() && BookMaker.cant(b) == null && maker.list.value.none { it.job.key == b.id }

    fun choose(id: String) { chosen = chosen.orEmpty().let { if (id in it) it - id else it + id } }

    /** Opens a book: here when it's an EPUB or a PDF, otherwise, or with [elsewhere], in the program Windows has for it. */
    fun open(b: LibraryBook, elsewhere: Boolean = false): String? {
        val e = b.opens ?: return "There's no file of it that opens here."
        val f = shelves.file(e)?.takeIf { it.exists() } ?: return "Its file isn't there now."
        if (b.readable != null && !elsewhere) { room.read(b, e, f); return null }
        return runCatching { java.awt.Desktop.getDesktop().open(f) }.exceptionOrNull()?.let { "Windows has no program for .${f.extension} files yet." }
    }

    fun openFolder(b: LibraryBook) { shelves.files(b).firstOrNull { it.exists() }?.parentFile?.let { runCatching { java.awt.Desktop.getDesktop().open(it) } } }

    fun menu(b: LibraryBook): List<ContextMenuItem> = buildList {
        if (b.opens != null) add(ContextMenuItem(openWord(b)) { open(b) })
        if (b.readable != null) add(ContextMenuItem("Open in another program") { open(b, elsewhere = true) })
        add(ContextMenuItem("Put on Read next") { shelves.addNext(listOf(FoundBook(b.title, b.author, book = b)), later = false) })
        if (b.readable != null) b.readable!!.id.let { id ->
            val mine = room.store.saved.value.reading
            if (id in mine.send) add(ContextMenuItem("Don't send to the phone") { room.unsend(listOf(b)) })
            else if (id in room.store.other.value.have && id !in mine.take) add(ContextMenuItem("Take off the phone") { room.unsend(listOf(b)) })
            else add(ContextMenuItem("Send to the phone") { room.send(listOf(b)) })
        }
        if (canMake(b)) add(ContextMenuItem("Make an audiobook") { picked = b.id; making = b.id })
        ReadStatus.entries.filter { it != b.status }.forEach { s -> add(ContextMenuItem(action(s)) { shelves.setStatus(listOf(b), s) }) }
        add(ContextMenuItem(if (BookForm.PAPER in b.forms) "I don't have it on paper" else "I have it on paper") { shelves.setForm(listOf(b), BookForm.PAPER, BookForm.PAPER !in b.forms) })
        if (b.ebooks.none { it.form == BookForm.KINDLE }) add(ContextMenuItem(if (BookForm.KINDLE in b.forms) "I don't have it on Kindle" else "I have it on Kindle") { shelves.setForm(listOf(b), BookForm.KINDLE, BookForm.KINDLE !in b.forms) })
        add(ContextMenuItem("Look up cover and details again") { shelves.lookAgain(listOf(b)) })
        add(ContextMenuItem("Pick several books") { choose(b.id) })
        if (b.ebooks.isNotEmpty() || b.audio.isNotEmpty()) add(ContextMenuItem("Open its folder") { openFolder(b) })
    }
}

private fun openWord(b: LibraryBook) = if (b.readable != null) "Read" else "Open"

private fun action(s: ReadStatus) = when (s) { ReadStatus.UNREAD -> "Mark as not read"; ReadStatus.READING -> "I'm reading it now"; ReadStatus.READ -> "Mark as read" }

private fun statusText(b: LibraryBook): String = when (b.status) {
    ReadStatus.UNREAD -> if (b.wanted) "Want to read" else "Not read"
    ReadStatus.READING -> "Reading" + (b.startedOn?.let { " since ${Series.day(it)}" } ?: "")
    ReadStatus.READ -> "Read" + (b.finishedOn?.let { " ${Series.day(it)}" } ?: "") + if (b.timesRead > 1) ", ${b.timesRead} times" else ""
}

@Composable
private fun Chip(text: String, ink: Color = Quiet, paper: Color = Color(0xFFF0EEF6)) =
    Text(text, color = ink, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(paper).padding(horizontal = 7.dp, vertical = 3.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Forms(b: LibraryBook, phone: String? = null) = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (!b.have) Chip("No copy known", Amber, AmberSoft)
    b.forms.sorted().forEach { f -> if (f == BookForm.KINDLE || f == BookForm.PAPER) Chip(f.label, Amber, AmberSoft) else if (f == BookForm.AUDIO) Chip(f.label, Accent, Soft) else Chip(f.label) }
    if (phone == LibraryShelf.THERE) Chip("On the phone", Green, GreenSoft) else if (phone == LibraryShelf.COMING) Chip("Going to the phone", Green, GreenSoft)
}

@Composable
private fun ShelfCover(shelves: Shelves, b: LibraryBook, made: Int, modifier: Modifier, small: Boolean = true, letters: Int = 9) {
    val img by produceState<ImageBitmap?>(null, b.id, made, small) {
        value = shelves.covers(b, small).firstNotNullOfOrNull { f -> withContext(Dispatchers.IO) { f.takeIf { it.exists() } }?.let { BookCovers.load(it) } }
    }
    val i = img
    val shape = RoundedCornerShape(5.dp)
    if (i != null) Image(i, null, modifier.clip(shape).background(Soft), contentScale = ContentScale.Crop)
    else Box(modifier.clip(shape).background(TINTS[Math.floorMod(b.id.hashCode(), TINTS.size)]), contentAlignment = Alignment.TopStart) {
        Text(b.title, color = Color.White, fontSize = letters.sp, lineHeight = (letters + 2).sp, overflow = TextOverflow.Clip, modifier = Modifier.padding((letters / 3).dp))
    }
}

private val TINTS = listOf(0xFF2E2A6B, 0xFF24466B, 0xFF1F5F54, 0xFF7A2F3B, 0xFF5C6B2E, 0xFF8A4B78, 0xFF4A4E8C, 0xFF6B5B3E).map { Color(it) }

/** Which books are on the phone, for the lists. */
@Composable
private fun onPhone(books: Books, desk: ShelfDesk): Map<String, String> {
    val d by desk.shelves.data.collectAsState()
    val audio by books.data.collectAsState()
    val mine by desk.room.store.saved.collectAsState()
    val phone by desk.room.store.other.collectAsState()
    val now = remember(d.books, audio.onPhone, audio.wishes, mine.reading.send, phone) { d.books.mapNotNull { b -> desk.room.onPhone(b, mine.reading, phone, audio)?.let { b.id to it } }.toMap() }
    SideEffect { desk.phone = now }
    return now
}

/** Every book you have in any form, or only the ebooks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryPage(books: Books, desk: ShelfDesk, ebooks: Boolean, onListen: (String) -> Unit) {
    val shelves = desk.shelves
    val d by shelves.data.collectAsState()
    val audio by books.data.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val view = if (ebooks) prefs.ebooksView else prefs.libraryView
    fun change(v: LibraryView) = Prefs.change { if (ebooks) it.copy(ebooksView = v) else it.copy(libraryView = v) }
    val all = remember(d.books, ebooks) { if (ebooks) d.books.filter(::isEbook) else d.books }
    val query = desk.query
    val phone = onPhone(books, desk)
    val page = remember(all, view, query, d.where, phone) { LibraryShelf.page(all, view, query, { d.where[it.id].orEmpty() }) { phone[it.id] } }
    val scope = rememberCoroutineScope()
    var folders by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var amazon by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf(shelves.problem) }
    var asking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    // Another search or order starts at the top; coming back to the page doesn't.
    var last by remember { mutableStateOf(view to query) }
    LaunchedEffect(view, query) { if (last != view to query) { last = view to query; desk.list.scrollToItem(0); desk.grid.scrollToItem(0) } }
    val picked = desk.picked?.let { id -> d.books.firstOrNull { it.id == id || id in it.keys } }

    fun bring(title: String, take: (String) -> String?, wrong: String, files: String = "*.csv") {
        said = null; problem = null
        val file = pickCsv(title, files) ?: return
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { take(file.readText()) }.getOrNull() }
            if (done == null) problem = wrong else said = done
        }
    }
    fun goodreads() = bring("Goodreads export (.csv)", { t ->
        Goodreads.parse(t)?.let { books.keepGoodreads(it); "${it.size} books read from Goodreads, with your stars, reviews, shelves and dates. Load a newer export any time: what you noted here stays." }
    }, "That isn't a Goodreads export. On goodreads.com: My Books, Import and export, Export Library.")
    fun list(form: BookForm, name: String) = bring("List of $name books (.csv)", { t -> shelves.addList(t, form)?.let { "$it books read from the list." } }, "That list has no \"Title\" column. It should be a .csv with Title and Author, and Bought and ISBN if you have them.")

    fun amazonPage() = bring("Saved Amazon page (.html)", shelves::addAmazon, "No books found on that page. Scroll to its end before saving it, and save it as a complete web page (.html).", "*.html;*.htm")

    Row(Modifier.fillMaxSize()) {
        if (prefs.libraryFilters) Filters(desk, page, view, ebooks, ::change)
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 20.dp, end = 16.dp, top = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (ebooks) "Ebooks" else "Library", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    val others = d.books.size - d.have
                    Text(
                        d.scanning ?: audio.scanning ?: ((if (!d.ready) "Putting your books together"
                        else if (ebooks) BookForm.entries.take(3).map { f -> "${all.count { f in it.forms }} ${f.label}" }.joinToString(" · ")
                        else "${d.have} books you have" + if (others > 0) " · $others more on Goodreads with no copy known" else "")) + d.looking?.let { " · looking up " + (if (it.startsWith("cover")) it else "details, $it") }.orEmpty(),
                        color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Pill(if (prefs.libraryTable) "Covers" else "Table", false) { Prefs.change { it.copy(libraryTable = !it.libraryTable) } }
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text("Bring in books ▾", maxLines = 1, softWrap = false) }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        @Composable fun item(t: String, go: () -> Unit) = DropdownMenuItem(text = { Text(t) }, onClick = { menu = false; go() })
                        item("Book folders") { folders = !folders }
                        item("Goodreads, from its export file") { goodreads() }
                        item("Kindle library or wish list, from a saved Amazon page") { amazon = true }
                        item("Kindle books, from a list (.csv)") { list(BookForm.KINDLE, "Kindle") }
                        item("Paper books, from a list (.csv)") { list(BookForm.PAPER, "paper") }
                        item("Save the library as a spreadsheet") {
                            saveCsv("Save the library", "my-books.csv")?.let { f ->
                                runCatching { f.writeText(LibraryFiles.export(all)) }.onSuccess { said = "${all.size} books written to ${f.name}." }.onFailure { problem = "Couldn't write the file: ${it.message}" }
                            }
                        }
                    }
                }
            }
            problem?.let { Text(it, color = Red, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            said?.let { Text(it, color = Indigo, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).clickable { said = null }) }
            MakingLines(desk.maker)
            if (amazon) AmazonHelp({ amazon = false }) { amazon = false; amazonPage() }
            if (folders || (d.ready && books.folders().isEmpty() && d.books.isEmpty())) BookFolders(books, shelves, audio) { folders = false }

            OutlinedTextField(
                query, { desk.query = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).typing(),
                placeholder = { Text("Do I already have this? Title, author, series or ISBN", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = if (query.isEmpty()) null else { { Text("✕", color = Quiet, modifier = Modifier.clickable { desk.query = "" }.padding(8.dp)) } },
            )
            if (query.trim().length > 2) Check(desk, d, query, page.shown) { change(view.copy(picked = emptyMap())) }
            if (d.fresh > 0) Notice("${d.fresh} new ebook ${if (d.fresh == 1) "file" else "files"} in your folders since you last looked", "Show them", { change(view.copy(sort = LibrarySort.ADDED, down = true, group = LibraryGroup.NONE)); shelves.looked() }, "OK", { shelves.looked() })
            if (d.asks.isNotEmpty()) Notice("${d.asks.size} ${if (d.asks.size == 1) "book may be" else "books may be"} the same as another one here", if (asking) "Later" else "Have a look", { asking = !asking })
            if (d.unsure.isNotEmpty()) Notice("${d.unsure.size} ${if (d.unsure.size == 1) "book" else "books"} without an author may be found: say which ${if (d.unsure.size == 1) "it is" else "they are"}", if (naming) "Later" else "Have a look", { naming = !naming })
            if (asking && d.asks.isNotEmpty()) Asks(desk, d)
            else if (naming && d.unsure.isNotEmpty()) Unsure(desk, d)
            else {
                Bar(desk, d, page, view, all, ebooks, prefs.libraryFilters, ::change)
                desk.chosen?.let { Chosen(desk, d, it, page) }
                if (page.shown == 0 && d.ready) Text(if (d.books.isEmpty()) "Nothing here yet. Choose a folder with books, or load your Goodreads export, under Bring in books." else "No books fit these filters.", color = Quiet, modifier = Modifier.padding(top = 20.dp))
                if (page.shown == 0) Unit else if (prefs.libraryTable) Table(desk, d, page, view, ::change) else Covers(desk, d, page)
            }
        }
        if (picked != null) key(picked.id) { Pane(desk, picked, d, onListen) }
    }
}

/** The answer to "do I already have this?", whatever the filters are. Never "you don't own it": lists of paper books have holes. */
@Composable
private fun Check(desk: ShelfDesk, d: ShelvesData, query: String, shown: Int, onAll: () -> Unit) {
    val said = BookText.plain(query)
    fun whole(b: LibraryBook) = BookText.plain(b.title) == said || BookText.plain("${b.title} ${b.author}") == said
    val found = remember(d.books, query) { d.books.filter { LibraryShelf.matches(it, query) }.sortedWith(compareByDescending<LibraryBook> { whole(it) }.thenByDescending { it.have }.thenByDescending { it.status == ReadStatus.READ }.thenBy { it.title.length }) }
    val best = found.firstOrNull()
    // A word that's in several titles says nothing about the one you mean.
    val sure = best != null && (found.size == 1 || whole(best))
    val (ink, paper) = if (best != null && !sure) Indigo to Soft else if (best?.have == true) Green to GreenSoft else Amber to AmberSoft
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).background(paper, RoundedCornerShape(10.dp)).then(if (best != null && sure) Modifier.clickable { desk.picked = best.id } else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (best != null && sure) ShelfCover(desk.shelves, best, d.coversMade, Modifier.size(28.dp, 41.dp), letters = 6)
        Column(Modifier.weight(1f)) {
            Text(if (best == null) "Not found" else if (!sure) "${found.size} books fit, you have ${found.count { it.have }} of them" else if (best.have) "You have it: ${best.title}" else if (best.status == ReadStatus.READ) "You've read it, but no copy is known: ${best.title}" else "On your Goodreads list, no copy known: ${best.title}", color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (best == null) "It may still be on a shelf: paper books are only known here if they were put in."
                else if (!sure) "Type more of the title for a plain answer."
                else listOfNotNull(best.author, best.forms.sorted().joinToString(" and ") { it.label }.ifEmpty { null }, statusText(best), (found.size - 1).takeIf { it > 0 }?.let { "$it more like it" }).joinToString(" · "),
                color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!sure && shown < found.size) TextButton(onClick = onAll) { Text("Show all ${found.size}, without filters") }
    }
}

@Composable
private fun Notice(text: String, yes: String, onYes: () -> Unit, no: String? = null, onNo: () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp).background(Soft, RoundedCornerShape(10.dp)).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, color = Indigo, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2)
    TextButton(onClick = onYes) { Text(yes) }
    if (no != null) TextButton(onClick = onNo) { Text(no) }
}

@Composable
private fun Asks(desk: ShelfDesk, d: ShelvesData) = LazyColumn(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items(d.asks, key = { it.question }) { q ->
        Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(q.a, q.b).forEach { b ->
                Row(Modifier.weight(1f).clickable { desk.picked = b.id }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShelfCover(desk.shelves, b, d.coversMade, Modifier.size(38.dp, 55.dp), letters = 7)
                    Column {
                        Text(b.title, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(b.author.ifBlank { "Author not known" }, b.seriesLabel, b.year).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Forms(b, desk.phone[b.id])
                    }
                }
            }
            Button(onClick = { desk.shelves.answer(q, true) }) { Text("Same book", maxLines = 1, softWrap = false) }
            OutlinedButton(onClick = { desk.shelves.answer(q, false) }) { Text("Two books", maxLines = 1, softWrap = false) }
        }
    }
}

/** Books without an author, with what the catalogue has under that title. */
@Composable
private fun Unsure(desk: ShelfDesk, d: ShelvesData) = LazyColumn(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items(d.unsure, key = { it.first.id }) { (b, maybe) ->
        Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.clickable { desk.picked = b.id }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShelfCover(desk.shelves, b, d.coversMade, Modifier.size(30.dp, 44.dp), letters = 6)
                Column(Modifier.weight(1f)) {
                    Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val file = remember(b) { desk.shelves.files(b).firstOrNull()?.path }
                    Text(file ?: "Author not known", color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { desk.shelves.noneOfThese(b) }) { Text(if (maybe.size == 1) "Not this one" else "None of these") }
            }
            maybe.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(f.author, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(f.title, f.year, f.pages?.let { "$it pages" }, f.genres.firstOrNull()).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = { desk.shelves.take(b, f) }) { Text("It's this one", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

/** How to save a page that has your books on it. Amazon lets no other program read them. */
@Composable
private fun AmazonHelp(onClose: () -> Unit, onPick: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(top = 12.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Text("From a saved Amazon page", fontWeight = FontWeight.SemiBold, color = Indigo)
    Text("Amazon lets no other app read your lists, but a page you save yourself has them on it. Nothing is sent anywhere.", color = Quiet, fontSize = 13.sp)
    Text("1.  Open the page in your browser, signed in: your Kindle library, or a wish list.", fontSize = 13.sp)
    Text("2.  Scroll to the very end, so every book is on it.", fontSize = 13.sp)
    Text("3.  Press Ctrl+S and save it as \"Webpage, Complete\". \"HTML only\" leaves the books out.", fontSize = 13.sp)
    Text("Kindle books go in the library as \"Kindle\". Books on a wish list go on Read next, under Next.", color = Quiet, fontSize = 13.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPick) { Text("Choose the saved page") }
        OutlinedButton(onClick = { browse("https://read.amazon.com/kindle-library") }) { Text("Open Kindle library") }
        OutlinedButton(onClick = { browse("https://www.amazon.com/hz/wishlist/ls") }) { Text("Open wish lists") }
        TextButton(onClick = onClose) { Text("Close") }
    }
}

private fun browse(url: String) { runCatching { java.awt.Desktop.getDesktop().browse(URI(url)) } }

// ---------- Filters and order ----------

@Composable
private fun Filters(desk: ShelfDesk, page: LibraryPageData, view: LibraryView, ebooks: Boolean, change: (LibraryView) -> Unit) = Column(
    Modifier.width(214.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Filters", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (view.picked.isNotEmpty()) Text("Clear all", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { change(view.copy(picked = emptyMap())) })
    }
    Facet.entries.filter { !(ebooks && it == Facet.COPY) }.forEach { f ->
        val options = page.facets.getValue(f)
        if (options.isEmpty()) return@forEach
        val shut = f in desk.shut && options.none { it.on }
        Row(Modifier.fillMaxWidth().clickable { desk.shut = if (f in desk.shut) desk.shut - f else desk.shut + f }.padding(top = 12.dp, bottom = 4.dp)) {
            Text(f.label, color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(if (shut) "›" else "⌄", color = Quiet, fontSize = 13.sp)
        }
        if (shut) return@forEach
        // The ticked ones stay in sight in a long list.
        val few = if (f in desk.whole || options.size <= 7) options else (options.filter { it.on } + options.filter { !it.on }.take(5)).let { s -> options.filter { it in s } }
        few.take(200).forEach { o -> FilterLine(o) { change(view.toggle(f, o.key)) } }
        if (few.size < options.size) Text("${options.size - few.size} more", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { desk.whole = desk.whole + f }.padding(vertical = 3.dp))
        else if (f in desk.whole && options.size > 7) Text("Fewer", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { desk.whole = desk.whole - f }.padding(vertical = 3.dp))
    }
}

@Composable
private fun FilterLine(o: FacetOption, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    Tick(o.on)
    Text(o.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
    Text("${o.count}", color = Quiet, fontSize = 12.sp)
}

@Composable
internal fun Tick(on: Boolean) = Box(
    Modifier.size(15.dp).clip(RoundedCornerShape(4.dp)).then(if (on) Modifier.background(Indigo) else Modifier.border(1.5.dp, Color(0xFFB9B4D6), RoundedCornerShape(4.dp))), contentAlignment = Alignment.Center,
) { if (on) Text("✓", color = Color.White, fontSize = 10.sp, lineHeight = 10.sp) }

/** Saved views, the filters that are on, and the order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bar(desk: ShelfDesk, d: ShelvesData, page: LibraryPageData, view: LibraryView, all: List<LibraryBook>, ebooks: Boolean, filters: Boolean, change: (LibraryView) -> Unit) {
    var naming by remember { mutableStateOf<String?>(null) }
    val gap = Arrangement.spacedBy(6.dp)
    if (d.views.isNotEmpty() || naming != null) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = gap, verticalArrangement = gap) {
        d.views.forEach { v ->
            ContextMenuArea(items = { listOf(ContextMenuItem("Remove this view") { desk.shelves.removeView(v.name) }) }) { Pill(v.name, v.view == view) { change(v.view) } }
        }
        naming?.let { n ->
            fun done() { if (n.isNotBlank()) desk.shelves.saveView(SavedView(n.trim(), view)); naming = null }
            OutlinedTextField(n, { naming = it }, singleLine = true, placeholder = { Text("Name this view", fontSize = 13.sp) }, modifier = Modifier.width(220.dp).typing())
            Button(onClick = ::done) { Text("Save") }
            TextButton(onClick = { naming = null }) { Text("Cancel") }
        }
    }
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = gap, verticalArrangement = gap, itemVerticalAlignment = Alignment.CenterVertically) {
        Pill(if (filters) "Hide filters" else "Filters", false) { Prefs.change { it.copy(libraryFilters = !filters) } }
        Text("${page.shown} of ${all.size}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
        view.picked.forEach { (f, keys) -> if (!(ebooks && f == Facet.COPY)) keys.forEach { k ->
            Text("${page.facets[f]?.firstOrNull { it.key == k }?.label ?: k}  ✕", color = Accent, fontSize = 12.sp, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Soft).clickable { change(view.toggle(f, k)) }.padding(horizontal = 9.dp, vertical = 5.dp))
        } }
        Picker("Group: ${view.group.label}", LibraryGroup.entries.map { it to it.label }) { change(view.copy(group = it)) }
        Picker("Sort: ${view.sort.label} ${if (view.down) "↓" else "↑"}", LibrarySort.entries.map { it to it.label + if (it == view.sort) " (turn round)" else "" }) { change(view.sortBy(it)) }
        Picker("Then: ${view.then?.label ?: "title"}", listOf<Pair<LibrarySort?, String>>(null to "Title") + LibrarySort.entries.filter { it != LibrarySort.TITLE && it != view.sort }.map { it to it.label }) { change(view.copy(then = it)) }
        if (naming == null && d.views.none { it.view == view }) Pill("Save this view", false) { naming = "" }
        Pill(if (desk.chosen == null) "Pick several" else "Stop picking", desk.chosen != null) { desk.chosen = if (desk.chosen == null) emptySet() else null }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chosen(desk: ShelfDesk, d: ShelvesData, chosen: Set<String>, page: LibraryPageData) {
    val list = d.books.filter { it.id in chosen }
    val shown = page.sections.flatMap { it.books }.map { it.id }.toSet()
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (list.isEmpty()) "Click the books you want" else "${list.size} picked", fontWeight = FontWeight.SemiBold, color = Indigo)
        fun then(go: () -> Unit) { go(); desk.chosen = null }
        if (list.isNotEmpty()) {
            Button(onClick = { then { desk.shelves.addNext(list.map { FoundBook(it.title, it.author, book = it) }, later = false) } }) { Text("Put on Read next") }
            OutlinedButton(onClick = { then { desk.shelves.setStatus(list, ReadStatus.READ) } }) { Text("Read") }
            OutlinedButton(onClick = { then { desk.shelves.setStatus(list, ReadStatus.UNREAD) } }) { Text("Not read") }
            OutlinedButton(onClick = { then { desk.shelves.setForm(list, BookForm.PAPER, true) } }) { Text("I have them on paper") }
            OutlinedButton(onClick = { then { desk.shelves.setForm(list, BookForm.KINDLE, true) } }) { Text("On Kindle") }
            val files = list.filter { it.readable != null }
            val (there, gone) = files.partition { b -> b.readable!!.id.let { it in desk.room.store.saved.value.reading.send || it in desk.room.store.other.value.have && it !in desk.room.store.saved.value.reading.take } }
            if (gone.isNotEmpty()) OutlinedButton(onClick = { then { desk.room.send(gone) } }) { Text("Send ${gone.size} to the phone") }
            if (there.isNotEmpty()) OutlinedButton(onClick = { then { desk.room.unsend(there) } }) { Text("Take ${there.size} off the phone") }
        }
        if (!chosen.containsAll(shown)) TextButton(onClick = { desk.chosen = chosen + shown }) { Text("Pick all ${shown.size} shown") }
        if (list.isNotEmpty()) TextButton(onClick = { desk.chosen = emptySet() }) { Text("Pick none") }
    }
}

// ---------- The books ----------

private enum class Col(val sort: LibrarySort, val label: String, val width: Dp, /** The table has to be this wide to show it. */ val from: Dp) {
    SERIES(LibrarySort.SERIES, "Series", 150.dp, 800.dp), PAGES(LibrarySort.PAGES, "Pages", 52.dp, 980.dp), READ(LibrarySort.READ, "Read", 130.dp, 500.dp),
    STARS(LibrarySort.STARS, "Stars", 74.dp, 680.dp), AVERAGE(LibrarySort.AVERAGE, "Goodreads", 78.dp, 900.dp), ADDED(LibrarySort.ADDED, "Added", 88.dp, 1060.dp),
}

private fun cell(b: LibraryBook, c: Col): String = when (c) {
    Col.SERIES -> b.seriesLabel.orEmpty()
    Col.PAGES -> b.pages?.toString().orEmpty()
    Col.READ -> statusText(b)
    Col.STARS -> "★".repeat(b.stars)
    Col.AVERAGE -> b.average?.toString().orEmpty()
    Col.ADDED -> b.addedOn?.let(Series::day).orEmpty()
}

@Composable
private fun ColumnScope.Table(desk: ShelfDesk, d: ShelvesData, page: LibraryPageData, view: LibraryView, change: (LibraryView) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
    val cols = Col.entries.filter { maxWidth >= it.from }
    fun right(c: Col) = c == Col.PAGES || c == Col.AVERAGE || c == Col.ADDED
    @Composable fun head(label: String, sort: LibrarySort, modifier: Modifier, end: Boolean = false) = Text(
        label + if (view.sort == sort) (if (view.down) " ↓" else " ↑") else "", fontSize = 12.sp, maxLines = 1, softWrap = false, textAlign = if (end) TextAlign.End else TextAlign.Start,
        color = if (view.sort == sort) Indigo else Quiet, fontWeight = if (view.sort == sort) FontWeight.SemiBold else FontWeight.Normal, modifier = modifier.clickable { change(view.sortBy(sort)) },
    )
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.width(26.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) { head("Title", LibrarySort.TITLE, Modifier); head("Author", LibrarySort.AUTHOR, Modifier) }
            Text("Form", fontSize = 12.sp, color = Quiet, modifier = Modifier.width(118.dp))
            cols.forEach { c -> head(c.label, c.sort, Modifier.width(c.width), right(c)) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        LazyColumn(state = desk.list) {
            page.sections.forEachIndexed { n, s ->
                s.title?.let { t -> item(key = "t$n") { Text("$t  ${s.books.size}", color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 4.dp)) } }
                // A book of two genres is there twice.
                items(s.books, key = { "$n ${it.id}" }) { b ->
                    val on = desk.chosen?.contains(b.id)
                    ContextMenuArea(items = { desk.menu(b) }) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on ?: (desk.picked == b.id)) Soft else Color.Transparent).clickable { if (on != null) desk.choose(b.id) else desk.picked = b.id }.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (on != null) Box(Modifier.size(26.dp, 38.dp), contentAlignment = Alignment.Center) { Tick(on) } else ShelfCover(desk.shelves, b, d.coversMade, Modifier.size(26.dp, 38.dp), letters = 5)
                            Column(Modifier.weight(1f)) {
                                Text(b.title, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(b.author.ifBlank { null }, b.seriesLabel.takeIf { Col.SERIES !in cols }).joinToString(" · "), fontSize = 12.sp, lineHeight = 16.sp, color = Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(Modifier.width(118.dp)) { Forms(b, desk.phone[b.id]) }
                            cols.forEach { c -> Text(cell(b, c), fontSize = 12.sp, lineHeight = 16.sp, color = if (c == Col.STARS) Amber else Quiet, maxLines = if (c == Col.SERIES || c == Col.READ) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = if (right(c)) TextAlign.End else TextAlign.Start, modifier = Modifier.width(c.width)) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ColumnScope.Covers(desk: ShelfDesk, d: ShelvesData, page: LibraryPageData) = LazyVerticalGrid(
    GridCells.Adaptive(128.dp), Modifier.weight(1f), state = desk.grid, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    page.sections.forEachIndexed { n, s ->
        s.title?.let { t -> item(key = "t$n", span = { GridItemSpan(maxLineSpan) }) { Text("$t  ${s.books.size}", color = Indigo, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp)) } }
        items(s.books, key = { "$n ${it.id}" }) { b ->
            val on = desk.chosen?.contains(b.id)
            ContextMenuArea(items = { desk.menu(b) }) {
                Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (on ?: (desk.picked == b.id)) Soft else Color.Transparent).clickable { if (on != null) desk.choose(b.id) else desk.picked = b.id }.padding(8.dp)) {
                    ShelfCover(desk.shelves, b, d.coversMade, Modifier.fillMaxWidth().aspectRatio(0.68f), letters = 14)
                    Text(b.title, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(b.author, color = Quiet, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusText(b), color = Quiet, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
                    Forms(b, desk.phone[b.id])
                }
            }
        }
    }
    item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(12.dp)) }
}

// ---------- One book ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pane(desk: ShelfDesk, b: LibraryBook, d: ShelvesData, onListen: (String) -> Unit) {
    val shelves = desk.shelves
    var problem by remember { mutableStateOf<String?>(null) }
    var fixing by remember { mutableStateOf(false) }
    @Composable fun title(t: String) = Text(t, color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
    val making by desk.maker.list.collectAsState()
    if (desk.making == b.id) {
        Column(Modifier.width(350.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(16.dp)) { MakeAudiobook(desk.maker, shelves, b) { desk.making = null } }
        return
    }
    Column(Modifier.width(350.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row {
            ShelfCover(shelves, b, d.coversMade, Modifier.size(92.dp, 135.dp), small = false, letters = 12)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (b.author.isBlank()) Text("Author not known", color = Amber, fontSize = 13.sp)
                else Text(b.author, fontSize = 13.sp, color = Accent, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { desk.query = b.author.substringBefore(',') })
                b.seriesLabel?.let { Text(it, color = Quiet, fontSize = 12.sp, modifier = Modifier.clickable { desk.query = b.series.orEmpty() }) }
                Text(listOfNotNull(b.year, b.pages?.let { "$it pages" }).joinToString(" · "), color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                Forms(b, desk.phone[b.id])
            }
            Text("✕", color = Quiet, modifier = Modifier.clickable { desk.picked = null }.padding(4.dp))
        }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (b.opens != null) Button(onClick = { problem = desk.open(b) }) { Text(openWord(b)) }
            b.audio.firstOrNull()?.let { a -> OutlinedButton(onClick = { onListen(a.id) }) { Text("Audiobook") } }
            if (d.next.none { it.second?.id == b.id }) OutlinedButton(onClick = { shelves.addNext(listOf(FoundBook(b.title, b.author, book = b)), later = false) }) { Text("Read next") }
        }
        problem?.let { Text(it, color = Red, fontSize = 12.sp) }
        b.readable?.let { e -> OnPhone(desk.room, b, e.id) }
        making.firstOrNull { it.job.key == b.id }.let { m -> if (m != null) MakingLine(desk.maker, m, Modifier.padding(top = 6.dp), title = false) else if (desk.canMake(b)) TextButton(onClick = { desk.making = b.id }) { Text("Make an audiobook", fontSize = 12.sp) } }
        if (b.opens == null && BookForm.KINDLE in b.forms) Text(if (b.ebooks.any { it.locked }) "Its file is copy-protected: read it on the Kindle." else "Read it on the Kindle.", color = Amber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))

        if (fixing) Fix(shelves, b) { fixing = false }
        else Text("Change title, author, series, year or pages", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { fixing = true }.padding(top = 10.dp))

        title("Reading")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ReadStatus.entries.forEach { s -> Pill(s.label, s == b.status) { if (s != b.status) shelves.setStatus(listOf(b), s) } } }
        val reading by desk.room.store.saved.collectAsState()
        desk.room.far(b, reading.reading)?.let { r ->
            Text(listOfNotNull("You're at ${(r.far * 100).toInt()}%", r.on.ifEmpty { null }?.let { "last read on the $it" }, r.shown.size.takeIf { it > 0 }?.let { if (it == 1) "1 bookmark or highlight" else "$it bookmarks and highlights" }).joinToString(", "), color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            (1..5).forEach { n -> Text(if (n <= b.stars) "★" else "☆", color = if (n <= b.stars) Color(0xFFC98A1B) else Quiet, fontSize = 24.sp, modifier = Modifier.clickable { shelves.setStars(b, if (n == b.stars) 0 else n) }.padding(horizontal = 2.dp)) }
            b.average?.let { Text("Goodreads $it", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp)) }
        }
        key(b.reads) { Dates(shelves, b) }

        var review by remember(b.review) { mutableStateOf(b.review.orEmpty()) }
        OutlinedTextField(review, { review = it }, placeholder = { Text("What you thought of it", fontSize = 13.sp) }, maxLines = 8, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).typing())
        if (review.trim() != b.review.orEmpty().trim()) Row { TextButton(onClick = { shelves.setReview(b, review) }) { Text("Save") }; TextButton(onClick = { review = b.review.orEmpty() }) { Text("Undo") } }

        title("Copies")
        listOf(BookForm.PAPER to "On paper", BookForm.KINDLE to "On Kindle").forEach { (f, label) ->
            val file = b.ebooks.any { it.form == f }
            Row(Modifier.fillMaxWidth().then(if (file) Modifier else Modifier.clickable { shelves.setForm(listOf(b), f, f !in b.forms) }).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Tick(f in b.forms); Text(label, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp)) }
        }
        val files = remember(b) { shelves.files(b) }
        files.forEach { f -> Text(f.path, color = Quiet, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable { f.parentFile?.let { runCatching { java.awt.Desktop.getDesktop().open(it) } } }.padding(vertical = 3.dp)) }

        b.goodreads?.let { g ->
            title("From Goodreads")
            val facts = listOfNotNull(
                "Shelf" to (listOf(g.shelf) + g.shelves).joinToString(", "), g.dateAdded?.let { "Added" to Series.day(it.replace('/', '-')) }, g.dateRead?.let { "Read" to Series.day(it.replace('/', '-')) },
                g.timesRead.takeIf { it > 1 }?.let { "Times read" to "$it" }, g.binding?.let { "Edition" to listOfNotNull(it, g.publisher, g.year).joinToString(", ") }, g.isbn?.let { "ISBN" to it }, g.privateNotes?.let { "Private notes" to it },
            )
            facts.forEach { (k, v) -> Row(Modifier.padding(vertical = 2.dp)) { Text(k, color = Quiet, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.width(92.dp)); Text(v, fontSize = 12.sp, lineHeight = 17.sp) } }
        }
        if (b.genres.isNotEmpty()) { title("Genres"); Text(b.genres.joinToString(", "), fontSize = 12.sp) }
        b.about?.let { title("About"); Text(it, fontSize = 13.sp, lineHeight = 19.sp) }
        if (b.filledIn) Text("What your files and Goodreads don't say was filled in from Open Library and Audible's catalogue.", color = Quiet, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 14.dp))
    }
}

/** Puts a book's facts right. What you write goes before what its file, Goodreads and the catalogue say. */
@Composable
private fun Fix(shelves: Shelves, b: LibraryBook, onDone: () -> Unit) {
    var name by remember { mutableStateOf(b.title) }
    var author by remember { mutableStateOf(b.author) }
    var series by remember { mutableStateOf(b.series.orEmpty()) }
    var part by remember { mutableStateOf(b.seriesPart.orEmpty()) }
    var year by remember { mutableStateOf(b.year.orEmpty()) }
    var pages by remember { mutableStateOf(b.pages?.toString().orEmpty()) }
    @Composable fun field(label: String, value: String, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(value, set, singleLine = true, label = { Text(label, fontSize = 11.sp) }, modifier = modifier.typing())
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        field("Title", name, Modifier.fillMaxWidth()) { name = it }
        field("Author", author, Modifier.fillMaxWidth()) { author = it }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { field("Series", series, Modifier.weight(2f)) { series = it }; field("Number", part, Modifier.weight(1f)) { part = it } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { field("Year", year, Modifier.weight(1f)) { year = it.filter(Char::isDigit).take(4) }; field("Pages", pages, Modifier.weight(1f)) { pages = it.filter(Char::isDigit).take(5) } }
        Text("Only here in the app: your files stay as they are.", color = Quiet, fontSize = 11.sp)
        Row {
            TextButton(enabled = name.isNotBlank(), onClick = { shelves.fix(b, name, author, series, part, year, pages); onDone() }) { Text("Save") }
            TextButton(onClick = onDone) { Text("Cancel") }
        }
    }
}

/** The days you started and finished it, for every time you read it. */
@Composable
private fun Dates(shelves: Shelves, b: LibraryBook) {
    val start = remember { b.reads.map { it.startedOn.orEmpty() to it.finishedOn.orEmpty() } }
    var rows by remember { mutableStateOf(start) }
    fun day(s: String): String? = if (s.isBlank()) null else LibraryFiles.day(s)
    fun wrong(s: String) = s.isNotBlank() && LibraryFiles.day(s) == null
    val backwards = rows.any { (a, z) -> day(a) != null && day(z) != null && day(z)!! < day(a)!! }
    val bad = backwards || rows.any { (a, z) -> wrong(a) || wrong(z) }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { i, (a, z) ->
            fun set(x: String, y: String) { rows = rows.toMutableList().also { it[i] = x to y } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(a, { set(it, z) }, singleLine = true, isError = wrong(a), label = { Text("Started", fontSize = 11.sp) }, modifier = Modifier.weight(1f).typing())
                OutlinedTextField(z, { set(a, it) }, singleLine = true, isError = wrong(z), label = { Text("Finished", fontSize = 11.sp) }, modifier = Modifier.weight(1f).typing())
                Text("✕", color = Quiet, modifier = Modifier.clickable { rows = rows.filterIndexed { n, _ -> n != i } }.padding(4.dp))
            }
        }
        if (bad) Text(if (backwards) "The end is before the start." else "Write days as 2026-12-29 or 29 Dec 2026, or leave them empty.", color = Red, fontSize = 12.sp)
        Row {
            if (rows == start) TextButton(onClick = { rows = rows + ("" to "") }) { Text(if (rows.isEmpty()) "Add dates" else "Add another time you read it") }
            else {
                TextButton(enabled = !bad, onClick = { shelves.setReads(b, rows.map { (a, z) -> Reading(day(a), day(z)) }.filter { it != Reading() }.sortedWith(compareBy({ it.finishedOn == null && it.startedOn != null }, { it.finishedOn ?: it.startedOn ?: "" }))) }) { Text("Save") }
                TextButton(onClick = { rows = start }) { Text("Undo") }
                if (rows.lastOrNull()?.second?.isBlank() == true) TextButton(onClick = { rows = rows.dropLast(1) + (rows.last().first to LocalDate.now().toString()) }) { Text("Finished today") }
            }
        }
    }
}

// ---------- Read next ----------

private enum class NextFilter(val label: String) { ALL("All"), HAVE("I have it"), BUY("To buy") }

/** One list of what to read next, whether you have it or still have to buy it. */
@Composable
fun ReadNextPage(desk: ShelfDesk, onOpen: (LibraryBook) -> Unit) {
    val shelves = desk.shelves
    val d by shelves.data.collectAsState()
    var filter by remember { mutableStateOf(NextFilter.ALL) }
    var said by remember { mutableStateOf<String?>(null) }
    fun fits(l: LibraryBook?) = when (filter) { NextFilter.ALL -> true; NextFilter.HAVE -> l?.have == true; NextFilter.BUY -> l?.have != true }
    val bets = remember(d.books) { Bets(d.books) }
    val judged = remember(bets, d.next) { d.next.mapNotNull { (n, l) -> l?.let { n.at to bets.of(it) } }.toMap() }
    val others = remember(bets, d.next) { bets.others(d.books, d.next.mapNotNull { it.second?.id }.toSet()) }
    var allOthers by remember { mutableStateOf(false) }
    val wanted = remember(d.books, d.next) { val on = d.next.mapNotNull { it.second?.id }.toSet(); d.books.filter { it.wanted && it.id !in on } }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 20.dp, top = 20.dp)) {
        Text("Read next", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("One list in your order: books you have and books to buy. A book stays when you buy it, and leaves when you've read it.", color = Quiet, fontSize = 13.sp)
        AddBook(desk, d)
        Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            NextFilter.entries.forEach { f -> Pill("${f.label} ${d.next.count { (_, l) -> f == NextFilter.ALL || (l?.have == true) == (f == NextFilter.HAVE) }}", f == filter) { filter = f } }
            Pill("Best bets first", desk.bestFirst) { desk.bestFirst = !desk.bestFirst }
            Spacer(Modifier.weight(1f))
            Pill("Add a list (.csv)", false) {
                said = null
                pickCsv("List of books to read (.csv)")?.let { f ->
                    said = runCatching { app.podcastplayer.core.books.LibraryFiles.wanted(f.readText()) }.getOrNull()?.let { l -> "${l.size} books in the list, ${shelves.addWanted(l)} new here. Ones you've read are left off." }
                        ?: "That list has no \"Title\" column. It should be a .csv with Title and Author, and Note, Link and When (Next or Later) if you have them."
                }
            }
            if (wanted.isNotEmpty()) Picker("Goodreads \"want to read\": ${wanted.size}", listOf(true to "Add all ${wanted.size} under Later")) { shelves.addNext(wanted.map { FoundBook(it.title, it.author, book = it) }, later = true) }
        }
        said?.let { Text(it, color = Indigo, fontSize = 13.sp, modifier = Modifier.clickable { said = null }) }
        val shown = d.next.filter { fits(it.second) }
        if (shown.isEmpty()) Text(if (d.next.isEmpty()) "Nothing on it yet. Add a book above, or right-click one in the Library." else "None of these.", color = Quiet, modifier = Modifier.padding(top = 16.dp))
        LazyColumn(Modifier.weight(1f)) {
            listOf(false, true).forEach { later ->
                val group = shown.filter { it.first.later == later }.let { g -> if (desk.bestFirst) g.sortedByDescending { judged[it.first.at]?.stars ?: 0.0 } else g }
                if (group.isNotEmpty()) item(key = "g$later") { Text(if (later) "Later" else "Next", color = Indigo, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                items(group, key = { it.first.at }) { (n, l) -> NextLine(desk, d, n, l, judged[n.at], onOpen) }
            }
            if (others.isNotEmpty() && filter != NextFilter.BUY) {
                item(key = "others") { Text("Good bets that aren't on the list", color = Indigo, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp)) }
                items(others.take(if (allOthers) 50 else 5), key = { "o" + it.first.id }) { (b, bet) -> OtherLine(desk, d, b, bet, onOpen) }
                if (others.size > 5) item(key = "more") { TextButton(onClick = { allOthers = !allOthers }) { Text(if (allOthers) "Show fewer" else "Show ${minOf(others.size, 50) - 5} more") } }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

/** Type a title or author, or paste a link. What you have comes first, then the free catalogue. */
@Composable
private fun AddBook(desk: ShelfDesk, d: ShelvesData) {
    val shelves = desk.shelves
    val typed = desk.adding
    val link = typed.trim().takeIf { BookLink.isLink(it) }
    val words = if (link != null) shelves.fromLink(link) else typed.trim().takeIf { it.length > 2 }
    var found by remember { mutableStateOf<List<FoundBook>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(words) {
        found = emptyList(); note = null
        if (words == null) { if (link != null) note = "This link doesn't say which book it is. Type the title instead."; return@LaunchedEffect }
        found = withContext(Dispatchers.Default) { shelves.known(words) }
        // Not at every letter: only once you stop typing.
        delay(600)
        note = "Looking it up"
        val more = withContext(Dispatchers.IO) { runCatching { shelves.lookUp(words) }.getOrNull() }
        note = if (more == null) "The catalogue can't be reached now. You can add it as you typed it." else null
        val mine = found.mapNotNull { it.book?.id }.toSet()
        found = found + more.orEmpty().filter { it.book == null || it.book.id !in mine }
    }
    fun add(f: FoundBook, later: Boolean) { shelves.addNext(listOf(f), later, link); desk.adding = "" }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(10.dp)) {
        OutlinedTextField(typed, { desk.adding = it }, singleLine = true, modifier = Modifier.fillMaxWidth().typing(), placeholder = { Text("Add a book: type a title or author, or paste a link") })
        found.take(7).forEach { f ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(f.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(f.author.ifBlank { null }, f.year).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when {
                    f.book?.have == true -> Chip("You have it", Green, GreenSoft)
                    f.book != null -> Chip(if (f.book.status == ReadStatus.READ) "You've read it" else "On Goodreads", Accent, Soft)
                    else -> Chip("Not found in your library", Amber, AmberSoft)
                }
                if (d.next.any { it.second?.id == f.book?.id && f.book != null }) Text("On the list", color = Quiet, fontSize = 12.sp)
                else { Pill("Next", true) { add(f, false) }; Pill("Later", false) { add(f, true) } }
            }
        }
        note?.let { Text(it, color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(6.dp)) }
        if (words != null && Goodreads.isbn(words) == null) Text("Add \"$words\" just as it is", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { add(FoundBook(words, ""), false) }.padding(6.dp))
        if (typed.isBlank()) Text("Titles are looked up in Open Library, a free catalogue. A title, author or ISBN is all it gets.", color = Quiet, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
    }
}

/** A line that came as a link only: open it, and type which book it is. */
@Composable
private fun NameIt(shelves: Shelves, n: NextBook) {
    var typed by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(typed, { typed = it }, singleLine = true, placeholder = { Text("Only a link. Which book is it?", fontSize = 13.sp) }, modifier = Modifier.width(360.dp).typing())
        if (typed.isNotBlank()) TextButton(onClick = { shelves.nameNext(n.at, typed) }) { Text("Save") }
    }
}

/** Why it's a good bet, and what to know first. */
@Composable
private fun Why(bet: Bet) {
    val said = bet.reasons.filter { it.good }.take(2) + bet.reasons.filter { !it.good }.take(1)
    if (said.isNotEmpty()) Text(buildAnnotatedString {
        said.forEachIndexed { i, r -> if (i > 0) append("  ·  "); withStyle(SpanStyle(color = if (r.good) Green else Amber)) { append(r.text) } }
    }, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** An unread book you may have forgotten: one click puts it on the list. */
@Composable
private fun OtherLine(desk: ShelfDesk, d: ShelvesData, b: LibraryBook, bet: Bet, onOpen: (LibraryBook) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ShelfCover(desk.shelves, b, d.coversMade, Modifier.size(38.dp, 55.dp), letters = 7)
        Column(Modifier.weight(1f).clickable { onOpen(b) }) {
            Text(b.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(b.author.ifBlank { null }, b.seriesLabel, b.pages?.let { "$it pages" }).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Why(bet)
        }
        if (b.have) Forms(b, desk.phone[b.id]) else Chip("No copy known", Quiet)
        listOf(false, true).forEach { later -> Pill(if (later) "Later" else "Next", !later) { desk.shelves.addNext(listOf(FoundBook(b.title, b.author, book = b)), later) } }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
}

@Composable
private fun NextLine(desk: ShelfDesk, d: ShelvesData, n: NextBook, l: LibraryBook?, bet: Bet?, onOpen: (LibraryBook) -> Unit) {
    val shelves = desk.shelves
    var noting by remember { mutableStateOf<String?>(null) }
    val have = l?.have == true
    var problem by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!desk.bestFirst) Column { Text("▲", color = Quiet, fontSize = 11.sp, modifier = Modifier.clickable { shelves.moveNext(n.at, -1) }.padding(4.dp)); Text("▼", color = Quiet, fontSize = 11.sp, modifier = Modifier.clickable { shelves.moveNext(n.at, 1) }.padding(4.dp)) }
        if (l != null) ShelfCover(shelves, l, d.coversMade, Modifier.size(38.dp, 55.dp), letters = 7)
        Column(Modifier.weight(1f).then(if (l != null && d.books.any { it.id == l.id }) Modifier.clickable { onOpen(l) } else Modifier)) {
            if (n.title.isBlank()) NameIt(shelves, n)
            else Text(l?.title ?: n.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull((l?.author ?: n.author).ifBlank { null }, l?.seriesLabel, l?.pages?.let { "$it pages" }).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            bet?.let { Why(it) }
            val text = noting
            if (text != null) Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { noting = it }, singleLine = true, placeholder = { Text("Why it's on the list") }, modifier = Modifier.width(320.dp).typing())
                TextButton(onClick = { shelves.changeNext(n.at) { it.copy(note = text.trim()) }; noting = null }) { Text("Save") }
            } else if (n.note.isNotBlank()) Text(n.note, color = Indigo, fontSize = 12.sp, maxLines = 2)
            problem?.let { Text(it, color = Red, fontSize = 12.sp) }
        }
        if (have) Forms(l!!, desk.phone[l.id]) else Chip("To buy", Amber, AmberSoft)
        if (l?.status == ReadStatus.READING) Chip("Reading", Accent, Soft)
        else if (have && l!!.opens != null) Pill(openWord(l), true) { problem = desk.open(l) }
        else if (have && BookForm.KINDLE in l!!.forms) Chip("Read on Kindle", Amber, AmberSoft)
        n.link?.let { url -> if (!have) Pill("Open link", false) { browse(url) } }
        Picker("⋯", buildList {
            add(0 to if (n.later) "Move to Next" else "Move to Later")
            add(1 to if (n.note.isBlank()) "Add a note" else "Change the note")
            if (l != null) { if (l.status != ReadStatus.READING) add(2 to "I'm reading it now"); add(3 to "I've read it") }
            if (l != null && !have) { add(4 to "I bought it on Kindle"); add(5 to "I have it on paper") }
            add(6 to "Take it off the list")
        }) { what ->
            when (what) {
                0 -> shelves.changeNext(n.at) { it.copy(later = !it.later) }
                1 -> noting = n.note
                2 -> shelves.setStatus(listOf(l!!), ReadStatus.READING)
                3 -> { shelves.setStatus(listOf(l!!), ReadStatus.READ); shelves.removeNext(n.at) }
                4 -> shelves.setForm(listOf(l!!), BookForm.KINDLE, true)
                5 -> shelves.setForm(listOf(l!!), BookForm.PAPER, true)
                else -> shelves.removeNext(n.at)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
}
