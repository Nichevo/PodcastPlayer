package app.podcastplayer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.core.export.AudioBackupMode
import app.podcastplayer.data.ExportTargetKind
import app.podcastplayer.export.PcHelper
import app.podcastplayer.ui.components.Format

/** Settings for the nightly export: where it goes, what's in it, and how the last one went. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportSection(
    s: ExportSettings,
    onChange: ((ExportSettings) -> ExportSettings) -> Unit,
    onPickFolder: (Uri) -> Unit,
    onConnectDropbox: (appKey: String) -> Unit,
    onFinishDropbox: (code: String) -> Unit,
    onExportNow: (everything: Boolean) -> Unit,
) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(onPickFolder) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Text(
        "Every night, the app writes a page for each episode you've listened to (show notes, your clips and the transcript), " +
            "every transcript as plain text, your stats as spreadsheets, a yearly recap and your library as open data. Only changed files are sent.",
        style = MaterialTheme.typography.bodySmall,
        color = muted,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
        listOf(ExportTargetKind.OFF to "Off", ExportTargetKind.FOLDER to "Folder", ExportTargetKind.DROPBOX to "Dropbox").forEach { (k, label) ->
            FilterChip(selected = s.target == k, onClick = { onChange { it.copy(target = k) } }, label = { Text(label) })
        }
    }

    when (s.target) {
        ExportTargetKind.FOLDER -> {
            Text(
                if (s.folderUri.isBlank()) "No folder chosen yet." else "Exporting to ${s.folderName.ifBlank { "the chosen folder" }}.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Pick a folder on the phone, or one offered by a sync or cloud app, to read the export on a computer.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            OutlinedButton(onClick = { pick.launch(null) }) { Text(if (s.folderUri.isBlank()) "Choose folder" else "Change folder") }
        }
        ExportTargetKind.DROPBOX -> DropboxSetup(s, onChange, onConnectDropbox, onFinishDropbox)
        else -> {}
    }

    if (s.target != ExportTargetKind.OFF) {
        SwitchRow("Back up all transcripts", s.includeTranscripts) { v -> onChange { it.copy(includeTranscripts = v) } }
        Text(
            if (s.includeTranscripts) {
                "Every transcript the app makes or fetches goes to the transcripts folder as a plain-text file, " +
                    "ready for other apps. They stay there even after an episode or podcast is removed."
            } else {
                "Transcripts aren't sent. Ones already backed up stay where they are."
            },
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Text("Episode audio", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                AudioBackupMode.OFF to "Off",
                AudioBackupMode.KEPT to "Starred & clipped",
                AudioBackupMode.KEPT_AND_UP_NEXT to "+ Up Next",
            ).forEach { (m, label) ->
                FilterChip(
                    selected = AudioBackupMode.parse(s.audio) == m,
                    onClick = { onChange { it.copy(audio = m.name) } },
                    label = { Text(label) },
                )
            }
        }
        Text(
            when (AudioBackupMode.parse(s.audio)) {
                AudioBackupMode.OFF -> "No audio is copied."
                AudioBackupMode.KEPT -> "Copies the audio of starred episodes and episodes with clips to the audio folder, on Wi-Fi, and keeps it there."
                AudioBackupMode.KEPT_AND_UP_NEXT -> "Also copies everything in Up Next, on Wi-Fi. Up Next audio is removed a week after the episode leaves Up Next; starred and clipped audio stays."
            } + if (AudioBackupMode.parse(s.audio) != AudioBackupMode.OFF) " Episodes are large (often 50 to 100 MB each), so keep an eye on your Dropbox space." else "",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        if (s.lastAudioAt > 0 && AudioBackupMode.parse(s.audio) != AudioBackupMode.OFF) {
            Text(
                "${Format.relativeDate(s.lastAudioAt)} ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.lastAudioAt))}: ${s.lastAudioMessage}",
                style = MaterialTheme.typography.bodySmall,
                color = if (s.lastAudioMessage.contains("failed")) MaterialTheme.colorScheme.error else muted,
            )
        }
        if (s.target == ExportTargetKind.DROPBOX) {
            SwitchRow("Nightly upload on Wi-Fi only", s.wifiOnly) { v -> onChange { it.copy(wifiOnly = v) } }
            if (s.dropboxConnected) PcHelperRow(s, onChange)
            if (s.dropboxConnected) PcSyncRow(s, onChange)
        }
        if (s.lastExportAt > 0) {
            Text(
                "${Format.relativeDate(s.lastExportAt)} ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.lastExportAt))}: ${s.lastExportMessage}",
                style = MaterialTheme.typography.bodySmall,
                color = if (s.lastExportMessage.startsWith("Export failed")) MaterialTheme.colorScheme.error else muted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onExportNow(false) }, enabled = s.ready) { Text("Export now") }
            TextButton(onClick = { onExportNow(true) }, enabled = s.ready) { Text("Rewrite everything") }
        }
    }
}

/** The PC helper: transcribes on a computer's graphics card and sends the transcripts back. */
@Composable
private fun PcSyncRow(s: ExportSettings, onChange: ((ExportSettings) -> ExportSettings) -> Unit) {
    val context = LocalContext.current
    val last by app.podcastplayer.export.PhoneSync.lastSync.collectAsState(app.podcastplayer.export.PhoneSync.lastSyncAt(context))
    SwitchRow("Sync with the PC player", s.pcSync) { v -> onChange { it.copy(pcSync = v) } }
    Text(
        if (!s.pcSync) "Share Up Next, where you're up to and what you've played with PodcastPlayer on your PC. Listening there counts in your stats."
        else if (last == 0L) "Waiting for the first sync."
        else "Last synced ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(last))}. Syncs within seconds while the app is open, when you pause, and every half hour.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PcHelperRow(s: ExportSettings, onChange: ((ExportSettings) -> ExportSettings) -> Unit) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val status by PcHelper.status.collectAsState(PcHelper.lastStatus(context))
    SwitchRow("Let the PC helper transcribe", s.pcHelper) { v ->
        onChange { it.copy(pcHelper = v) }
    }
    val now = System.currentTimeMillis()
    val st = status
    Text(
        when {
            !s.pcHelper -> "With the PodcastPlayer helper running on a PC with a graphics card, Up Next and your usual shows are transcribed there in minutes. The phone carries on by itself whenever the PC is off."
            st == null -> "Waiting to hear from the PC. Start the helper on the PC and connect it to the same Dropbox app."
            !st.online(now) -> "PC last seen ${Format.relativeDate(st.ts)} ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(st.ts))}. The phone is transcribing by itself until it's back."
            st.paused -> "PC paused by ${st.pausedBy ?: "another program"}" +
                (st.pausedUntil?.let { " until " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "") +
                ". The phone carries on by itself meanwhile."
            st.problem != null -> "PC helper problem: ${st.problem}"
            st.working != null -> "PC is transcribing ${st.workingTitle ?: "an episode"} (${(st.workingProgress * 100).toInt()}%)" +
                (if (st.queued > 1) ", ${st.queued - 1} more waiting" else "") + "."
            else -> "PC is online and caught up" + (st.timesRealTime?.let { ", about ${it.toInt()}x real time" } ?: "") + "."
        } + (if (s.pcHelper && st?.online(now) == true && st.llmModel != null) " Ads, chapters and summaries by ${st.llmModel}." else ""),
        style = MaterialTheme.typography.bodySmall,
        color = if (s.pcHelper && st?.problem != null) MaterialTheme.colorScheme.error else muted,
    )
}

@Composable
private fun DropboxSetup(
    s: ExportSettings,
    onChange: ((ExportSettings) -> ExportSettings) -> Unit,
    onConnect: (String) -> Unit,
    onFinish: (String) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (s.dropboxConnected) {
        Text("Connected. Files go to Apps › (your app's name) in Dropbox.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        TextButton(onClick = { onChange { it.copy(dropboxRefreshToken = "", dropboxVerifier = "") } }) { Text("Disconnect Dropbox") }
        return
    }
    var key by remember(s.dropboxAppKey) { mutableStateOf(s.dropboxAppKey) }
    var code by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(
            "One-time setup: at dropbox.com/developers/apps, create an app with \"App folder\" access, tick files.content.write " +
                "and files.content.read under Permissions, and paste its App key here.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        OutlinedTextField(key, { key = it }, label = { Text("Dropbox app key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onConnect(key.trim()) }, enabled = key.isNotBlank(), modifier = Modifier.padding(top = 4.dp)) { Text("Connect Dropbox") }
        if (s.dropboxVerifier.isNotBlank()) {
            Text(
                "Allow access in the browser, then copy the code Dropbox shows and paste it here.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                modifier = Modifier.padding(top = 8.dp),
            )
            OutlinedTextField(code, { code = it }, label = { Text("Code from Dropbox") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { onFinish(code.trim()) }, enabled = code.isNotBlank(), modifier = Modifier.padding(top = 4.dp)) { Text("Finish") }
        }
    }
}
