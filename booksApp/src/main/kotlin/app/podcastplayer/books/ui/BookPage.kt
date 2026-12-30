package app.podcastplayer.books.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.books.data.PhoneBooks
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryCheck
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.SeriesWatch

/** Everything about one book, and what you can say about it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookPage(store: LibraryStore, shelf: PhoneShelf, b: LibraryBook, onOpen: (LibraryBook) -> Unit, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val about = About(b)
    val line = shelf.next.firstOrNull { it.second?.id == b.id }?.first
    var writing by remember(b.id) { mutableStateOf(false) }
    var allAbout by remember(b.id) { mutableStateOf(false) }
    val series = remember(b.series, shelf.books) { b.series?.let { s -> BookText.series(s).let { k -> shelf.books.filter { it.id != b.id && it.series != null && BookText.series(it.series!!) == k }.sortedBy { it.seriesPart?.toDoubleOrNull() ?: 999.0 } } }.orEmpty() }
    val also = remember(b.author, shelf.books) { LibraryCheck.alsoBy(b.author, b.id, shelf.books).filter { o -> series.none { it.id == o.id } } }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Cover(store, b.title, b.author, shelf.pictures[b.id], b.cover, 104.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(b.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(b.author.ifBlank { "Unknown author" }, style = MaterialTheme.typography.bodyLarge)
                    b.seriesLabel?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = muted) }
                    Text(listOfNotNull(b.year, b.pages?.let { "$it pages" }, b.average?.let { "$it on Goodreads" }).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = muted)
                    if (b.genres.isNotEmpty()) Text(b.genres.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            }
        }
        b.readable?.let { e -> item { OnPhone(store, b, e) } }
        item {
            Heading("Have it as")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                for (f in b.forms.sorted().filter { it !in OWN_FORMS }) Row(Modifier.padding(vertical = 12.dp)) { Tag(f.label + " on the PC", goodTone) }
                for (f in OWN_FORMS) FilterChip(f in b.forms, { store.setForm(about, f, f !in b.forms) }, { Text(f.label) }, leadingIcon = if (f in b.forms) { { Icon(Icons.Outlined.Check, null) } } else null)
            }
            if (!b.have) Text("No copy known. It may still be on a shelf.", style = MaterialTheme.typography.bodySmall, color = muted)
            day(b.addedOn)?.takeIf { b.have }?.let { Text("Since $it", style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        if (!b.have) item {
            Heading("Where to buy")
            Shops(b.title, b.author, line?.link, line?.let { shelf.buy[it.at] })
        }
        item {
            Heading("Reading")
            Choice(ReadStatus.entries.map { it to it.label }, b.status) { if (it != b.status) store.setStatus(about, it) }
            for (r in b.reads.filter { it.startedOn != null || it.finishedOn != null }.reversed()) Text(
                when { r.finishedOn == null -> "Started ${day(r.startedOn)}"; r.startedOn == null -> "Finished ${day(r.finishedOn)}"; else -> "${day(r.startedOn)} to ${day(r.finishedOn)}" },
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = muted,
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 1..5) IconButton({ store.setStars(about, if (b.stars == i) 0 else i) }) {
                    Icon(if (i <= b.stars) Icons.Outlined.Star else Icons.Outlined.StarBorder, if (i == 1) "1 star" else "$i stars", tint = if (i <= b.stars) MaterialTheme.colorScheme.tertiary else muted)
                }
            }
            if (!b.review.isNullOrBlank()) Text(b.review!!, style = MaterialTheme.typography.bodyMedium)
            TextButton({ writing = true }) { Text(if (b.review.isNullOrBlank()) "Write a review" else "Change the review") }
        }
        item {
            Heading("Read next")
            if (line != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (line.later) "On the list, under Later" else "On the list, under Next", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton({ store.removeNext(line) }) { Text("Take off") }
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton("Next", Icons.Outlined.Add) { store.addNext(about, later = false, read = b.status == ReadStatus.READ) }
                SoftButton("Later", Icons.Outlined.Add) { store.addNext(about, later = true, read = b.status == ReadStatus.READ) }
            }
            if (line != null && line.note.isNotBlank()) Text(line.note, style = MaterialTheme.typography.bodySmall, color = muted)
            SeriesWatch.of(b)?.let { w ->
                val on = shelf.watched.any { it.key == w.key }
                FilterChip(on, { store.watch(w, !on) }, { Text(if (on) "Waiting for the next in ${w.title}" else "Wait for the next in ${w.title}", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, leadingIcon = if (on) { { Icon(Icons.Outlined.Check, null) } } else null)
            }
        }
        if (!b.about.isNullOrBlank()) item {
            Heading("About")
            Text(b.about!!, style = MaterialTheme.typography.bodyMedium, maxLines = if (allAbout) Int.MAX_VALUE else 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (b.about!!.length > 280) TextButton({ allAbout = !allAbout }) { Text(if (allAbout) "Less" else "More") }
        }
        if (series.isNotEmpty()) {
            item { Heading("More of ${b.series}") }
            items(series, key = { "s" + it.id }) { BookLine(store, it, shelf.pictures[it.id]) { onOpen(it) } }
        }
        if (also.isNotEmpty()) {
            item { Heading("Also by ${BookText.authors(b.author).first()}") }
            items(also.take(30), key = { "a" + it.id }) { BookLine(store, it, shelf.pictures[it.id]) { onOpen(it) } }
        }
    }
    if (writing) {
        var text by remember { mutableStateOf(b.review.orEmpty()) }
        AlertDialog(
            { writing = false }, title = { Text("Your review") }, text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 4) },
            confirmButton = { TextButton({ store.setReview(about, text); writing = false }) { Text("Save") } }, dismissButton = { TextButton({ writing = false }) { Text("Cancel") } },
        )
    }
}
