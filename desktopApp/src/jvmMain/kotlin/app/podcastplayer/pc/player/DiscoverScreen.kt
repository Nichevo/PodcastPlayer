package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.sync.SyncPodcast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Discover: search any podcast, the genres you listen to most, and rows of suggestions. Clicking a
 * show opens its episodes (play one without subscribing); Subscribe adds it here and on the phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverPage(discover: Discover, lib: Library, scope: CoroutineScope, onOpen: (SyncPodcast) -> Unit) {
    val state by discover.state.collectAsState()
    val data by lib.data.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<Result<List<SearchResult>>?>(null) }
    var searching by remember { mutableStateOf(false) }
    fun search() {
        val q = query.trim()
        if (q.isEmpty()) { results = null; return }
        if (searching) return
        searching = true
        scope.launch {
            results = withContext(Dispatchers.IO) { runCatching { discover.search(q) } }
            searching = false
        }
    }
    fun open(r: SearchResult) = onOpen(data.podcasts.firstOrNull { it.feedUrl == r.feedUrl } ?: SyncPodcast(r.feedUrl, r.title, r.author, r.imageUrl))
    val subscribed = data.podcasts.map { it.feedUrl }.toSet()

    LazyColumn(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Discover", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                OutlinedTextField(
                    query, { query = it; if (it.isBlank()) results = null }, singleLine = true,
                    placeholder = { Text("Search all podcasts") }, modifier = Modifier.width(320.dp).typing(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                )
                TextButton(enabled = query.isNotBlank() && !searching, onClick = { search() }) { Text(if (searching) "Searching…" else "Search") }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = !state.loading, onClick = { discover.load(scope, force = true) }) { Text(if (state.loading) "Loading…" else "Refresh") }
            }
            Text("Free sources only: shows your favourites recommend, and Apple's charts for what you listen to.", color = Quiet, fontSize = 13.sp)
        }
        results?.let { r ->
            item {
                Text("Results", fontWeight = FontWeight.SemiBold, color = Indigo)
                r.exceptionOrNull()?.let { Text("Search didn't work: ${it.message}", color = Color(0xFFB3261E), fontSize = 13.sp) }
                if (r.getOrNull()?.isEmpty() == true) Text("Nothing found.", color = Quiet)
            }
            items(r.getOrNull().orEmpty().distinctBy { it.feedUrl }, key = { "r-" + it.feedUrl }) { s ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open(s) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtworkBox(s.imageUrl, 48.dp, Lavender)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, fontWeight = FontWeight.Medium)
                        s.author?.let { Text(it, color = Quiet, fontSize = 12.sp, maxLines = 1) }
                    }
                    if (s.feedUrl in subscribed) Text("Subscribed", color = Quiet, fontSize = 12.sp)
                    else TextButton(onClick = { lib.subscribe(s.feedUrl, s.title, s.imageUrl) }) { Text("Subscribe") }
                }
            }
        }
        if (state.taste.isNotEmpty()) item {
            Text("What you listen to", fontWeight = FontWeight.SemiBold, color = Indigo)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.taste.take(6).forEach { g ->
                    Text(
                        "${g.genre} ${(g.share * 100).toInt()}%", fontSize = 12.sp, color = Indigo, maxLines = 1, softWrap = false,
                        modifier = Modifier.background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (state.loading && state.rows.isEmpty()) item { Text("Finding shows for you…", color = Quiet) }
        if (state.failed.isNotEmpty()) item { Text("Couldn't reach: ${state.failed.joinToString()}", color = Quiet, fontSize = 12.sp) }
        items(state.rows, key = { "row-" + it.title }) { row ->
            Column {
                Text(row.title, fontWeight = FontWeight.SemiBold, color = Indigo)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(row.items.filter { it.show.feedUrl !in subscribed }.distinctBy { it.show.feedUrl }, key = { it.show.feedUrl }) { s ->
                        Column(Modifier.width(150.dp).clip(RoundedCornerShape(10.dp)).clickable { open(s.show) }.padding(6.dp)) {
                            ArtworkBox(s.show.imageUrl, 138.dp, Lavender)
                            Spacer(Modifier.height(6.dp))
                            Text(s.show.title, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(s.reason, color = Quiet, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row {
                                TextButton(onClick = { lib.subscribe(s.show.feedUrl, s.show.title, s.show.imageUrl) }) { Text("Subscribe", fontSize = 12.sp) }
                                TextButton(onClick = { discover.dismiss(s.show.feedUrl) }) { Text("✕", color = Quiet) }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
