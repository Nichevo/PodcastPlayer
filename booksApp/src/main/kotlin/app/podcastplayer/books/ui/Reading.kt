package app.podcastplayer.books.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.ReaderActivity
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.books.data.PhoneBooks
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.reader.BookReading

private fun place(r: BookReading) = "At ${(r.far * 100).toInt()}%" + if (r.on == "PC") ", last read on the PC" else ""

/** Reading a book here, or getting its file from the PC first. */
@Composable
fun OnPhone(store: LibraryStore, b: LibraryBook, e: Ebook) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val have by store.books.have.collectAsState()
    val coming by store.books.coming.collectAsState()
    val reading by store.books.store.saved.collectAsState()
    val r = reading.reading.books[e.id]
    val c = coming[e.id]
    Column(Modifier.padding(top = 14.dp)) {
        when {
            e.id in have -> Row(verticalAlignment = Alignment.CenterVertically) {
                Button({ ReaderActivity.open(context, e.id, b.title) }) { Text(if (r != null && r.far > 0 && r.finishedAt == null) "Read on" else "Read") }
                Text(r?.let(::place).orEmpty(), Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
                TextButton({ store.books.remove(e.id) }) { Text("Take off the phone") }
            }
            c != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.waits ?: "Coming from the PC", style = MaterialTheme.typography.bodyMedium)
                    if (c.waits == null) LinearProgressIndicator({ c.fraction }, Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                if (c.waits != null) TextButton(store.books::again) { Text("Try now") }
                TextButton({ store.books.remove(e.id) }) { Text("Cancel") }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Button({ store.books.get(e.id) }) { Text("Get it from the PC") }
                Text(listOfNotNull(r?.let(::place), e.bytes.takeIf { it > 0 }?.let { "%.1f MB".format(it / 1e6) }).joinToString(", "), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
    }
}

/** The books you're in the middle of, to go on with one tap. */
@Composable
fun ReadOn(store: LibraryStore, shelf: PhoneShelf) {
    val context = LocalContext.current
    val have by store.books.have.collectAsState()
    val reading by store.books.store.saved.collectAsState()
    val open = remember(have, reading.reading.books, shelf.books) {
        val byFile = shelf.books.flatMap { b -> b.ebooks.map { it.id to b } }.toMap()
        have.mapNotNull { id -> byFile[id]?.takeIf { it.status != ReadStatus.READ }?.let { b -> Triple(id, b, reading.reading.books[id]) } }.sortedByDescending { it.third?.at ?: 0 }.take(8)
    }
    if (open.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        open.forEach { (id, b, r) ->
            Surface(Modifier.width(272.dp).clickable { ReaderActivity.open(context, id, b.title) }, RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Cover(store, b.title, b.author, shelf.pictures[b.id], b.cover, 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (r == null || r.far == 0.0) "On the phone, not started" else place(r), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
