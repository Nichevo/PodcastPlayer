package app.podcastplayer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.podcastplayer.BuildConfig
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.PodcastWithCounts
import app.podcastplayer.ui.components.Format

private const val GB = 1024L * 1024 * 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    downloadedBytes: Long,
    podcasts: List<PodcastWithCounts>,
    eventCount: Int,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onCleanUp: () -> Unit,
    onExportOpml: (Uri) -> Unit,
) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri -> uri?.let(onExportOpml) }
    val d = settings.download

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section("Downloads")
            Text("Download new episodes over", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    NetworkPolicy.WIFI_ONLY to "Wi-Fi only",
                    NetworkPolicy.WIFI_AND_CELLULAR to "Wi-Fi + cellular",
                    NetworkPolicy.NEVER to "Never",
                ).forEach { (policy, label) ->
                    FilterChip(
                        selected = d.network == policy,
                        onClick = { onUpdate { it.copy(download = it.download.copy(network = policy)) } },
                        label = { Text(label) },
                    )
                }
            }
            Text(
                "\"Get now\" on any episode downloads it once on cellular, whatever this says.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow("Only while charging", d.requireCharging) { v -> onUpdate { it.copy(download = it.download.copy(requireCharging = v)) } }
            SwitchRow("Delete episodes after playing", d.deleteAfterPlayed) { v -> onUpdate { it.copy(download = it.download.copy(deleteAfterPlayed = v)) } }
            SwitchRow("Never auto-delete favourites", d.keepFavourites) { v -> onUpdate { it.copy(download = it.download.copy(keepFavourites = v)) } }

            Text("Keep the latest ${d.keepLatestPerPodcast} episodes of each podcast, plus everything in Up Next", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = d.keepLatestPerPodcast.toFloat(),
                onValueChange = { v -> onUpdate { it.copy(download = it.download.copy(keepLatestPerPodcast = v.toInt())) } },
                valueRange = 0f..10f,
                steps = 9,
            )

            Section("Storage")
            Text(
                "Using ${Format.bytes(downloadedBytes)} of ${Format.bytes(d.storageCapBytes)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text("Storage cap: ${d.storageCapBytes / GB} GB", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = (d.storageCapBytes / GB).toFloat(),
                onValueChange = { v -> onUpdate { it.copy(download = it.download.copy(storageCapBytes = v.toLong().coerceAtLeast(1) * GB)) } },
                valueRange = 1f..256f,
            )
            Text("Always leave ${d.minFreeBytes / GB} GB free on the phone", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = (d.minFreeBytes / GB).toFloat(),
                onValueChange = { v -> onUpdate { it.copy(download = it.download.copy(minFreeBytes = v.toLong() * GB)) } },
                valueRange = 0f..32f,
            )
            OutlinedButton(onClick = onCleanUp) { Text("Clean up now") }
            Spacer(Modifier.height(8.dp))
            podcasts.filter { it.downloadedBytes > 0 }.sortedByDescending { it.downloadedBytes }.take(15).forEach {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(it.podcast.title, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(Format.bytes(it.downloadedBytes), style = MaterialTheme.typography.bodySmall)
                }
            }

            Section("Playback")
            Text("Default speed ${Speed.label(settings.defaultSpeed)}", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = settings.defaultSpeed,
                onValueChange = { v -> onUpdate { it.copy(defaultSpeed = Speed.normalize(v)) } },
                valueRange = Speed.MIN..Speed.MAX,
            )
            SwitchRow("Skip silence", settings.skipSilence) { v -> onUpdate { it.copy(skipSilence = v) } }
            SwitchRow("Rewind a little after a long pause", settings.rewindOnResume) { v -> onUpdate { it.copy(rewindOnResume = v) } }
            SecondsChooser("Skip back", settings.skipBackSeconds, listOf(5, 10, 15, 30)) { v -> onUpdate { it.copy(skipBackSeconds = v) } }
            SecondsChooser("Skip forward", settings.skipForwardSeconds, listOf(10, 15, 30, 45, 60)) { v -> onUpdate { it.copy(skipForwardSeconds = v) } }
            SecondsChooser("Skip ad", settings.adSkipSeconds, listOf(30, 60, 90)) { v -> onUpdate { it.copy(adSkipSeconds = v) } }
            Text(
                "Headset and car next / previous buttons skip forward and back within the episode.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Section("Search")
            Text(
                "Search uses Apple's free podcast directory. Add a free Podcast Index key (podcastindex.org) to search that instead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var key by remember(settings.podcastIndexKey) { mutableStateOf(settings.podcastIndexKey) }
            var secret by remember(settings.podcastIndexSecret) { mutableStateOf(settings.podcastIndexSecret) }
            OutlinedTextField(key, { key = it; onUpdate { s -> s.copy(podcastIndexKey = it) } }, label = { Text("Podcast Index API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                secret, { secret = it; onUpdate { s -> s.copy(podcastIndexSecret = it) } },
                label = { Text("Podcast Index API secret") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )

            Section("Your data")
            OutlinedButton(onClick = { export.launch("podcastplayer-subscriptions.opml") }) { Text("Export subscriptions (OPML)") }
            Text(
                "$eventCount listening events recorded for future statistics.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text("PodcastPlayer ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(20.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
}

@Composable
private fun SecondsChooser(label: String, value: Int, options: List<Int>, onChange: (Int) -> Unit) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { s -> FilterChip(selected = value == s, onClick = { onChange(s) }, label = { Text("${s}s") }) }
        }
    }
}
