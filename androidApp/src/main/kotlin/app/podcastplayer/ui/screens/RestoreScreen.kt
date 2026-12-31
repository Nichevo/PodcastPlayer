package app.podcastplayer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.export.Backups
import app.podcastplayer.core.export.RestoreParts
import app.podcastplayer.ui.RestoreState
import app.podcastplayer.ui.components.Format
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

private fun whenMade(at: Long): String {
    val day = Format.relativeDate(at)
    return (if (day == "Today" || day == "Yesterday") day.lowercase() else day) + ", " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
}

/** Brings back what a backup has: on a new phone, or when something went wrong. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreScreen(
    s: RestoreState,
    /** This phone's own mark in the names of its backups. */
    phone: String,
    onParts: (RestoreParts) -> Unit,
    onPick: (String) -> Unit,
    onFile: (Uri) -> Unit,
    onRestore: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onFile) }
    var choosing by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Restore") }, navigationIcon = { BackButton(onBack) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            val b = s.backup
            if (b == null) {
                Text(
                    when {
                        s.loading -> "Looking for backups"
                        s.problem != null -> s.problem
                        !s.connected -> "The backups are where the nightly export goes. Connect the same Dropbox, or choose the same folder, under Backup & export. Or open a backup file."
                        else -> "There's no backup yet. One is made every night with the nightly export."
                    },
                    color = if (s.problem != null && !s.loading) MaterialTheme.colorScheme.error else muted,
                )
                if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                else Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!s.connected) Button(onOpenBackupSettings) { Text("Backup & export") }
                    TextButton({ file.launch(arrayOf("*/*")) }) { Text("Open a file") }
                }
            } else {
                Text("Backup from ${whenMade(b.createdAt)}" + if (s.path != null && Backups.phone(s.path) != phone) ", from another phone" else "", color = muted)
                Text("${b.subscribed} podcasts, ${b.upNext.size} in Up Next, ${b.clips.size} clips", style = MaterialTheme.typography.bodySmall, color = muted)
                val p = s.parts
                Part("Podcasts and folders", "Your shows and their settings", p.podcasts) { onParts(p.copy(podcasts = it)) }
                Part("Up Next and playlists", "In the same order, with the auto-add rules", p.lists) { onParts(p.copy(lists = it)) }
                Part("Played, stars and clips", "Places in episodes too", p.episodes) { onParts(p.copy(episodes = it)) }
                Part("Stats", "Your listening so far", p.stats) { onParts(p.copy(stats = it)) }
                Part("Settings", "Speeds, swipes, volumes. They replace the ones here.", p.settings) { onParts(p.copy(settings = it)) }
                Card(Modifier.fillMaxWidth().padding(vertical = 14.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(s.done ?: "Adds what is missing. Nothing on this phone is removed. Downloads come back over Wi-Fi.", style = MaterialTheme.typography.bodyMedium)
                        if (s.done != null) Text("The rest of each show's episodes and the downloads follow by themselves.", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                s.problem?.let { Text(it, Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.done == null) Button(onRestore, enabled = !s.loading && p.any) { Text(if (s.restoring) "Restoring" else "Restore") } else Button(onBack) { Text("Done") }
                    TextButton({ choosing = true }, enabled = !s.loading) { Text("Another backup") }
                }
                if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                Text("Music, audiobooks and transcripts come from your PC again, not from here. Dropbox and the Podcast Index key have to be set by hand.", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Another backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (path in s.paths.orEmpty()) {
                    val day = Backups.day(path)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
                    Column(Modifier.fillMaxWidth().clickable { choosing = false; onPick(path) }.padding(vertical = 10.dp)) {
                        Text(Format.relativeDate(day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()), color = if (path == s.path) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(if (Backups.phone(path) == phone) "This phone" else "Another phone", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton({ choosing = false; file.launch(arrayOf("*/*")) }) { Text("Open a file") } },
        dismissButton = { TextButton({ choosing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Part(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null)
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider()
}
