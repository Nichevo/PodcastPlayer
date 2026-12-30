package app.podcastplayer.pc.player

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.SeriesBook
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.WatchRow
import app.podcastplayer.core.books.WatchedSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.time.LocalDate

private val Line = Color(0xFFE6E3F5)
private val Green = Color(0xFF1A6B45)
private val GreenSoft = Color(0xFFE3F4EC)

/** Starts or stops waiting for the next book of [b]'s series. Null for a book that's on its own. */
fun Shelves.watchItem(b: LibraryBook?): ContextMenuItem? = b?.let { SeriesWatch.of(it) }?.let(::watchItem)

fun Shelves.watchItem(w: WatchedSeries): ContextMenuItem = watching(w.title).let { on -> ContextMenuItem(if (on) "Stop waiting for new books in ${w.title}" else "Wait for the next book in ${w.title}") { watch(w, !on) } }

/** The same as a button. */
@Composable
fun WatchPill(shelves: Shelves, d: ShelvesData, w: WatchedSeries) {
    val on = d.watched.any { it.series.key == w.key }
    Pill(if (on) "✓ Waiting for the next one" else "Wait for the next one", on) { shelves.watch(w, !on) }
}

/** The series you're waiting for, at the top of Read next: what's out, what's coming, and the rest in one line. */
@Composable
fun Watched(desk: ShelfDesk, d: ShelvesData, onOpen: (LibraryBook) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    val today = LocalDate.now().toString()
    val (news, quiet) = d.watched.partition { it.next != null }
    val prefs = Prefs.value
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Series you're waiting for", color = Indigo, fontWeight = FontWeight.SemiBold)
            Pill(if (adding) "Close" else "Add a series", false) { adding = !adding }
            if (d.watched.isEmpty() && !adding) Text("New books in them are looked for every day. You can also right-click a book.", color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (d.watched.isNotEmpty() && !prefs.bookSeries) Text("Looking up series is switched off, under Book folders in the Library.", color = Accent, fontSize = 12.sp)
        if (adding) AddSeries(desk.shelves, d)
        val few = quiet.size > 3 && !all
        (if (few) news else news + quiet).forEach { WatchLine(desk, d, it, today, onOpen) }
        if (few) Text("${quiet.size} more with nothing announced yet: " + quiet.joinToString(", ") { it.series.title }, color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable { all = true }.padding(vertical = 8.dp))
        else if (all && quiet.size > 3) Text("Show fewer", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { all = false }.padding(vertical = 8.dp))
    }
}

@Composable
private fun WatchLine(desk: ShelfDesk, d: ShelvesData, r: WatchRow, today: String, onOpen: (LibraryBook) -> Unit) {
    val shelves = desk.shelves
    val out = r.out.isNotEmpty()
    fun on(b: SeriesBook) = BookLibrary.key(b.title, b.author).let { k -> d.next.any { (n, l) -> l != null && k in l.keys || BookLibrary.key(n.title, n.author) == k } }
    fun shop(b: SeriesBook) = browse("https://www.amazon.com/s?k=" + URLEncoder.encode("${b.title} ${b.author}".trim(), Charsets.UTF_8))
    fun menu() = buildList {
        r.out.take(4).forEach { b ->
            val name = if (r.out.size > 1) b.title else "it"
            if (!on(b)) add(ContextMenuItem("Put $name on Read next") { shelves.addNext(b) })
            add(ContextMenuItem("I have $name on Kindle") { shelves.got(b, BookForm.KINDLE) })
            add(ContextMenuItem("I have $name on paper") { shelves.got(b, BookForm.PAPER) })
        }
        if (!out) r.coming.firstOrNull()?.let { b -> if (!on(b)) add(ContextMenuItem("Put it on Read next") { shelves.addNext(b) }) }
        r.missed.firstOrNull { !on(it) }?.let { b -> add(ContextMenuItem("Put ${SeriesWatch.name(b)} on Read next") { shelves.addNext(b) }) }
        r.next?.let { b -> add(ContextMenuItem("Look for it on Amazon") { shop(b) }) }
        r.mine?.let { b -> add(ContextMenuItem("Show the series in the Library") { desk.query = b.series.orEmpty(); onOpen(b) }) }
        add(shelves.watchItem(r.series))
    }
    ContextMenuArea(items = ::menu) { Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val mine = r.mine
        if (mine != null) ShelfCover(shelves, mine, d.coversMade, Modifier.size(38.dp, 55.dp), letters = 7) else Box(Modifier.size(38.dp, 55.dp).background(Soft, RoundedCornerShape(4.dp)).padding(3.dp)) { Text(r.series.title, fontSize = 7.sp, lineHeight = 9.sp, color = Indigo, maxLines = 5, overflow = TextOverflow.Ellipsis) }
        Column(Modifier.weight(1f).then(if (mine != null) Modifier.clickable { onOpen(mine) } else Modifier)) {
            Text(listOf(r.series.title, r.series.author).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(SeriesWatch.label(r, today), color = if (out) Green else if (r.coming.isNotEmpty()) Accent else Quiet, fontSize = 13.sp, fontWeight = if (r.next != null) FontWeight.Medium else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (r.out.isNotEmpty() && r.coming.isNotEmpty()) r.coming[0].let { b -> Text("Then ${SeriesWatch.name(b)}: ${SeriesWatch.day(b, today)}", color = Accent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            SeriesWatch.missed(r)?.let { Text(it, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (r.also.isNotEmpty()) Text("Also coming by ${r.also[0].author}: " + r.also.joinToString(", ") { "${it.title} (${SeriesWatch.day(it, today)})" }, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (out) Text("Out now", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.background(GreenSoft, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
        r.next?.let { b -> if (on(b)) Text("On the list", color = Quiet, fontSize = 12.sp) else Pill("+ Read next", out) { shelves.addNext(b) } }
        Picker("⋯", menu().map { it to it.label }) { it.onClick() }
    } }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
}

/** Finds a series by its name or author, and offers the ones you rate highly and have read to the end. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddSeries(shelves: Shelves, d: ShelvesData) {
    var typed by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<WatchedSeries>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    val offers = remember(d.books, d.watched) { SeriesWatch.suggest(d.books, d.watched.map { it.series }).take(8) }
    LaunchedEffect(typed.trim()) {
        found = emptyList(); note = null
        val words = typed.trim().takeIf { it.length > 2 } ?: return@LaunchedEffect
        delay(600)
        note = "Looking it up"
        val l = withContext(Dispatchers.IO) { runCatching { shelves.findSeries(words) }.getOrNull() }
        found = l.orEmpty()
        note = if (l == null) "The catalogue can't be reached now." else if (l.isEmpty()) "No series found with these words." else null
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(typed, { typed = it }, singleLine = true, placeholder = { Text("The name of a series, or its author", fontSize = 14.sp) }, modifier = Modifier.width(420.dp).typing())
        found.forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(listOf(w.title, w.author).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                WatchPill(shelves, d, w)
            }
        }
        note?.let { Text(it, color = Quiet, fontSize = 12.sp) }
        if (offers.isNotEmpty() && typed.isBlank()) {
            Text("Series you gave 4.5★ or more and have read to the last one in your library", color = Quiet, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { offers.forEach { w -> Pill("+ ${w.title}", false) { shelves.watch(w, true) } } }
        }
        Text("Looked up in Audible's public catalogue: it gets the name of the series, its author and the titles you have, nothing else. A book shows up when its audiobook is announced, often months ahead. One that never gets an audiobook isn't found.", color = Quiet, fontSize = 11.sp)
    }
}
