package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.PlaylistEntity
import app.podcastplayer.ui.components.AddedBadges
import app.podcastplayer.ui.components.EpisodeRow
import app.podcastplayer.ui.components.EpisodeSwipe
import app.podcastplayer.ui.components.SwipeSetup
import app.podcastplayer.ui.components.ToggleRow

/** All playlists, plus the way in to the auto-add rules. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    playlists: List<PlaylistEntity>,
    counts: Map<Long, Int>,
    rules: List<AutoAddRule>,
    onOpen: (PlaylistEntity) -> Unit,
    onOpenRules: () -> Unit,
    onNewPlaylist: (String) -> Unit,
    onNewSmartPlaylist: () -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Playlists") })
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                val active = rules.count { it.enabled }
                ListItem(
                    headlineContent = { Text("Auto-add rules") },
                    supportingContent = {
                        Text(
                            when {
                                rules.isEmpty() -> "Send new episodes to Up Next or a playlist automatically"
                                else -> "$active of ${rules.size} on"
                            }
                        )
                    },
                    leadingContent = { Icon(Icons.Filled.AutoMode, null) },
                    modifier = Modifier.clickable(onClick = onOpenRules),
                )
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { naming = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Playlist")
                    }
                    OutlinedButton(onClick = onNewSmartPlaylist, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.FilterList, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Smart playlist")
                    }
                }
            }
            if (playlists.isEmpty()) {
                item {
                    Text(
                        "A playlist holds episodes you (or a rule) put there, in your order. " +
                            "A smart playlist is a saved filter, such as \"unplayed, under 20 minutes\", that keeps itself up to date.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(playlists, key = { it.id }) { p ->
                ListItem(
                    headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(if (p.smart) "Smart playlist" else "${counts[p.id] ?: 0} episodes")
                    },
                    leadingContent = {
                        Icon(if (p.smart) Icons.Filled.FilterList else Icons.AutoMirrored.Filled.QueueMusic, null)
                    },
                    modifier = Modifier.clickable { onOpen(p) },
                )
            }
        }
    }
    if (naming) {
        NameDialog(title = "New playlist", initial = "", onDone = { onNewPlaylist(it); naming = false }, onDismiss = { naming = false })
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Rename, download switch and delete for a manual playlist. */
@Composable
fun PlaylistSettingsDialog(
    playlist: PlaylistEntity,
    onSave: (PlaylistEntity) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var p by remember { mutableStateOf(playlist) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlist settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Name") }, singleLine = true)
                ToggleRow("Download its episodes", p.download) { p = p.copy(download = it) }
                Text(
                    "Downloads follow your network rules and storage cap; Up Next and the newest episodes come first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }) {
                    Text(if (confirmDelete) "Tap again to delete" else "Delete playlist", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(p.copy(name = p.name.trim().ifEmpty { playlist.name })) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Choose a manual playlist for some episodes, or start a new one. */
@Composable
fun AddToPlaylistDialog(
    playlists: List<PlaylistEntity>,
    count: Int,
    onPick: (Long) -> Unit,
    onNew: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    val manual = playlists.filter { !it.smart }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Add to playlist" else "Add $count episodes to playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(manual, key = { it.id }) { p ->
                        ListItem(
                            headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                            modifier = Modifier.clickable { onPick(p.id) },
                        )
                    }
                }
                OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onNew(newName) }, enabled = newName.isNotBlank()) { Text("Create and add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A smart playlist's current episodes. Long-press to pick several and queue them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPlaylistScreen(
    playlist: PlaylistEntity?,
    episodes: List<EpisodeWithPodcast>?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onPlay: (Long) -> Unit,
    onPlayNext: (List<Long>) -> Unit,
    onPlayLast: (List<Long>) -> Unit,
    onAddToPlaylist: (List<Long>) -> Unit,
    swipe: SwipeSetup? = null,
) {
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val list = episodes.orEmpty()
    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty()) {
            TopAppBar(
                title = {
                    Column {
                        Text(playlist?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (episodes != null) {
                            val total = list.sumOf { ((it.episode.durationSec ?: 0) - it.episode.positionMs / 1000).coerceAtLeast(0) }
                            Text(
                                "${list.size} episodes · ${Durations.short(total)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { onPlayLast(list.map { it.episode.id }) }, enabled = list.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, "Add all to Up Next")
                    }
                    IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit smart playlist") }
                },
            )
        } else {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Clear selection") } },
                actions = {
                    val ids = list.map { it.episode.id }.filter { it in selected }
                    IconButton(onClick = { selected = list.map { it.episode.id }.toSet() }) { Icon(Icons.Filled.DoneAll, "Select all") }
                    IconButton(onClick = { onPlayNext(ids); selected = emptySet() }) { Icon(Icons.Filled.VerticalAlignTop, "Play next") }
                    IconButton(onClick = { onPlayLast(ids); selected = emptySet() }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Play last") }
                    IconButton(onClick = { onAddToPlaylist(ids); selected = emptySet() }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Add to playlist") }
                },
            )
        }
        if (episodes != null && list.isEmpty()) {
            EmptyState("Nothing matches right now", "Episodes appear here as soon as they match. Tap the pencil to change the filter.")
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.episode.id }) { item ->
                val id = item.episode.id
                EpisodeSwipe(id, swipe, enabled = selected.isEmpty()) {
                    EpisodeRow(
                        e = item.episode,
                        selected = id in selected,
                        onClick = { if (selected.isNotEmpty()) selected = if (id in selected) selected - id else selected + id else onOpenEpisode(id) },
                        onLongClick = { selected = if (id in selected) selected - id else selected + id },
                        onPlay = { onPlay(id) },
                        showArtworkUrl = item.artworkUrl,
                        subtitle = item.podcastTitle,
                        badges = { AddedBadges(id, swipe) },
                    )
                }
            }
        }
    }
}

/** Shared top-bar actions for a manual playlist shown with the Up Next list. */
@Composable
fun ManualPlaylistActions(onPlayAll: () -> Unit, onSettings: () -> Unit, canPlay: Boolean) {
    IconButton(onClick = onPlayAll, enabled = canPlay) { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, "Add all to Up Next") }
    IconButton(onClick = onSettings) { Icon(Icons.Filled.Edit, "Playlist settings") }
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
}
