package app.podcastplayer.books.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.podcastplayer.books.BooksApp
import app.podcastplayer.books.BuildConfig
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.books.data.Logins
import app.podcastplayer.core.books.PhoneShelf
import app.podcastplayer.update.UpdateSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** "3:42 pm" today, else with the day. */
fun clock(at: Long): String {
    val today = DateFormat.getDateInstance(DateFormat.MEDIUM).let { it.format(Date(at)) == it.format(Date()) }
    return (if (today) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)) + ", ") + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
}

@Composable
fun SettingsPage(store: LibraryStore, shelf: PhoneShelf?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val sync by store.sync.collectAsState()
    val waiting by store.waiting.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
        Heading("Your library")
        if (shelf != null && store.hasLibrary) Text("${"%,d".format(shelf.books.size)} books, ${"%,d".format(shelf.books.count { it.have })} of them with a copy. The PC app keeps the library; this phone has a copy.")
        for (t in listOfNotNull(
            sync.pcAt.takeIf { it > 0 }?.let { "The PC last wrote it: ${clock(it)}" }, sync.at.takeIf { it > 0 }?.let { "This phone last looked: ${clock(it)}" },
            when (waiting.size) { 0 -> null; 1 -> "1 change is waiting for the PC. It takes it over when its PodcastPlayer is open."; else -> "${waiting.size} changes are waiting for the PC. It takes them over when its PodcastPlayer is open." },
        )) Text(t, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
        sync.problem?.let { Text(it, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.error) }
        TextButton({ scope.launch { store.sync(context) } }, enabled = !sync.busy) { Text(if (sync.busy) "Looking…" else "Look for news now") }
        Heading("Dropbox")
        Connect(store)
        Heading("About")
        UpdateSection((context.applicationContext as BooksApp).updates, "Books ${BuildConfig.VERSION_NAME}")
        Text("Titles you look up are asked of Open Library, a free catalogue. Nothing else is sent there.", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

private enum class From { PODCASTS, OWN, NONE }

/** The connection to the PC goes through your Dropbox: the podcast app's, or one of its own. */
@Composable
fun Connect(store: LibraryStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var again by remember { mutableIntStateOf(0) }
    var key by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var byHand by remember { mutableStateOf(false) }
    val from by produceState<From?>(null, again) { value = withContext(Dispatchers.IO) { if (Logins.fromPodcastApp(context) != null) From.PODCASTS else if (Logins.own(context) != null) From.OWN else From.NONE } }
    fun looked(c: Context) { again++; scope.launch { store.sync(c) } }
    when (from) {
        null -> {}
        From.PODCASTS -> Text("Connected through the PodcastPlayer app on this phone.", style = MaterialTheme.typography.bodyMedium)
        From.OWN -> { Text("Connected.", style = MaterialTheme.typography.bodyMedium); TextButton({ Logins.forget(context); looked(context) }) { Text("Disconnect") } }
        From.NONE -> {
            Text("Not connected. This app uses the Dropbox connection of the PodcastPlayer app on this phone: install its newest version, and see that Dropbox is connected there (Settings, Backup & export).", style = MaterialTheme.typography.bodyMedium)
            TextButton({ looked(context) }) { Text("Try again") }
            if (!byHand && !Logins.started(context)) TextButton({ byHand = true }) { Text("Connect without the PodcastPlayer app") }
            else {
                Text("Type the App key of the Dropbox app you made for PodcastPlayer. Dropbox then shows a code to copy here.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = muted)
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("App key") }, singleLine = true)
                TextButton({ if (!openLink(context, Logins.start(context, key.trim()))) problem = "The browser couldn't be opened"; again++ }, enabled = key.isNotBlank()) { Text("Open Dropbox") }
                if (Logins.started(context)) {
                    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Code from Dropbox") }, singleLine = true)
                    TextButton({ scope.launch { problem = withContext(Dispatchers.IO) { runCatching { Logins.finish(context, code) } }.exceptionOrNull()?.message; if (problem == null) { store.forget(); looked(context) } } }, enabled = code.isNotBlank()) { Text("Finish") }
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
