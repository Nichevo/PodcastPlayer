package app.podcastplayer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.ClipEntity
import app.podcastplayer.data.TranscriptHit
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.Format
import kotlinx.coroutines.delay

/** Search every transcript at once. Tap a hit to play from that moment. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptSearchScreen(
    hits: List<TranscriptHit>,
    transcribedCount: Int,
    onSearch: (String) -> Unit,
    onBack: () -> Unit,
    onPlayFrom: (episodeId: Long, positionMs: Long) -> Unit,
    onOpenTranscript: (episodeId: Long, positionMs: Long) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(query) {
        delay(250)
        onSearch(query)
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Search transcripts") },
            navigationIcon = { BackButton(onBack) },
        )
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text("Words or \"a phrase\"") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus),
        )
        Text(
            if (query.isBlank()) "Searches $transcribedCount transcribed episodes." else "${hits.size}${if (hits.size >= 300) "+" else ""} matches",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(hits, key = { it.segmentId }) { h ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPlayFrom(h.episodeId, h.startMs) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Artwork(h.artworkUrl, 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${h.podcastTitle} · ${Durations.clock(h.startMs / 1000)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(h.episodeTitle, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(highlighted(h.text, query), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onOpenTranscript(h.episodeId, h.startMs) }) {
                        Icon(Icons.AutoMirrored.Filled.Notes, "Open transcript here")
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

/** Every saved clip, newest first: play, share with its text, add a note, export all. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipsScreen(
    clips: List<ClipEntity>,
    onBack: (() -> Unit)?,
    title: String = "Clips",
    onPlay: (ClipEntity) -> Unit,
    onShare: (ClipEntity) -> Unit,
    onNote: (ClipEntity, String) -> Unit,
    onDelete: (ClipEntity) -> Unit,
    onExport: ((Uri) -> Unit)?,
) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { onExport?.invoke(it) } }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { if (onBack != null) BackButton(onBack) },
            actions = {
                if (onExport != null && clips.isNotEmpty()) {
                    IconButton(onClick = { export.launch("podcastplayer-clips.zip") }) { Icon(Icons.Filled.FileDownload, "Export all clips") }
                }
            },
        )
        if (clips.isEmpty()) {
            EmptyState(
                "No clips yet",
                "In the player, tap Clip at the start and again at the end, or tap \"Last 30s\". In a transcript, long-press a line and tap more lines to choose the words.",
            )
            return
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(clips, key = { it.id }) { c -> ClipCard(c, onPlay, onShare, onNote, onDelete) }
        }
    }
}

/** One clip with its buttons. It asks for the note, and before deleting, by itself. */
@Composable
fun ClipCard(
    c: ClipEntity,
    onPlay: (ClipEntity) -> Unit,
    onShare: (ClipEntity) -> Unit,
    onNote: (ClipEntity, String) -> Unit,
    onDelete: (ClipEntity) -> Unit,
) {
    var editing by remember(c.id) { mutableStateOf(false) }
    var confirmDelete by remember(c.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(c.artworkUrl, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.podcastTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    Text(c.episodeTitle, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                ClipExport.range(c.startMs, c.endMs) + " · " + Format.relativeDate(c.createdAt) +
                    if (c.audioPath == null) " · text only" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (c.text.isNotBlank()) Text("“${c.text}”", style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            c.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
            Row {
                IconButton(onClick = { onPlay(c) }) { Icon(Icons.Filled.PlayArrow, "Play from here") }
                IconButton(onClick = { onShare(c) }) { Icon(Icons.Filled.Share, "Share") }
                IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, "Note") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        }
    }
    if (editing) {
        var note by remember { mutableStateOf(c.note ?: "") }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Note") },
            text = { OutlinedTextField(note, { note = it }, minLines = 3, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { onNote(c, note); editing = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this clip?") },
            text = { Text("Its audio and text will be removed from the phone.") },
            confirmButton = { TextButton(onClick = { onDelete(c); confirmDelete = false }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
