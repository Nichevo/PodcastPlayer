package app.podcastplayer.books.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.books.data.PhoneBooks
import app.podcastplayer.core.books.Facet
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryGroup
import app.podcastplayer.core.books.LibraryPageData
import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.books.LibrarySort
import app.podcastplayer.core.books.LibrarySyncFiles
import app.podcastplayer.core.books.LibraryView
import app.podcastplayer.core.books.PhoneShelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The filters and order you left the page with. */
object KeptView {
    private fun prefs(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    fun load(context: Context): LibraryView = prefs(context).getString("view", null)?.let { runCatching { LibrarySyncFiles.json.decodeFromString(LibraryView.serializer(), it) }.getOrNull() } ?: LibraryView()
    fun save(context: Context, v: LibraryView) = prefs(context).edit().putString("view", LibrarySyncFiles.json.encodeToString(LibraryView.serializer(), v)).apply()
}

/** What the phone can filter by. The folders are the PC's own business. */
private val FACETS = listOf(Facet.COPY, Facet.STATUS, Facet.FORM, Facet.PHONE, Facet.SERIES, Facet.GENRE, Facet.AUTHOR, Facet.STARS, Facet.LENGTH, Facet.YEAR_READ, Facet.SHELF)

@Composable
fun LibraryScreen(store: LibraryStore, shelf: PhoneShelf, query: String, onQuery: (String) -> Unit, picked: String?, list: LazyListState, onOpen: (LibraryBook) -> Unit) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var view by remember { mutableStateOf(KeptView.load(context)) }
    var page by remember { mutableStateOf<LibraryPageData?>(null) }
    var filtering by remember { mutableStateOf(false) }
    fun set(v: LibraryView) { view = v; KeptView.save(context, v) }
    val have by store.books.have.collectAsState()
    val coming by store.books.coming.collectAsState()
    LaunchedEffect(shelf.books, view, query, have, coming.keys) { page = withContext(Dispatchers.Default) { LibraryShelf.page(shelf.books, view, query, phone = { PhoneBooks.where(it, have, coming.keys) }) } }
    Column(Modifier.fillMaxSize()) {
        SearchField(query, "Title, author, series or ISBN", Modifier.padding(horizontal = 16.dp), onQuery)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(false, { filtering = true }, { Text("Filter and sort") }, leadingIcon = { Icon(Icons.Outlined.FilterList, null) })
            for ((f, keys) in view.picked) for (k in keys) FilterChip(true, { set(view.toggle(f, k)) }, { Text(LibraryShelf.label(f, k, shelf.books)) }, trailingIcon = { Icon(Icons.Outlined.Close, "Remove") })
        }
        val p = page ?: return@Column
        Text(
            (if (p.shown == 1) "1 book" else "${"%,d".format(p.shown)} books") + ", by ${view.sort.label.lowercase().let { if (it.startsWith("goodreads")) "Goodreads rating" else it }}",
            Modifier.padding(horizontal = 16.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = muted,
        )
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp)) {
            if (p.shown == 0) item { Text(if (query.isBlank()) "No books with these filters." else "Nothing here for “$query”. The filters above may leave it out.", Modifier.padding(8.dp), color = muted) }
            p.sections.forEachIndexed { i, s ->
                if (s.title != null) item(key = "h$i") { Heading("${s.title}  ${s.books.size}", Modifier.padding(horizontal = 8.dp)) }
                items(s.books, key = { "$i ${it.id}" }) { BookLine(store, it, shelf.pictures[it.id], picked = it.id == picked) { onOpen(it) } }
            }
        }
    }
    if (filtering) page?.let { Filters(it, view, ::set) { filtering = false } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Filters(page: LibraryPageData, view: LibraryView, onView: (LibraryView) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var open by remember { mutableStateOf(setOf(Facet.COPY, Facet.STATUS, Facet.FORM, Facet.PHONE)) }
        var more by remember { mutableStateOf(emptySet<Facet>()) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (page.shown == 1) "1 book" else "${"%,d".format(page.shown)} books", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ onView(view.copy(picked = emptyMap())) }, enabled = view.picked.isNotEmpty()) { Text("Clear filters") }
            TextButton(onClose) { Text("Done") }
        }
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item {
                Heading("Sort by")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in LibrarySort.entries) FilterChip(s == view.sort, { onView(view.sortBy(s)) }, { Text(s.label) }, trailingIcon = if (s == view.sort) { { Icon(if (view.down) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward, if (view.down) "Highest first" else "Lowest first") } } else null)
                }
                Heading("Group by")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (g in LibraryGroup.entries) FilterChip(g == view.group, { onView(view.copy(group = g)) }, { Text(g.label) }) }
            }
            for (f in FACETS) {
                val options = page.facets[f].orEmpty()
                if (options.isEmpty()) continue
                item(key = f) {
                    Row(Modifier.fillMaxWidth().clickable { open = if (f in open) open - f else open + f }, verticalAlignment = Alignment.CenterVertically) {
                        Heading(f.label, Modifier.weight(1f))
                        Icon(if (f in open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (f in open) "Close" else "Open")
                    }
                    if (f in open) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val all = f in more || options.size <= 14
                        for (o in if (all) options else options.filterIndexed { i, o -> i < 12 || o.on }) FilterChip(o.on, { onView(view.toggle(f, o.key)) }, { Text("${o.label}  ${o.count}") })
                        if (!all) TextButton({ more = more + f }) { Text("All ${options.size}") }
                    }
                }
            }
        }
    }
}
