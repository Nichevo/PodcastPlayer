package app.podcastplayer.ui.screens

import app.podcastplayer.ui.components.ShelfDialog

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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.podcastplayer.BuildConfig
import app.podcastplayer.core.download.DownloadSettings
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.download.DownloadPause
import kotlinx.coroutines.delay
import app.podcastplayer.core.playback.RememberedVolume
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.core.stats.StatsText
import kotlin.math.roundToInt
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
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
    transcribedCount: Int = 0,
    transcribingNow: Boolean = false,
    installedModels: Set<String> = emptySet(),
    modelDownload: Pair<String, Float>? = null,
    onDownloadModel: (WhisperModel) -> Unit = {},
    onCancelModelDownload: () -> Unit = {},
    onDeleteModel: (WhisperModel) -> Unit = {},
    onStopTranscription: () -> Unit = {},
    onTranscriptionChanged: () -> Unit = {},
    onOpenClips: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onExportSettings: ((app.podcastplayer.data.ExportSettings) -> app.podcastplayer.data.ExportSettings) -> Unit = {},
    onPickExportFolder: (Uri) -> Unit = {},
    onConnectDropbox: (String) -> Unit = {},
    onFinishDropbox: (String) -> Unit = {},
    onExportNow: (Boolean) -> Unit = {},
    /** Pause automatic downloads until a time (epoch millis), or resume them with 0. */
    onPauseAutoDownloads: (Long) -> Unit = {},
    onEditSwipes: () -> Unit = {},
    rememberedVolumes: List<RememberedVolume> = emptyList(),
    onForgetVolume: (String) -> Unit = {},
    onForgetAllVolumes: () -> Unit = {},
    onShowCrashReport: () -> Unit = {},
) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri -> uri?.let(onExportOpml) }
    val d = settings.download

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section("Downloads")
            PauseAutoDownloads(d.autoPausedUntil, onPauseAutoDownloads)
            Spacer(Modifier.height(8.dp))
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
            // Dragging moves a local value; the setting is saved once, on release, so the thumb
            // doesn't fight the stored value while saves are in flight.
            var speedDraft by remember(settings.defaultSpeed) { mutableStateOf(settings.defaultSpeed) }
            Text("Default speed ${Speed.label(speedDraft)}", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = speedDraft,
                onValueChange = { v -> speedDraft = Speed.normalize(v) },
                onValueChangeFinished = { val v = speedDraft; onUpdate { it.copy(defaultSpeed = v) } },
                valueRange = Speed.MIN..Speed.MAX,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(1.0f, 1.5f, 2.0f, 2.5f).forEach { s ->
                    FilterChip(
                        selected = speedDraft == s,
                        onClick = { speedDraft = s; onUpdate { it.copy(defaultSpeed = s) } },
                        label = { Text(Speed.label(s)) },
                    )
                }
            }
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

            Section("Volume per device")
            DeviceVolumesSection(
                enabled = settings.rememberDeviceVolume,
                volumes = rememberedVolumes,
                onToggle = { v -> onUpdate { it.copy(rememberDeviceVolume = v) } },
                onForget = onForgetVolume,
                onForgetAll = onForgetAllVolumes,
            )

            Section("Transcripts and ads")
            SwitchRow("Get the publisher's transcript when an episode downloads", settings.fetchFeedTranscripts) { v ->
                onUpdate { it.copy(fetchFeedTranscripts = v) }
            }
            SwitchRow("Transcribe on the phone", settings.onDeviceTranscription) { v ->
                onUpdate { it.copy(onDeviceTranscription = v) }
                onTranscriptionChanged()
            }
            Text(
                "Free and private: Whisper runs on the phone, Up Next first, for downloaded episodes without a publisher transcript. " +
                    "Podcasts set to skip ads automatically are always transcribed on the phone, because inserted ads move the timings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow("Only while charging", settings.transcribeOnlyWhileCharging) { v ->
                onUpdate { it.copy(transcribeOnlyWhileCharging = v) }
                onTranscriptionChanged()
            }
            Text("Transcription model", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            WhisperModels.all.forEach { m ->
                val installed = m.id in installedModels
                val downloading = modelDownload?.takeIf { it.first == m.id }
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(
                        selected = settings.whisperModel == m.id,
                        onClick = { onUpdate { it.copy(whisperModel = m.id) }; onTranscriptionChanged() },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(m.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${Format.bytes(m.approxBytes)} · ${m.note}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        downloading != null -> TextButton(onClick = onCancelModelDownload) { Text("${(downloading.second * 100).toInt()}% · Cancel") }
                        installed -> TextButton(onClick = { onDeleteModel(m) }) { Text("Delete") }
                        else -> TextButton(onClick = { onDownloadModel(m) }) { Text("Download") }
                    }
                }
            }
            if (settings.onDeviceTranscription && settings.whisperModel !in installedModels) {
                Text(
                    "Download the chosen model (over Wi-Fi is best) to start transcribing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    "$transcribedCount episodes have transcripts" + if (transcribingNow) " · transcribing now" else "",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                if (transcribingNow) TextButton(onClick = onStopTranscription) { Text("Stop") }
            }
            SwitchRow("Mark ads", settings.detectAds) { v -> onUpdate { it.copy(detectAds = v) } }
            Text(
                "Ads are found in transcripts made on the phone and in chapters titled as ads. They show on the progress bar, " +
                    "and \"Skip ad\" jumps past them. To skip them without tapping, turn it on in a podcast's settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onOpenClips, modifier = Modifier.padding(top = 8.dp)) { Text("Your clips") }

            Section("Swipe actions")
            Text(
                "Swipe right: ${settings.swipeRight.label}. Swipe left: ${settings.swipeLeft.label}. " +
                    "Used on the New tab, podcast pages and smart playlists.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onEditSwipes, modifier = Modifier.padding(top = 8.dp)) { Text("Change swipe actions") }

            Section("Player buttons")
            Text(
                settings.playerShelf.joinToString(", ") { it.label }.ifEmpty { "None" } +
                    ". Swipe the player sideways for the transcript, chapters and show notes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var editShelf by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { editShelf = true }, modifier = Modifier.padding(top = 8.dp)) { Text("Change player buttons") }
            if (editShelf) {
                ShelfDialog(
                    current = settings.playerShelf,
                    onSave = { b -> onUpdate { it.copy(playerShelf = b) }; editShelf = false },
                    onDismiss = { editShelf = false },
                )
            }

            Section("Search")
            Text(
                "Search uses Apple's free podcast directory. Add a free Podcast Index key (podcastindex.org) to search that " +
                    "instead; Find a guest then also finds episodes where the publisher lists someone as a guest.",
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenStats) { Text("Listening stats") }
                OutlinedButton(onClick = { export.launch("podcastplayer-subscriptions.opml") }) { Text("Export OPML") }
            }
            Text(
                "$eventCount listening events recorded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            Section("Nightly export")
            ExportSection(
                s = settings.export,
                onChange = onExportSettings,
                onPickFolder = onPickExportFolder,
                onConnectDropbox = onConnectDropbox,
                onFinishDropbox = onFinishDropbox,
                onExportNow = onExportNow,
            )
            Section("Problems")
            OutlinedButton(onClick = onShowCrashReport) { Text("Crash report") }
            Text(
                "If the app closes by itself, the reason is saved here so it can be shared and fixed.",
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

/** Quick "stop downloading on this network" switch, e.g. for plane Wi-Fi. "Get now" still works. */
@Composable
private fun PauseAutoDownloads(pausedUntil: Long, onPause: (Long) -> Unit) {
    val context = LocalContext.current
    // Re-check now and then so a timed pause shows as ended without leaving the screen.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pausedUntil) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val paused = pausedUntil > now
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (paused) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pause automatic downloads", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (paused) "Paused ${DownloadPause.untilLabel(context, pausedUntil)}. \"Get now\" still downloads an episode."
                        else "For plane or hotel Wi-Fi: nothing downloads on its own, on any network, until you resume. \"Get now\" still works.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = paused,
                    onCheckedChange = { on -> onPause(if (on) DownloadSettings.PAUSED_UNTIL_TURNED_ON else 0L) },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                DownloadPause.durationsHours.forEach { h ->
                    AssistChip(
                        onClick = { onPause(System.currentTimeMillis() + h * 3_600_000L) },
                        label = { Text(if (paused) "${h} h from now" else "For $h h") },
                    )
                }
            }
            Text(
                "Also in Quick Settings: edit your tiles and add \"Pause downloads\". " +
                    "For a network you always want skipped, mark it as metered in Android's Wi-Fi settings; " +
                    "Wi-Fi-only downloads never use metered networks.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceVolumesSection(
    enabled: Boolean,
    volumes: List<RememberedVolume>,
    onToggle: (Boolean) -> Unit,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
) {
    SwitchRow("Remember volume for each device", enabled, onToggle)
    Text(
        "Your car, each pair of earbuds or headphones, wired headphones and the phone speaker each keep their own media volume. " +
            "It is put back when audio switches to that device or playback starts on it.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (volumes.isEmpty()) {
        Text(
            if (enabled) "No devices yet. Play something and set the volume; it's remembered for that device." else "Turned off.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        return
    }
    volumes.forEach { v ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Column(Modifier.weight(1f)) {
                Text(v.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${StatsText.output(v.kind)} · volume ${(v.fraction * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { onForget(v.key) }) { Text("Forget") }
        }
    }
    if (volumes.size > 1) {
        OutlinedButton(onClick = onForgetAll) { Text("Forget all devices") }
    }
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
