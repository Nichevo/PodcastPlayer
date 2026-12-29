package app.podcastplayer.books.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.Finder
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.BookLibrary
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.CheckedBook
import app.podcastplayer.core.books.FoundBookDetails
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryCheck
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.core.books.ReadStatus
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What came of looking a book up outside the library. */
data class Lookup(val words: String = "", val books: List<FoundBookDetails>? = null, val failed: Boolean = false)

/** The catalogue's answer for [words], a moment after you stop typing. [books] is null while it's being asked. */
@Composable
fun lookup(words: String, on: Boolean, wait: Long = 700): Lookup {
    val r by produceState(Lookup(), words, on) {
        value = Lookup(words)
        if (!on || words.trim().length < 3) return@produceState
        delay(wait)
        value = try { Lookup(words, Finder.find(words)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Lookup(words, emptyList(), failed = true) }
    }
    return if (r.words == words) r else Lookup(words)
}

@Composable
fun rememberScan(onResult: (String) -> Unit, onProblem: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    return {
        // Google's own scanner: it has its own screen and needs no camera permission from this app.
        val scanner = GmsBarcodeScanning.getClient(context, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_UPC_A).enableAutoZoom().build())
        scanner.startScan().addOnSuccessListener { b ->
            val isbn = b.rawValue?.takeIf { it.startsWith("978") || it.startsWith("979") }?.let(Goodreads::isbn)
            if (isbn != null) onResult(isbn) else onProblem("That isn't a book's barcode. Look for the one that starts with 978.")
        }.addOnFailureListener {
            ModuleInstall.getClient(context).installModules(ModuleInstallRequest.newBuilder().addApi(scanner).build())
            onProblem("The scanner isn't ready yet. Google Play is getting it: try again in a minute.")
        }
    }
}

/** "Do I already have this?" The library answers at once; the catalogue names what isn't in it. */
@Composable
fun CheckScreen(store: LibraryStore, shelf: PhoneShelf, query: String, onQuery: (String) -> Unit, scanNow: Boolean, onScanned: () -> Unit, onOpen: (LibraryBook) -> Unit, onSay: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scan = rememberScan(onQuery, onSay)
    LaunchedEffect(scanNow) { if (scanNow) { onScanned(); scan() } }
    val isbn = remember(query) { Goodreads.isbn(query)?.takeIf { query.none(Char::isLetter) } }
    val mine by produceState<Pair<String, CheckedBook>?>(null, query, shelf.books) { value = withContext(Dispatchers.Default) { query to LibraryCheck.find(query, shelf.books) } }
    val here = mine?.takeIf { it.first == query }?.second
    val found = lookup(query, here != null && here.found.isEmpty())
    var nth by remember(query) { mutableIntStateOf(0) }
    val other = found.books?.getOrNull(nth)
    // A scanned book may be another edition of one you have.
    val same = remember(other, shelf.books) { other?.let { LibraryCheck.find(it.title, shelf.books, it.author).found }.orEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SearchField(query, "Title, author or ISBN", onChange = onQuery)
            Row(Modifier.padding(top = 6.dp)) { SoftButton("Scan barcode", Icons.Outlined.QrCodeScanner, onClick = scan) }
        }
        if (query.trim().length < 2) { item { Text("Type a title, or scan the barcode on the back, to see if you already have a book.", color = muted) }; return@LazyColumn }
        if (here == null) return@LazyColumn
        val sure = here.found.ifEmpty { if (isbn != null) same else emptyList() }
        if (sure.isNotEmpty()) {
            items(sure, key = { "f" + it.id }) { b -> Have(store, shelf, b, if (here.found.isEmpty()) "By its barcode this may be another edition." else null, onOpen) }
            val by = sure.first()
            val also = LibraryCheck.alsoBy(by.author, by.id, shelf.books).filter { o -> sure.none { it.id == o.id } }.sortedByDescending { it.have }
            if (also.isNotEmpty()) {
                item { Heading("Also by ${BookText.authors(by.author).first()}") }
                items(also.take(20), key = { "a" + it.id }) { BookLine(store, it, shelf.pictures[it.id]) { onOpen(it) } }
            }
            return@LazyColumn
        }
        if (here.maybe.isNotEmpty()) {
            item { Heading(if (here.maybe.size == 1) "In your library" else "In your library, ${here.maybe.size} that fit") }
            items(here.maybe.take(12), key = { "m" + it.id }) { BookLine(store, it, shelf.pictures[it.id]) { onOpen(it) } }
        }
        item {
            NotFound(store, shelf, query, isbn, found, other, same, here.maybe.isNotEmpty(), onSay, onOpen)
            if (found.books.orEmpty().size > 1) { Heading("Or did you mean") }
        }
        items(found.books.orEmpty().withIndex().filter { it.index != nth }, key = { "o" + it.index }) { (i, f) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Cover(store, f.title, f.author, null, f.cover, 40.dp)
                Column(Modifier.weight(1f)) { Text(f.title, style = MaterialTheme.typography.titleSmall, maxLines = 2); Text(listOfNotNull(f.author, f.year).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1) }
                TextButton({ nth = i }) { Text("This one") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Have(store: LibraryStore, shelf: PhoneShelf, b: LibraryBook, hint: String?, onOpen: (LibraryBook) -> Unit) {
    val tone = if (b.have) goodTone else askTone
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tone.back).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (b.have) "You have it" else if (b.status == ReadStatus.READ) "You've read it" else "No copy known", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = tone.text)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Cover(store, b.title, b.author, shelf.pictures[b.id], b.cover, 72.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(b.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    for (t in listOfNotNull(b.author, b.seriesLabel, if (b.have) forms(b) else "It's on Goodreads, without a copy that's known.", day(b.addedOn)?.takeIf { b.have }?.let { "Since $it" }, statusLine(b), hint)) Text(t, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftButton("Show the book") { onOpen(b) }
            if (shelf.next.none { it.second?.id == b.id }) SoftButton("Read next", Icons.Outlined.Add) { store.addNext(About(b), later = false, read = b.status == ReadStatus.READ) } else Tag("On Read next")
            if (!b.have) Own(store, About(b))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotFound(store: LibraryStore, shelf: PhoneShelf, query: String, isbn: String?, found: Lookup, other: FoundBookDetails?, same: List<LibraryBook>, near: Boolean, onSay: (String) -> Unit, onOpen: (LibraryBook) -> Unit) {
    // Found under a name you typed in part: the catalogue knows the whole one.
    if (same.isNotEmpty()) { Have(store, shelf, same.first(), null, onOpen); return }
    val typed = remember(query) { Typed.of(query) }
    val about = if (other != null) LibraryStore.about(other.title, other.author, isbn) else if (isbn == null) LibraryStore.about(typed.title, typed.author) else null
    val listed = about?.let { a -> shelf.next.any { BookLibrary.key(it.first.title, it.first.author) == a.id } } ?: false
    val tone = askTone
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tone.back).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (near) "None of these?" else "Not found", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = tone.text)
            Text(if (near) "Type more of the title to be sure." else "It may still be on a shelf: the library only knows the paper books you told it about.", style = MaterialTheme.typography.bodyMedium)
            if (other != null) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Cover(store, other.title, other.author, null, other.cover, 72.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(other.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    for (t in listOfNotNull(other.author, other.series?.let { s -> other.part?.let { "$s, book $it" } ?: s }, listOfNotNull(other.year, other.pages?.let { "$it pages" }).joinToString(" · ").ifEmpty { null })) Text(t, style = MaterialTheme.typography.bodyMedium)
                }
            } else Text(
                when { found.books == null -> "Looking up its details…"; found.failed -> "Its details couldn't be looked up: no connection."; else -> "The catalogue doesn't know it either." }, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (about != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (listed) Tag("On Read next") else MainButton("Read next", Icons.Outlined.Add) { store.addNext(about, later = false); onSay("${about.title} is on Read next") }
            Own(store, about)
        }
    }
}

/** "I own it", as paper or on Kindle. */
@Composable
fun Own(store: LibraryStore, about: About) {
    var open by remember { mutableStateOf(false) }
    Box {
        SoftButton("I own it") { open = true }
        DropdownMenu(open, { open = false }) { for (f in OWN_FORMS) DropdownMenuItem({ Text(if (f == app.podcastplayer.core.books.BookForm.PAPER) "On paper" else "On ${f.label}") }, { open = false; store.setForm(about, f, true) }) }
    }
}

/** "Quiet Machines by Ruth Adair", as typed. */
data class Typed(val title: String, val author: String) {
    companion object {
        private val BY = Regex("""(?i)^(.{2,}?)\s+by\s+(\S+.*)$""")
        fun of(s: String): Typed = BY.find(s.trim())?.let { Typed(it.groupValues[1], it.groupValues[2]) } ?: Typed(s.trim(), "")
    }
}
