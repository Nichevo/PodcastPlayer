package app.podcastplayer.books.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.Bet
import app.podcastplayer.core.books.Bets
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import kotlinx.coroutines.launch

private enum class Show(val label: String) { ALL("All"), HAVE("I have it"), BUY("To buy") }

fun openLink(context: Context, link: String): Boolean = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

/** The one list of what to buy and what to read, the same as on the PC. Hold a book to move it. */
@Composable
fun NextScreen(store: LibraryStore, shelf: PhoneShelf, onAdd: () -> Unit, onOpen: (LibraryBook) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var show by remember { mutableStateOf(Show.ALL) }
    fun has(l: Pair<NextBook, LibraryBook?>) = l.second?.have == true
    val counts = mapOf(Show.ALL to shelf.next.size, Show.HAVE to shelf.next.count(::has), Show.BUY to shelf.next.count { !has(it) })
    var best by rememberSaveable { mutableStateOf(false) }
    val bets = remember(shelf.books) { Bets(shelf.books) }
    val judged = remember(bets, shelf.next) { shelf.next.mapNotNull { (n, b) -> b?.let { n.at to bets.of(it) } }.toMap() }
    val lines = remember(shelf.next, show, best, judged) { shelf.next.filter { show == Show.ALL || has(it) == (show == Show.HAVE) }.let { l -> if (best) l.sortedByDescending { judged[it.first.at]?.stars ?: 0.0 } else l }.let { l -> l.filter { !it.first.later } + l.filter { it.first.later } } }
    val first = lines.count { !it.first.later }

    // While one is being moved the list is shown as it will be.
    var held by remember { mutableStateOf<Long?>(null) }
    var order by remember { mutableStateOf<List<Long>?>(null) }
    var pull by remember { mutableFloatStateOf(0f) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val buzz = LocalHapticFeedback.current
    val byAt = remember(lines) { lines.associateBy { it.first.at } }
    val shown = order?.mapNotNull(byAt::get)?.takeIf { it.size == lines.size } ?: lines
    remember(lines) { if (held == null) order = null; true }

    fun drag(by: Float) {
        pull += by
        val at = held ?: return
        val now = list.layoutInfo.visibleItemsInfo
        val me = now.firstOrNull { it.key == at } ?: return
        val middle = me.offset + me.size / 2 + pull
        val over = now.firstOrNull { it.key != at && it.key is Long && middle >= it.offset && middle < it.offset + it.size && byAt[it.key]?.first?.later == byAt[at]?.first?.later }
        if (over != null) {
            val l = (order ?: lines.map { it.first.at }).toMutableList()
            val to = l.indexOf(over.key as Long)
            l.remove(at); l.add(to, at)
            pull -= over.offset - me.offset
            order = l
        }
        val view = list.layoutInfo
        val edge = 90f
        val scroll = if (middle < view.viewportStartOffset + edge) -14f else if (middle > view.viewportEndOffset - edge) 14f else 0f
        if (scroll != 0f) scope.launch { pull += list.scrollBy(scroll) }
    }
    fun drop() {
        val at = held
        val l = order
        held = null; pull = 0f
        val n = at?.let(byAt::get)?.first
        if (n == null || l == null) { order = null; return }
        store.moveNext(n, l.getOrNull(l.indexOf(at) + 1)?.let(byAt::get)?.first?.takeIf { it.later == n.later })
    }

    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 32.dp)) {
        item(key = "top") {
            Column(Modifier.padding(horizontal = 8.dp)) {
                MainButton("Add a book", Icons.Outlined.Add, onClick = onAdd)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (s in Show.entries) FilterChip(s == show, { show = s }, { Text("${s.label}  ${counts[s]}") }) }
                if (shelf.next.size > 1) FilterChip(best, { best = !best }, { Text("Best bets first") })
                if (lines.isEmpty()) Text(if (shelf.next.isEmpty()) "Nothing on the list yet. Add a book here, or share one from a shop, Reddit or a web page to this app." else "None of the books on the list.", Modifier.padding(vertical = 12.dp), color = muted)
            }
        }
        if (shelf.watched.isNotEmpty() && show == Show.ALL) item(key = "watched") { Watched(store, shelf, onOpen) }
        itemsIndexed(shown, key = { _, l -> l.first.at }) { i, l ->
            val mine = held == l.first.at
            Column(
                if (mine) Modifier.zIndex(1f).graphicsLayer { translationY = pull; shadowElevation = 16f; shape = RoundedCornerShape(12.dp); clip = true }.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier.animateItem(),
            ) {
                if (!mine && (i == 0 && first > 0 || i == first)) Heading(if (i < first) "Next" else "Later", Modifier.padding(horizontal = 8.dp))
                Line(
                    store, shelf, l.first, l.second, judged[l.first.at], i + 1, onOpen,
                    // The best first is an order of its own: nothing to move then.
                    if (best) Modifier else Modifier.pointerInput(l.first.at) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { held = l.first.at; pull = 0f; order = null; buzz.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDrag = { c, d -> c.consume(); drag(d.y) }, onDragEnd = ::drop, onDragCancel = { held = null; pull = 0f; order = null },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun Line(store: LibraryStore, shelf: PhoneShelf, n: NextBook, b: LibraryBook?, bet: Bet?, number: Int, onOpen: (LibraryBook) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var menu by remember { mutableStateOf(false) }
    var noting by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf(false) }
    val buy = shelf.buy[n.at]
    val title = b?.title ?: n.title.ifBlank { n.link.orEmpty() }
    val author = b?.author ?: n.author
    val about = b?.let(::About) ?: LibraryStore.about(n.title, n.author, n.isbn)
    Row(modifier.fillMaxWidth().clickable { if (b != null) onOpen(b) else menu = true }.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$number", Modifier.width(30.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
        Cover(store, title, author, b?.let { shelf.pictures[it.id] }, b?.cover, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(author.ifBlank { null }, b?.seriesLabel, b?.pages?.let { "$it pages" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            bet?.reasons?.let { r -> r.filter { it.good }.take(2) + r.filter { !it.good }.take(1) }?.forEach { Text(it.text, style = MaterialTheme.typography.bodySmall, color = if (it.good) goodTone.text else askTone.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (n.note.isNotBlank()) Text(n.note, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    b?.have != true -> { Tag("To buy"); if (buy?.drmFree == true) Tag("DRM-free", goodTone); buy?.price?.let { Tag(it) } }
                    b.forms == setOf(BookForm.KINDLE) -> Tag("Read on Kindle", askTone)
                    else -> Tag(forms(b), goodTone)
                }
                if (b?.status == ReadStatus.READING) Tag("Reading")
            }
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More for $title") }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun entry(text: String, go: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; go() })
                if (n.title.isNotBlank()) {
                    if (b?.status != ReadStatus.READING) entry("Start reading it") { store.setStatus(about, ReadStatus.READING) }
                    entry("I've read it") { store.setStatus(about, ReadStatus.READ) }
                    if (b?.have != true) { entry("I bought it on paper") { store.setForm(about, BookForm.PAPER, true) }; entry("I bought it for Kindle") { store.setForm(about, BookForm.KINDLE, true) } }
                }
                if (n.link != null) entry("Open its page") { openLink(context, n.link!!) } 
                if (b?.have != true && n.title.isNotBlank()) entry("Where to buy") { buying = true }
                entry(if (n.later) "Move to Next" else "Move to Later") { store.changeNext(n.copy(later = !n.later)) }
                entry(if (n.note.isBlank()) "Add a note" else "Change the note") { noting = true }
                entry("Take it off the list") { store.removeNext(n) }
            }
        }
    }
    if (buying) AlertDialog(
        { buying = false }, title = { Text(title, maxLines = 2) }, text = { Box(Modifier.verticalScroll(rememberScrollState())) { Shops(title, author, n.link, buy) } },
        confirmButton = { TextButton({ buying = false }) { Text("Close") } },
    )
    if (noting) {
        var text by remember { mutableStateOf(n.note) }
        AlertDialog(
            { noting = false }, title = { Text(title, maxLines = 2) }, text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Note") }) },
            confirmButton = { TextButton({ store.changeNext(n.copy(note = text.trim())); noting = false }) { Text("Save") } }, dismissButton = { TextButton({ noting = false }) { Text("Cancel") } },
        )
    }
}
