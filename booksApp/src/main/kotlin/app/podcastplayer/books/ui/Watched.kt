package app.podcastplayer.books.ui

import android.app.SearchManager
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.SeriesBook
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.WatchRow
import java.time.LocalDate

/** The series you're waiting for, as the PC last found them: what's out, what's coming, and the rest in one line. */
@Composable
fun Watched(store: LibraryStore, shelf: PhoneShelf, onOpen: (LibraryBook) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val today = LocalDate.now().toString()
    val rows = remember(shelf, today) { SeriesWatch.rows(shelf.watched, shelf.found, shelf.books, today) }
    var all by remember { mutableStateOf(false) }
    val (news, quiet) = rows.partition { it.next != null }
    Column {
        Heading("Series you're waiting for", Modifier.padding(horizontal = 8.dp))
        val few = quiet.size > 2 && !all
        (if (few) news else rows).forEach { WatchLine(store, shelf, it, today, onOpen) }
        if (few) Text("${quiet.size} more with nothing announced yet", Modifier.fillMaxWidth().clickable { all = true }.padding(horizontal = 8.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
    }
}

@Composable
private fun WatchLine(store: LibraryStore, shelf: PhoneShelf, r: WatchRow, today: String, onOpen: (LibraryBook) -> Unit) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var menu by remember { mutableStateOf(false) }
    val mine = r.mine
    val next = r.next
    fun on(b: SeriesBook) = BookLibrary.key(b.title, b.author).let { k -> shelf.next.any { (n, l) -> l != null && k in l.keys || BookLibrary.key(n.title, n.author) == k } }
    Row(Modifier.fillMaxWidth().clickable { if (mine != null) onOpen(mine) else menu = true }.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(store, mine?.title ?: r.series.title, r.series.author, mine?.let { shelf.pictures[it.id] }, mine?.cover, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.series.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (r.asked) SeriesWatch.label(r, today) else "The PC hasn't looked it up yet", style = MaterialTheme.typography.bodySmall, color = if (r.out.isNotEmpty()) goodTone.text else if (r.coming.isNotEmpty()) MaterialTheme.colorScheme.primary else muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            SeriesWatch.missed(r)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (r.out.isNotEmpty()) Tag("Out now", goodTone)
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More for ${r.series.title}") }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun entry(text: String, go: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; go() })
                if (next != null && !on(next)) entry("Put it on Read next") {
                    val later = next.releasedOn > today
                    store.addNext(LibraryStore.about(next.title, next.author), later, if (later) "Comes ${SeriesWatch.day(next, today)}" else "")
                }
                if (next != null) entry("Search the web for it") { runCatching { context.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, "${next.title} ${next.author} book").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                entry("Stop waiting for it") { store.watch(r.series, false) }
            }
        }
    }
}
