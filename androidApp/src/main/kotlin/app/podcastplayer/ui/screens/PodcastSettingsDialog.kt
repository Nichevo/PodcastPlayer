package app.podcastplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.ui.components.NumberField
import kotlin.math.roundToInt

/** Per-podcast overrides of the global download, speed and Up Next defaults, plus intro/outro trim. */
@Composable
fun PodcastSettingsDialog(
    podcast: PodcastEntity,
    global: AppSettings,
    /** Folder names already in use, offered as one-tap choices. */
    folders: List<String> = emptyList(),
    onSave: (PodcastEntity) -> Unit,
    onUnsubscribe: () -> Unit,
    /** Episodes of this podcast in Up Next; unsubscribing removes them, so the confirm step says so. */
    upNextCount: Int = 0,
    onDismiss: () -> Unit,
) {
    var p by remember { mutableStateOf(podcast) }
    var confirmUnsub by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings for this podcast") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SwitchRow("Notify me of new episodes", p.notifyNew) { p = p.copy(notifyNew = it) }
                SwitchRow("Download new episodes", p.autoDownload) { p = p.copy(autoDownload = it) }
                SwitchRow("Add new episodes to Up Next", p.autoAddToUpNext) { p = p.copy(autoAddToUpNext = it) }

                Text("Download over", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = p.networkOverride == null, onClick = { p = p.copy(networkOverride = null) }, label = { Text("Default") })
                    FilterChip(
                        selected = p.networkOverride == NetworkPolicy.WIFI_ONLY.name,
                        onClick = { p = p.copy(networkOverride = NetworkPolicy.WIFI_ONLY.name) },
                        label = { Text("Wi-Fi") },
                    )
                    FilterChip(
                        selected = p.networkOverride == NetworkPolicy.WIFI_AND_CELLULAR.name,
                        onClick = { p = p.copy(networkOverride = NetworkPolicy.WIFI_AND_CELLULAR.name) },
                        label = { Text("Any") },
                    )
                }

                val keep = p.keepLatest ?: global.download.keepLatestPerPodcast
                Text(
                    "Keep latest $keep downloaded" + if (p.keepLatest == null) " (default)" else "",
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(value = keep.toFloat(), onValueChange = { p = p.copy(keepLatest = it.roundToInt()) }, valueRange = 0f..10f, steps = 9)
                if (p.keepLatest != null) {
                    TextButton(onClick = { p = p.copy(keepLatest = null) }) { Text("Use default (${global.download.keepLatestPerPodcast})") }
                }

                val speed = p.speed ?: global.defaultSpeed
                Text("Speed ${Speed.label(speed)}" + if (p.speed == null) " (default)" else "", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = speed,
                    onValueChange = { p = p.copy(speed = Speed.normalize(it)) },
                    valueRange = Speed.MIN..Speed.MAX,
                )
                if (p.speed != null) TextButton(onClick = { p = p.copy(speed = null) }) { Text("Use default speed") }

                Text("Skip intro and outro (seconds)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Intro", p.trimIntroSec, Modifier.weight(1f)) { p = p.copy(trimIntroSec = it?.takeIf { s -> s > 0 }) }
                    NumberField("Outro", p.trimOutroSec, Modifier.weight(1f)) { p = p.copy(trimOutroSec = it?.takeIf { s -> s > 0 }) }
                }

                Text("Folder", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = p.folder ?: "",
                    onValueChange = { p = p.copy(folder = it.takeIf { f -> f.isNotBlank() }) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("None") },
                )
                if (folders.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = p.folder.isNullOrBlank(), onClick = { p = p.copy(folder = null) }, label = { Text("None") })
                        folders.forEach { f ->
                            FilterChip(selected = p.folder.equals(f, ignoreCase = true), onClick = { p = p.copy(folder = f) }, label = { Text(f) })
                        }
                    }
                }

                SwitchRow("Skip ads automatically", p.autoSkipAds) { p = p.copy(autoSkipAds = it) }
                Text(
                    "Skips ads found in this podcast's episodes, with an undo. Needs on-device transcription; otherwise ads are only marked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (p.autoAddToUpNext) {
                    NumberField("Remove auto-added episodes not started after … days", p.expireAfterDays, Modifier.fillMaxWidth()) {
                        p = p.copy(expireAfterDays = it?.takeIf { d -> d > 0 })
                    }
                }

                // One button: the first tap arms it, the second tap unsubscribes. (It used to reveal a
                // second button lower down, which sat below the fold of this scrolling dialog, so
                // "tap again" did nothing visible.)
                if (confirmUnsub && upNextCount > 0) {
                    Text(
                        "This also takes $upNextCount episode${if (upNextCount == 1) "" else "s"} out of Up Next.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                TextButton(onClick = { if (confirmUnsub) onUnsubscribe() else confirmUnsub = true }) {
                    Text(
                        if (confirmUnsub) "Tap again to unsubscribe and delete downloads" else "Unsubscribe",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(p.copy(folder = p.folder?.trim()?.takeIf(String::isNotEmpty))) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
