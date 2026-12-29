package app.podcastplayer.books.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.Finder
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookLink
import app.podcastplayer.core.books.LibraryCheck
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.books.SharedBook
import app.podcastplayer.core.books.ShopTitle
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Where a shared book came from, if that's worth remembering: "From r/books, 29 Dec". */
internal fun origin(link: String?): String {
    val uri = link?.let(Uri::parse) ?: return ""
    val from = if (uri.host.orEmpty().endsWith("reddit.com")) uri.pathSegments.let { p -> if (p.size > 1 && p[0] == "r") "r/${p[1]}" else "Reddit" } else return ""
    return "From $from, " + LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM"))
}

/** Adds a book to Read next: from a link, or from what you type. Says first if you have it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddSheet(store: LibraryStore, shared: SharedBook?, onClose: () -> Unit) {
    val shelf by store.shelf.collectAsState()
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) { AddBook(store, shelf ?: PhoneShelf(), shared, onClose) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddBook(store: LibraryStore, shelf: PhoneShelf, shared: SharedBook?, onClose: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var link by rememberSaveable { mutableStateOf(shared?.link) }
    var words by rememberSaveable { mutableStateOf(shared?.isbn ?: shared?.title.orEmpty()) }
    var opening by remember { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(shared == null) }
    var later by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf(origin(shared?.link)) }
    var nth by remember(words) { mutableIntStateOf(0) }

    // The page a link leads to says which book it is. The link's own words are often the series, or say nothing.
    var said by remember { mutableStateOf<SharedBook?>(null) }
    suspend fun open(url: String, without: SharedBook?) {
        opening = true
        val s = withTimeoutOrNull(15_000) { Finder.open(url) }?.takeIf { it.title != null } ?: without
        opening = false
        said = s
        words = if (s?.author.isNullOrBlank()) s?.isbn ?: s?.title.orEmpty() else "${ShopTitle.of(s.title.orEmpty()).title} by ${s.author}"
        if (words.isEmpty()) typing = true
    }
    LaunchedEffect(Unit) { if (words.isEmpty() || shared?.link != null && shared.title == BookLink.parse(shared.link!!).title) link?.let { open(it, shared) } ?: run { typing = true } }

    if (typing) SearchField(words, "Title, author, ISBN or a link") { t ->
        said = null
        val url = t.trim().takeIf(BookLink::isLink)
        if (url == null) words = t else { link = url; words = "" }
    }
    LaunchedEffect(link) { if (typing && words.isEmpty()) link?.let { if (it != shared?.link) open(it, SharedBook.parse(it)) } }

    val found = lookup(words, words.isNotBlank(), if (typing) 700 else 0)
    // The page's own title and author go first; the catalogue only adds to them.
    val page = said?.takeIf { !it.author.isNullOrBlank() }
    val hits = found.books?.filter { b -> said?.fits(b.title, b.author) != false }
    val other = hits?.getOrNull(nth)
    val typed = remember(words) { Typed.of(words) }
    val name = page?.title ?: other?.title ?: typed.title
    val by = page?.author ?: other?.author ?: typed.author
    val mine = remember(name, by, shelf) { LibraryCheck.find(name, shelf.books, by).found.firstOrNull() }
    val title = mine?.title ?: name
    val author = mine?.author ?: by
    val about = mine?.let(::About) ?: LibraryStore.about(title, author, page?.isbn ?: shared?.isbn)
    val on = shelf.next.any { (n, b) -> b != null && b.id == mine?.id || BookLibrary.key(n.title, n.author) == about.id }
    // The number of a book nobody knows is no title.
    val named = other != null || words.any { it.isLetter() }

    if (opening) Text("Opening the link…", Modifier.padding(vertical = 16.dp), color = muted)
    else if (words.isBlank()) Text(if (link != null) "The link doesn't say which book it is. Type its title." else "Type a title, or paste a link from a shop.", Modifier.padding(vertical = 16.dp), color = muted)
    else {
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(store, title, author, mine?.let { shelf.pictures[it.id] }, mine?.cover ?: other?.cover, 76.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                for (t in listOfNotNull(author.ifBlank { null }, mine?.seriesLabel ?: other?.series?.let { s -> other.part?.let { "$s, book $it" } ?: s }, other?.year)) Text(t, style = MaterialTheme.typography.bodyMedium, color = muted)
                val (text, tone) = when {
                    found.books == null && mine == null -> "Looking it up…" to null
                    on -> "Already on Read next" to goodTone
                    mine?.have == true -> "You have it: ${forms(mine)}" + (if (mine.status == ReadStatus.READ) ". ${statusLine(mine)}" else "") to goodTone
                    mine?.status == ReadStatus.READ -> "You've read it" to goodTone
                    mine != null -> "On Goodreads, no copy known" to askTone
                    else -> "Not found in your library" to askTone
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = tone?.text ?: muted)
                if (found.failed) Text("No connection, so its details are missing. The PC looks them up.", style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        val others = hits.orEmpty().withIndex().filter { it.index != nth }
        if (typing && page == null) for ((i, f) in others.take(4)) TextButton({ nth = i }) { Text("Or: ${f.title}, ${f.author}", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        Text("Put it in", Modifier.padding(top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
        Choice(listOf(false to "Next", true to "Later"), later) { later = it }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Note") }, singleLine = true)
    }
    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        MainButton("Add to Read next", enabled = !opening && words.isNotBlank() && named && !on) { store.addNext(about, later, note, link, read = mine?.status == ReadStatus.READ); onClose() }
        if (!opening && words.isNotBlank() && named && mine?.have != true) Own(store, about)
        if (!typing) TextButton({ typing = true }) { Text("Not this book") } else TextButton(onClose) { Text("Close") }
    }
}
