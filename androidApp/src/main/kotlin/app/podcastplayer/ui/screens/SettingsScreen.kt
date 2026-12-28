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
import app.podcastplayer.core.transcript.TranscribePlan
import app.podcastplayer.transcribe.TranscribeStatus
import kotlinx.coroutines.flow.Flow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.PodcastWithCounts
import app.podcastplayer.ui.components.Format
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.podcastplayer.data.ExportTargetKind
import kotlin.math.max

private const val GB = 1024L * 1024 * 1024

/** The sub-pages of Settings, in the order and groups the main list shows them. */
private enum class SettingsPage(val title: String, val group: String, val icon: ImageVector) {
    PLAYBACK("Playback", "Listening", Icons.Filled.PlayArrow),
    PLAYER("Player & gestures", "Listening", Icons.Filled.TouchApp),
    DEVICES("Devices", "Listening", Icons.Filled.Headphones),
    DOWNLOADS("Downloads & storage", "Episodes", Icons.Filled.Download),
    TRANSCRIPTS("Transcripts & ads", "Episodes", Icons.Filled.Subtitles),
    SEARCH("Search & discovery", "Episodes", Icons.Filled.Search),
    DATA("Stats, history & clips", "Your data", Icons.Filled.BarChart),
    BACKUP("Backup & export", "Your data", Icons.Filled.CloudUpload),
    HELP("Help & problems", "Your data", Icons.AutoMirrored.Filled.HelpOutline),
}

/** Every setting by name, so search can jump straight to the page that has it. */
private val SETTINGS_INDEX: List<Pair<String, SettingsPage>> = listOf(
    "Default speed" to SettingsPage.PLAYBACK,
    "Skip silence" to SettingsPage.PLAYBACK,
    "Rewind after a long pause" to SettingsPage.PLAYBACK,
    "Skip back / forward seconds" to SettingsPage.PLAYBACK,
    "Skip ad seconds" to SettingsPage.PLAYBACK,
    "Headset and car buttons" to SettingsPage.PLAYBACK,
    "Player buttons" to SettingsPage.PLAYER,
    "Swipe actions" to SettingsPage.PLAYER,
    "Volume per device" to SettingsPage.DEVICES,
    "Bluetooth, car, headphones" to SettingsPage.DEVICES,
    "Pause automatic downloads" to SettingsPage.DOWNLOADS,
    "Wi-Fi / cellular downloads" to SettingsPage.DOWNLOADS,
    "Only download while charging" to SettingsPage.DOWNLOADS,
    "Delete after playing" to SettingsPage.DOWNLOADS,
    "Keep favourites" to SettingsPage.DOWNLOADS,
    "Episodes to keep per podcast" to SettingsPage.DOWNLOADS,
    "Storage cap" to SettingsPage.DOWNLOADS,
    "Free space" to SettingsPage.DOWNLOADS,
    "Clean up now" to SettingsPage.DOWNLOADS,
    "Publisher transcripts" to SettingsPage.TRANSCRIPTS,
    "Transcribe on the phone (Whisper)" to SettingsPage.TRANSCRIPTS,
    "Transcription model" to SettingsPage.TRANSCRIPTS,
    "Mark ads" to SettingsPage.TRANSCRIPTS,
    "Skip ads automatically" to SettingsPage.TRANSCRIPTS,
    "Transcripts ready ahead" to SettingsPage.TRANSCRIPTS,
    "Podcast Index key" to SettingsPage.SEARCH,
    "Listening stats" to SettingsPage.DATA,
    "Listening history" to SettingsPage.DATA,
    "Clips" to SettingsPage.DATA,
    "Nightly export (folder or Dropbox)" to SettingsPage.BACKUP,
    "Dropbox sign-in" to SettingsPage.BACKUP,
    "Let the PC helper transcribe" to SettingsPage.BACKUP,
    "Sync with the PC player" to SettingsPage.BACKUP,
    "Back up episode audio (starred, clipped, Up Next)" to SettingsPage.BACKUP,
    "Back up all transcripts" to SettingsPage.BACKUP,
    "Export OPML (subscriptions)" to SettingsPage.BACKUP,
    "Crash report" to SettingsPage.HELP,
    "Version" to SettingsPage.HELP,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    downloadedBytes: Long,
    podcasts: List<PodcastWithCounts>,
    eventCount: Int,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    /** For the settings that say when to download, so what's already waiting goes by them too. */
    onUpdateDownloads: ((AppSettings) -> AppSettings) -> Unit,
    /** For the settings that say when and how to transcribe, likewise. */
    onUpdateTranscription: ((AppSettings) -> AppSettings) -> Unit,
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
    /** Live status of the transcription queue; collected only while the Transcripts page is open. */
    transcribeAhead: (() -> Flow<TranscribeStatus.Ahead>)? = null,
    onTurnOnTranscription: () -> Unit = {},
    onOpenClips: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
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
    onBack: () -> Unit = {},
) {
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } }
    BackHandler(enabled = page != null) { pageName = null }

    if (page == null) {
        SettingsHome(
            settings = settings,
            downloadedBytes = downloadedBytes,
            eventCount = eventCount,
            transcribedCount = transcribedCount,
            volumes = rememberedVolumes.size,
            onOpen = { pageName = it.name },
            onBack = onBack,
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(page.title) }, navigationIcon = { BackButton { pageName = null } })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            when (page) {
                SettingsPage.PLAYBACK -> PlaybackPage(settings, onUpdate)
                SettingsPage.PLAYER -> PlayerPage(settings, onUpdate, onEditSwipes)
                SettingsPage.DEVICES -> SettingsCard(null) {
                    Column(Inset) { DeviceVolumesSection(
                        enabled = settings.rememberDeviceVolume,
                        volumes = rememberedVolumes,
                        onToggle = { v -> onUpdate { it.copy(rememberDeviceVolume = v) } },
                        onForget = onForgetVolume,
                        onForgetAll = onForgetAllVolumes,
                    ) }
                }
                SettingsPage.DOWNLOADS -> DownloadsPage(settings, downloadedBytes, podcasts, onUpdate, onUpdateDownloads, onCleanUp, onPauseAutoDownloads)
                SettingsPage.TRANSCRIPTS -> TranscriptsPage(
                    settings, onUpdate, onUpdateTranscription, transcribedCount, transcribingNow, installedModels, modelDownload,
                    onDownloadModel, onCancelModelDownload, onDeleteModel, onStopTranscription,
                    transcribeAhead, onTurnOnTranscription,
                )
                SettingsPage.SEARCH -> SearchPage(settings, onUpdate)
                SettingsPage.DATA -> SettingsCard(null) {
                    NavRow("Listening stats", "Time of day, months, favourite shows over time", onOpenStats)
                    NavRow("Listening history", "Every episode you've played, day by day", onOpenHistory)
                    NavRow("Your clips", "Clips saved from the player", onOpenClips)
                    Hint("${"%,d".format(eventCount)} listening events recorded. Everything you play is kept on the phone.")
                }
                SettingsPage.BACKUP -> {
                    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri -> uri?.let(onExportOpml) }
                    SettingsCard("Nightly export") {
                        Column(Inset) { ExportSection(
                            s = settings.export,
                            onChange = onExportSettings,
                            onPickFolder = onPickExportFolder,
                            onConnectDropbox = onConnectDropbox,
                            onFinishDropbox = onFinishDropbox,
                            onExportNow = onExportNow,
                        ) }
                    }
                    SettingsCard("Subscriptions") {
                        NavRow("Export OPML", "A file other podcast apps can import") { export.launch("podcastplayer-subscriptions.opml") }
                    }
                }
                SettingsPage.HELP -> SettingsCard(null) {
                    NavRow("Crash report", "If the app closes by itself, the reason is saved here so it can be shared and fixed", onShowCrashReport)
                    Hint("PodcastPlayer ${BuildConfig.VERSION_NAME}")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsHome(
    settings: AppSettings,
    downloadedBytes: Long,
    eventCount: Int,
    transcribedCount: Int,
    volumes: Int,
    onOpen: (SettingsPage) -> Unit,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val d = settings.download
    val summaries = mapOf(
        SettingsPage.PLAYBACK to listOfNotNull(
            "${Speed.label(settings.defaultSpeed)} default",
            "skip ${settings.skipBackSeconds}s / ${settings.skipForwardSeconds}s",
            if (settings.skipSilence) "skip silence on" else null,
        ).joinToString(" · "),
        SettingsPage.PLAYER to "Player buttons, swipe actions",
        SettingsPage.DEVICES to when {
            !settings.rememberDeviceVolume -> "Volume per device off"
            volumes == 0 -> "Volume per device, no devices yet"
            else -> "Volume remembered for $volumes device" + if (volumes == 1) "" else "s"
        },
        SettingsPage.DOWNLOADS to listOf(
            when (d.network) {
                NetworkPolicy.WIFI_ONLY -> "Wi-Fi only"
                NetworkPolicy.WIFI_AND_CELLULAR -> "Wi-Fi + cellular"
                NetworkPolicy.NEVER -> "No auto-downloads"
            },
            "${Format.bytes(downloadedBytes)} of ${Format.bytes(d.storageCapBytes)} used",
        ).joinToString(" · "),
        SettingsPage.TRANSCRIPTS to listOfNotNull(
            if (settings.onDeviceTranscription) WhisperModels.byId(settings.whisperModel).label.substringBefore(" (") else "On-phone transcripts off",
            "$transcribedCount transcribed",
            if (settings.detectAds) "ads marked" else null,
        ).joinToString(" · "),
        SettingsPage.SEARCH to if (settings.podcastIndexKey.isNotBlank()) "Podcast Index" else "Apple directory (add a Podcast Index key)",
        SettingsPage.DATA to "${"%,d".format(eventCount)} events recorded",
        SettingsPage.BACKUP to when (settings.export.target) {
            ExportTargetKind.DROPBOX -> "Nightly to Dropbox"
            ExportTargetKind.FOLDER -> "Nightly to ${settings.export.folderName.ifBlank { "a folder" }}"
            else -> "Nightly export off"
        } + " · OPML",
        SettingsPage.HELP to "Crash report · version ${BuildConfig.VERSION_NAME}",
    )
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { BackButton(onBack) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search settings") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            val q = query.trim()
            if (q.isNotEmpty()) {
                val hits = SettingsPage.entries.filter { it.title.contains(q, ignoreCase = true) }.map { it.title to it } +
                    SETTINGS_INDEX.filter { (label, p) -> label.contains(q, ignoreCase = true) || p.title.contains(q, ignoreCase = true) }
                if (hits.isEmpty()) {
                    Hint("No setting matches \"$q\".", Modifier.padding(16.dp))
                } else {
                    SettingsCard(null) {
                        hits.distinct().forEach { (label, p) -> NavRow(label, p.title) { onOpen(p) } }
                    }
                }
                return@Column
            }
            SettingsPage.entries.groupBy { it.group }.forEach { (group, pages) ->
                SettingsCard(group) {
                    pages.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(p) }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) { Icon(p.icon, null, tint = MaterialTheme.colorScheme.primary) }
                            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                Text(p.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    summaries[p].orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }
}

/** A labelled, rounded group of settings. Rows inside bring their own padding. */
@Composable
private fun SettingsCard(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) {
        Text(
            title.uppercase(),
            Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    } else {
        Spacer(Modifier.height(8.dp))
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 6.dp),
        content = content,
    )
}

/** Padding for controls placed straight inside a [SettingsCard]. */
private val Inset = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)

@Composable
private fun Hint(text: String, modifier: Modifier = Inset) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun NavRow(title: String, detail: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun CardSwitch(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PlaybackPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsCard("Speed") {
        // Dragging moves a local value; the setting is saved once, on release, so the thumb
        // doesn't fight the stored value while saves are in flight.
        var speedDraft by remember(settings.defaultSpeed) { mutableStateOf(settings.defaultSpeed) }
        Column(Inset) {
            Text("Default speed ${Speed.label(speedDraft)}", style = MaterialTheme.typography.bodyLarge)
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
        }
        CardSwitch("Skip silence", settings.skipSilence) { v -> onUpdate { it.copy(skipSilence = v) } }
        CardSwitch("Rewind a little after a long pause", settings.rewindOnResume) { v -> onUpdate { it.copy(rewindOnResume = v) } }
    }
    SettingsCard("Skipping") {
        Column(Inset) {
            SecondsChooser("Skip back", settings.skipBackSeconds, listOf(5, 10, 15, 30)) { v -> onUpdate { it.copy(skipBackSeconds = v) } }
            SecondsChooser("Skip forward", settings.skipForwardSeconds, listOf(10, 15, 30, 45, 60)) { v -> onUpdate { it.copy(skipForwardSeconds = v) } }
            SecondsChooser("Skip ad", settings.adSkipSeconds, listOf(30, 60, 90)) { v -> onUpdate { it.copy(adSkipSeconds = v) } }
        }
        Hint("Headset and car next / previous buttons skip forward and back within the episode.")
    }
}

@Composable
private fun PlayerPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onEditSwipes: () -> Unit) {
    var editShelf by remember { mutableStateOf(false) }
    SettingsCard("Player buttons") {
        NavRow(
            "Change player buttons",
            settings.playerShelf.joinToString(", ") { it.label }.ifEmpty { "None" },
        ) { editShelf = true }
        Hint("Swipe the player sideways for the transcript, chapters and show notes.")
    }
    SettingsCard("Swipe actions") {
        NavRow("Change swipe actions", "Right: ${settings.swipeRight.label} · Left: ${settings.swipeLeft.label}", onEditSwipes)
        Hint("Used on the New tab, podcast pages and smart playlists.")
    }
    if (editShelf) {
        ShelfDialog(
            current = settings.playerShelf,
            onSave = { b -> onUpdate { it.copy(playerShelf = b) }; editShelf = false },
            onDismiss = { editShelf = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadsPage(
    settings: AppSettings,
    downloadedBytes: Long,
    podcasts: List<PodcastWithCounts>,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateRules: ((AppSettings) -> AppSettings) -> Unit,
    onCleanUp: () -> Unit,
    onPauseAutoDownloads: (Long) -> Unit,
) {
    val d = settings.download
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { PauseAutoDownloads(d.autoPausedUntil, onPauseAutoDownloads) }
    SettingsCard("When to download") {
        Column(Inset) {
            Text("New episodes over", style = MaterialTheme.typography.bodyLarge)
            val options = listOf(
                NetworkPolicy.WIFI_ONLY to "Wi-Fi only",
                NetworkPolicy.WIFI_AND_CELLULAR to "Wi-Fi + cellular",
                NetworkPolicy.NEVER to "Never",
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                options.forEachIndexed { i, (policy, label) ->
                    SegmentedButton(
                        selected = d.network == policy,
                        onClick = { onUpdateRules { it.copy(download = it.download.copy(network = policy)) } },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        label = { Text(label, maxLines = 1) },
                    )
                }
            }
        }
        Hint("\"Get now\" on any episode downloads it once on cellular, whatever this says.")
        CardSwitch("Only while charging", d.requireCharging) { v -> onUpdateRules { it.copy(download = it.download.copy(requireCharging = v)) } }
    }
    SettingsCard("What to keep") {
        CardSwitch("Delete episodes after playing", d.deleteAfterPlayed) { v -> onUpdate { it.copy(download = it.download.copy(deleteAfterPlayed = v)) } }
        CardSwitch("Never auto-delete favourites", d.keepFavourites) { v -> onUpdate { it.copy(download = it.download.copy(keepFavourites = v)) } }
        Column(Inset) {
            NumberSlider(
                d.keepLatestPerPodcast, 0..10, steps = 9,
                label = { "Keep the latest $it of each podcast" },
                detail = "plus everything in Up Next",
            ) { v -> onUpdateRules { it.copy(download = it.download.copy(keepLatestPerPodcast = v)) } }
        }
    }
    SettingsCard("Storage") {
        StorageBar(downloadedBytes, d.storageCapBytes, d.minFreeBytes, podcasts)
        Column(Inset) {
            NumberSlider((d.storageCapBytes / GB).toInt(), 1..256, label = { "Storage cap: $it GB" }) { v ->
                onUpdate { it.copy(download = it.download.copy(storageCapBytes = v * GB)) }
            }
            NumberSlider((d.minFreeBytes / GB).toInt(), 0..32, label = { "Always leave $it GB free on the phone" }) { v ->
                onUpdate { it.copy(download = it.download.copy(minFreeBytes = v * GB)) }
            }
        }
        Text(
            "Clean up now",
            Modifier.fillMaxWidth().clickable(onClick = onCleanUp).padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** A whole number picked with a slider. It's saved once, on release, so the thumb doesn't fight saves in flight. */
@Composable
private fun NumberSlider(value: Int, range: IntRange, steps: Int = 0, label: (Int) -> String, detail: String? = null, onChange: (Int) -> Unit) {
    var draft by remember(value) { mutableStateOf(value.toFloat()) }
    Text(label(draft.roundToInt()), style = MaterialTheme.typography.bodyLarge)
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(
        value = draft,
        onValueChange = { draft = it },
        onValueChangeFinished = { onChange(draft.roundToInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = steps,
    )
}

/** Used space as one bar split by podcast (the biggest few, then everything else). */
@Composable
private fun StorageBar(used: Long, cap: Long, minFree: Long, podcasts: List<PodcastWithCounts>) {
    val colors = seriesColors()
    val rest = MaterialTheme.colorScheme.outline
    val byPodcast = podcasts.filter { it.downloadedBytes > 0 }.sortedByDescending { it.downloadedBytes }
    val top = byPodcast.take(4)
    val others = byPodcast.drop(4).sumOf { it.downloadedBytes }
    val total = max(cap, used).coerceAtLeast(1)
    Column(Inset) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${Format.bytes(used)} of ${Format.bytes(cap)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text("leave ${minFree / GB} GB free", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).height(10.dp).clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val parts = top.mapIndexed { i, p -> p.downloadedBytes to colors[i % colors.size] } + listOfNotNull(others.takeIf { it > 0 }?.let { it to rest })
            parts.forEach { (bytes, color) ->
                val f = bytes.toFloat() / total
                if (f > 0.002f) Box(Modifier.weight(f).fillMaxSize().background(color))
            }
            val free = 1f - parts.sumOf { it.first }.toFloat() / total
            if (free > 0.002f) Spacer(Modifier.weight(free))
        }
        if (top.isNotEmpty()) {
            top.forEachIndexed { i, p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i % colors.size]))
                    Text(p.podcast.title, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Format.bytes(p.downloadedBytes), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (others > 0) {
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(rest))
                    Text("${byPodcast.size - top.size} others", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    Text(Format.bytes(others), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun TranscriptsPage(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateTranscription: ((AppSettings) -> AppSettings) -> Unit,
    transcribedCount: Int,
    transcribingNow: Boolean,
    installedModels: Set<String>,
    modelDownload: Pair<String, Float>?,
    onDownloadModel: (WhisperModel) -> Unit,
    onCancelModelDownload: () -> Unit,
    onDeleteModel: (WhisperModel) -> Unit,
    onStopTranscription: () -> Unit,
    transcribeAhead: (() -> Flow<TranscribeStatus.Ahead>)?,
    onTurnOnTranscription: () -> Unit,
) {
    if (transcribeAhead != null) {
        val ahead by remember(transcribeAhead) { transcribeAhead() }.collectAsStateWithLifecycle(null)
        AheadCard(ahead, transcribingNow, onStopTranscription, onTurnOnTranscription)
    }
    SettingsCard("Transcripts") {
        CardSwitch("Get the publisher's transcript", settings.fetchFeedTranscripts, "When an episode downloads") { v ->
            onUpdate { it.copy(fetchFeedTranscripts = v) }
        }
        CardSwitch("Transcribe on the phone", settings.onDeviceTranscription) { v ->
            onUpdateTranscription { it.copy(onDeviceTranscription = v) }
        }
        Hint(
            "Free and private: Whisper runs on the phone so episodes are ready before you reach them. Up Next goes first, " +
                "then new episodes of the shows you usually play. Shows you rarely play are skipped (tap Transcribe on an episode " +
                "to do one by hand). Progress is saved as it goes, so unplugging only pauses it."
        )
        CardSwitch("Only while charging", settings.transcribeOnlyWhileCharging) { v ->
            onUpdateTranscription { it.copy(transcribeOnlyWhileCharging = v) }
        }
        Hint("$transcribedCount episodes have transcripts")
    }
    SettingsCard("Transcription model") {
        WhisperModels.all.forEach { m ->
            val installed = m.id in installedModels
            val downloading = modelDownload?.takeIf { it.first == m.id }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = settings.whisperModel == m.id,
                    onClick = { onUpdateTranscription { it.copy(whisperModel = m.id) } },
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
                Inset,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    SettingsCard("Ads") {
        CardSwitch("Mark ads", settings.detectAds) { v -> onUpdateTranscription { it.copy(detectAds = v) } }
        CardSwitch(
            "Skip ads automatically",
            settings.skipAdsEverywhere,
            "In every podcast. Off: tap \"Skip ad\" when it lights up. Each podcast can also turn this on by itself.",
        ) { v -> onUpdate { it.copy(skipAdsEverywhere = v) } }
        Hint(
            "Ads are inserted into each download, so they can only be found in a transcript made on the phone from that file " +
                "(publisher transcripts don't have them, or have them at different times). With this on, Up Next and your usual " +
                "shows are transcribed on the phone even when the publisher has a transcript. Chapters the publisher titles as ads " +
                "are marked too. Found ads show on the progress bar."
        )
    }
}

@Composable
private fun SearchPage(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsCard("Podcast directory") {
        Hint(
            "Search uses Apple's free podcast directory. Add a free Podcast Index key (podcastindex.org) to search that " +
                "instead; Find a guest then also finds episodes where the publisher lists someone as a guest."
        )
        // Not tied to the saved values: they lag behind the typing, and would take letters back.
        var key by remember { mutableStateOf(settings.podcastIndexKey) }
        var secret by remember { mutableStateOf(settings.podcastIndexSecret) }
        Column(Inset, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(key, { key = it; onUpdate { s -> s.copy(podcastIndexKey = it) } }, label = { Text("Podcast Index API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                secret, { secret = it; onUpdate { s -> s.copy(podcastIndexSecret = it) } },
                label = { Text("Podcast Index API secret") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
        }
    }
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

/** "Ready before you get there": the next episodes you'll hear, and whether each has a transcript and was checked for ads. */
@Composable
private fun AheadCard(
    ahead: TranscribeStatus.Ahead?,
    transcribingNow: Boolean,
    onStop: () -> Unit,
    onTurnOn: () -> Unit,
) {
    SettingsCard("Ready before you get there") {
        if (ahead == null) {
            Hint("Checking…")
            return@SettingsCard
        }
        Row(Inset, verticalAlignment = Alignment.CenterVertically) {
            Text(ahead.summary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (transcribingNow) TextButton(onClick = onStop) { Text("Stop") }
        }
        ahead.blocker?.let { b ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(b, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
                if (ahead.off) TextButton(onClick = onTurnOn) { Text("Turn on") }
            }
        }
        if (ahead.limitedInBackground) {
            val context = LocalContext.current
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Android is limiting transcription while the app is closed (battery optimisation). Allow unrestricted battery use so it can run at full speed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + context.packageName),
                            )
                        )
                    }
                }) { Text("Allow") }
            }
        }
        ahead.speed?.let { sp ->
            val x = sp.timesRealTime
            val minutes = (60f / x).coerceAtLeast(1f).roundToInt()
            val pace = if (x >= 1.5f) "about ${x.roundToInt()}× faster than real time" else if (x >= 0.95f) "about real time" else "slower than real time"
            Hint(
                "Lately this phone transcribes $pace: an hour-long episode takes about " +
                    (if (minutes >= 120) "${minutes / 60} hours" else "$minutes min") +
                    " (${WhisperModels.byId(sp.model).label.substringBefore(" (")} model, ${sp.threads} threads on ${sp.cores} cores)." +
                    (ahead.fasterModel?.let { " The $it model below is about twice as fast." } ?: "")
            )
        }
        var lastTier: TranscribePlan.Tier? = null
        ahead.rows.forEach { r ->
            if (r.tier != lastTier) {
                lastTier = r.tier
                Text(
                    if (r.tier == TranscribePlan.Tier.UP_NEXT) "Up Next" else "Your usual shows",
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                val dot = when (r.state) {
                    TranscribeStatus.RowState.READY -> MaterialTheme.colorScheme.primary
                    TranscribeStatus.RowState.WORKING -> MaterialTheme.colorScheme.tertiary
                    TranscribeStatus.RowState.PUBLISHER -> MaterialTheme.colorScheme.secondary
                    TranscribeStatus.RowState.FAILED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(r.podcastTitle, r.detail).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
