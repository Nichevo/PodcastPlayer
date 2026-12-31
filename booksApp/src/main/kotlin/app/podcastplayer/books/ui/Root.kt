package app.podcastplayer.books.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.podcastplayer.books.BooksApp
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.update.UpdateCard
import kotlinx.coroutines.launch

/** A way in from the app's icon. */
enum class Start { CHECK, SCAN }

enum class Tab(val label: String, val title: String, val icon: ImageVector) {
    LIBRARY("Library", "Library", Icons.Outlined.LocalLibrary), CHECK("Check", "Check a book", Icons.Outlined.Search), NEXT("Read next", "Read next", Icons.Outlined.BookmarkAdd)
}

@Composable
fun BooksRoot(store: LibraryStore, start: Start?, onStarted: () -> Unit) {
    val shelf by store.shelf.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.LIBRARY) }
    // The books opened one from another, the last one showing.
    var opened by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var check by rememberSaveable { mutableStateOf("") }
    var scan by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val bar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(t: String) { scope.launch { bar.currentSnackbarData?.dismiss(); bar.showSnackbar(t) } }
    LaunchedEffect(start) { if (start != null) { settings = false; opened = emptyList(); tab = Tab.CHECK; scan = start == Start.SCAN; onStarted() } }
    val book = opened.lastOrNull()?.let { id -> shelf?.let { s -> s.books.firstOrNull { it.id == id } ?: s.next.firstNotNullOfOrNull { l -> l.second?.takeIf { it.id == id } } ?: s.books.firstOrNull { id in it.keys } } }
    BackHandler(settings || opened.isNotEmpty() || tab != Tab.LIBRARY) { if (settings) settings = false else if (opened.isNotEmpty()) opened = opened.dropLast(1) else tab = Tab.LIBRARY }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val alone = !wide && (book != null || settings)
        fun go(t: Tab) { settings = false; if (t != tab) opened = emptyList(); tab = t }
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(bar) },
            bottomBar = { if (!wide && !alone) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) { for (t in Tab.entries) NavigationBarItem(t == tab, { go(t) }, { Icon(t.icon, null) }, label = { Text(t.label) }) } },
        ) { pad ->
            Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer, windowInsets = WindowInsets(0)) {
                    for (t in Tab.entries) NavigationRailItem(t == tab && !settings, { go(t) }, { Icon(t.icon, null) }, label = { Text(t.label) })
                }
                if (alone) Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ if (settings) settings = false else opened = opened.dropLast(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                        if (settings) Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (settings) SettingsPage(store, shelf) else Detail(store, book) { opened = opened + it.id }
                } else {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tab.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            IconButton({ settings = !settings }) { Icon(Icons.Outlined.Settings, "Settings") }
                        }
                        UpdateCard((LocalContext.current.applicationContext as BooksApp).updates, playing = false, after = "Your books stay where they are.")
                        val s = shelf
                        val open: (LibraryBook) -> Unit = { settings = false; opened = listOf(it.id) }
                        when {
                            s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            !store.hasLibrary && tab == Tab.LIBRARY && s.books.isEmpty() -> Welcome(store)
                            tab == Tab.LIBRARY -> Column { ReadOn(store, s); LibraryScreen(store, s, search, { search = it }, book?.id.takeIf { wide }, list, open) }
                            tab == Tab.CHECK -> CheckScreen(store, s, check, { check = it }, scan, { scan = false }, open, ::say)
                            else -> NextScreen(store, s, { adding = true }, open)
                        }
                    }
                    if (wide) {
                        VerticalDivider()
                        Box(Modifier.weight(1.1f).fillMaxHeight()) {
                            if (settings) SettingsPage(store, shelf)
                            else if (book != null) Column {
                                if (opened.size > 1) IconButton({ opened = opened.dropLast(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                                Detail(store, book) { opened = opened + it.id }
                            } else Text("Pick a book to see it here.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (adding) AddSheet(store, null) { adding = false }
}

@Composable
private fun Detail(store: LibraryStore, book: LibraryBook?, onOpen: (LibraryBook) -> Unit) {
    val shelf by store.shelf.collectAsState()
    val s = shelf ?: return
    if (book != null) androidx.compose.runtime.key(book.id) { BookPage(store, s, book, onOpen) }
}

/** Before the first library has come. */
@Composable
private fun Welcome(store: LibraryStore) {
    val sync by store.sync.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (sync.connected) {
            Text("Waiting for your library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Open the newest PodcastPlayer on your PC. It sends the library here within a minute or two. You can add books to Read next already.", Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            sync.problem?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
        } else { Text("Connect to your library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Connect(store) }
    }
}
