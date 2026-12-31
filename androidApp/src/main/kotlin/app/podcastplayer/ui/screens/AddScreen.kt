package app.podcastplayer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.ui.components.Artwork

/** Search by name, paste a feed or Apple Podcasts link, or import OPML. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddScreen(
    initialText: String,
    results: List<SearchResult>,
    /** Feed URL to podcast id, for shows already subscribed: tapping one opens it. */
    subscribed: Map<String, Long>,
    busy: String?,
    onSubmit: (String) -> Unit,
    onSubscribe: (String) -> Unit,
    onImportOpml: (Uri) -> Unit,
    onFindGuest: () -> Unit = {},
    /** Only on a phone without podcasts yet. */
    onRestore: (() -> Unit)? = null,
    onOpenPodcast: (Long) -> Unit = {},
) {
    var text by rememberSaveable(initialText) { mutableStateOf(initialText) }
    val pickOpml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onImportOpml) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Add podcasts") })
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true,
            placeholder = { Text("Search, or paste a feed or share link") },
            trailingIcon = { IconButton(onClick = { onSubmit(text) }) { Icon(Icons.Filled.Search, "Search") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit(text) }),
        )
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { pickOpml.launch(arrayOf("*/*")) }) {
                Icon(Icons.Filled.FileOpen, null)
                Spacer(Modifier.width(6.dp))
                Text("Import OPML")
            }
            OutlinedButton(onClick = onFindGuest) {
                Icon(Icons.Filled.PersonSearch, null)
                Spacer(Modifier.width(6.dp))
                Text("Find a guest")
            }
        }
        if (busy != null) {
            Text(busy, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Text(
            "Export an OPML file from your previous podcast app and import it here. " +
                "Episodes start unplayed; only listening or marking them played changes that.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (onRestore != null) TextButton(onRestore, Modifier.padding(horizontal = 8.dp)) { Text("Coming from another phone? Restore a backup") }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(results, key = { it.feedUrl }) { r ->
                val existingId = subscribed[r.feedUrl]
                val isSubscribed = existingId != null
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (existingId != null) onOpenPodcast(existingId) else onSubscribe(r.feedUrl) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(r.imageUrl, 56.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        r.author?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                    }
                    Icon(if (isSubscribed) Icons.Filled.Check else Icons.Filled.Add, if (isSubscribed) "Subscribed: open it" else "Subscribe")
                }
            }
        }
    }
}
