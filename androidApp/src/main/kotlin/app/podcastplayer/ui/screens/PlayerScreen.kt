package app.podcastplayer.ui.screens

import app.podcastplayer.ui.components.StarRow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.AdSegmentEntity
import app.podcastplayer.playback.Commands
import app.podcastplayer.playback.PlayerUiState
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.core.audio.SpeechEffects
import app.podcastplayer.core.audio.VolumeBoost
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.Tune
import app.podcastplayer.core.playback.PlayerShelf
import app.podcastplayer.core.playback.ShelfButton
import app.podcastplayer.ui.components.ShelfDialog
import app.podcastplayer.ui.components.SkipIcon
import app.podcastplayer.ui.components.icon

/**
 * Full player, laid out for one-handed use on a narrow cover screen:
 * the big controls sit in the lower half, within thumb reach.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    adSkipSeconds: Int,
    skipBackSeconds: Int,
    skipForwardSeconds: Int,
    onClose: (() -> Unit)?,
    onPlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onSkipAd: () -> Unit,
    onNextEpisode: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onSaveSpeedForPodcast: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    ads: List<AdSegmentEntity> = emptyList(),
    /** The transcript line being spoken, if there is a transcript. */
    currentLine: String? = null,
    /** Start of a clip being marked in this episode, or null. */
    clipStartMs: Long? = null,
    onUndoAdSkip: () -> Unit = {},
    onOpenTranscript: (Long) -> Unit = {},
    onToggleClip: () -> Unit = {},
    onClipLast: (Int) -> Unit = {},
    onCancelClip: () -> Unit = {},
    effects: SpeechEffects = SpeechEffects(),
    onEffects: (SpeechEffects) -> Unit = {},
    shelf: List<ShelfButton> = PlayerShelf.defaults,
    onShelf: (List<ShelfButton>) -> Unit = {},
    stars: Int = 0,
    onStars: (Int) -> Unit = {},
    onMarkPlayed: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onShare: () -> Unit = {},
    /** Found ads are skipped without a tap (every podcast, or this one). */
    autoSkipAds: Boolean = false,
    onAutoSkipAds: (Boolean) -> Unit = {},
    /** The episode's measured sound and voices, drawn above the seek bar once known. */
    sound: app.podcastplayer.core.audio.SoundProfile? = null,
    voices: app.podcastplayer.core.audio.VoiceSummary? = null,
) {
    if (state.episodeId == null) {
        EmptyState("Nothing playing", "Pick an episode from Up Next or a podcast page.")
        return
    }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPos by remember { mutableFloatStateOf(0f) }
    var speedOpen by remember { mutableStateOf(false) }
    var sleepOpen by remember { mutableStateOf(false) }
    var effectsOpen by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Filled.ExpandMore, "Close player") }
            Spacer(Modifier.weight(1f))
            if (ShelfButton.EFFECTS !in shelf) IconButton(onClick = { effectsOpen = true }) {
                Icon(
                    Icons.Filled.GraphicEq,
                    "Audio effects",
                    tint = if (effects.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { onOpenEpisode(state.episodeId) }) { Icon(Icons.Filled.Info, "Episode details") }
        }
        if (effectsOpen) EffectsDialog(effects, onEffects) { effectsOpen = false }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Artwork(state.artworkUrl, (maxWidth * 0.75f).coerceAtMost(320.dp), corner = 16.dp)
        }
        Spacer(Modifier.height(16.dp))
        Text(state.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(state.podcastTitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        if (currentLine != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                currentLine,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable { onOpenTranscript(state.episodeId) }.padding(horizontal = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        // The length isn't known until the player has opened the episode.
        val known = state.durationMs > 0
        val dur = state.durationMs.coerceAtLeast(1)
        // The episode's sound (loudness, voices, ads) above the progress bar, or just the ad breaks.
        if (sound != null) {
            val adModels = remember(ads) { ads.map { app.podcastplayer.core.ads.AdSegment(it.startMs, it.endMs, it.source, it.confidence) } }
            app.podcastplayer.ui.components.SoundStrip(sound, voices, adModels, dur)
        } else if (ads.isNotEmpty() && known) {
            val adColor = MaterialTheme.colorScheme.tertiary
            Canvas(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = 10.dp)) {
                ads.forEach { a ->
                    val x0 = size.width * (a.startMs.toFloat() / dur).coerceIn(0f, 1f)
                    val x1 = size.width * (a.endMs.toFloat() / dur).coerceIn(0f, 1f)
                    drawRect(adColor, topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(2f), size.height))
                }
            }
        }
        Slider(
            value = if (scrubbing) scrubPos else if (known) (state.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f,
            enabled = known,
            onValueChange = { scrubbing = true; scrubPos = it },
            onValueChangeFinished = { onSeek((scrubPos * dur).toLong()); scrubbing = false },
        )
        Row(Modifier.fillMaxWidth()) {
            val pos = if (scrubbing) (scrubPos * dur).toLong() else state.positionMs
            Text(Durations.clock(pos / 1000), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            val left = ((dur - pos) / 1000 / state.speed.coerceAtLeast(0.5f)).toLong()
            Text((if (known) "-${Durations.clock(left)} at " else "") + Speed.label(state.speed), style = MaterialTheme.typography.labelMedium)
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onSkipBack, modifier = Modifier.size(64.dp)) {
                SkipIcon(skipBackSeconds, forward = false, "Back $skipBackSeconds seconds", 40.dp)
            }
            FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(88.dp), shape = CircleShape) {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (state.isPlaying) "Pause" else "Play",
                    Modifier.size(52.dp),
                )
            }
            IconButton(onClick = onSkipForward, modifier = Modifier.size(64.dp)) {
                SkipIcon(skipForwardSeconds, forward = true, "Forward $skipForwardSeconds seconds", 40.dp)
            }
        }

        Spacer(Modifier.height(12.dp))
        val justSkipped = state.skippedAdAt > 0 && System.currentTimeMillis() - state.skippedAdAt < 10_000
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
        when {
            justSkipped -> OutlinedButton(onClick = onUndoAdSkip, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.AutoMirrored.Filled.Undo, null)
                Text("  Skipped ${Durations.short((state.skippedAdEndMs - state.skippedAdStartMs) / 1000)} · Undo", maxLines = 1)
            }
            // A detected ad is playing: the button jumps to its end.
            state.inAd -> Button(onClick = onSkipAd, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.FastForward, null)
                Text("  Skip ad · ${Durations.clock(((state.adEndMs - state.positionMs) / 1000).coerceAtLeast(0))}", maxLines = 1)
            }
            // Manual ad skip: one tap jumps past a typical sponsor read.
            else -> FilledTonalButton(onClick = onSkipAd, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.FastForward, null)
                Text("  Skip ad (${adSkipSeconds}s)", maxLines = 1)
            }
        }
        }
        // One tap to have found ads skipped by themselves, right where the Skip ad button is.
        FilterChip(
            selected = autoSkipAds,
            onClick = { onAutoSkipAds(!autoSkipAds) },
            label = { Text("Auto-skip") },
            leadingIcon = { Icon(if (autoSkipAds) Icons.Filled.Check else Icons.Filled.FastForward, null, Modifier.size(18.dp)) },
            modifier = Modifier.height(52.dp),
        )
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (clipStartMs != null) {
                Button(onClick = onToggleClip, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.ContentCut, null)
                    Text(" Save clip (${Durations.clock(((state.positionMs - clipStartMs) / 1000).coerceAtLeast(0))})")
                }
                IconButton(onClick = onCancelClip) { Icon(Icons.Filled.Close, "Cancel clip") }
            } else {
                OutlinedButton(onClick = onToggleClip, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.ContentCut, null)
                    Text(" Clip")
                }
                OutlinedButton(onClick = { onClipLast(30) }, modifier = Modifier.weight(1f)) { Text("Last 30s") }
            }
            OutlinedButton(onClick = { onOpenTranscript(state.episodeId) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.Notes, null)
                Text(" Text")
            }
        }

        Spacer(Modifier.height(12.dp))
        var editShelf by remember { mutableStateOf(false) }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            shelf.forEach { b ->
                when (b) {
                    ShelfButton.SPEED -> Box {
                        ShelfChip(b, Speed.label(state.speed)) { speedOpen = true }
                        DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                                TextButton(onClick = { onSpeed(Speed.step(state.speed, up = false)) }) { Text("−0.05") }
                                Text(Speed.label(state.speed), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { onSpeed(Speed.step(state.speed, up = true)) }) { Text("+0.05") }
                            }
                            Speed.presets.forEach { s ->
                                DropdownMenuItem(text = { Text(Speed.label(s)) }, onClick = { onSpeed(s); speedOpen = false })
                            }
                            DropdownMenuItem(
                                text = { Text("Always use ${Speed.label(state.speed)} for this podcast") },
                                onClick = { onSaveSpeedForPodcast(state.speed); speedOpen = false },
                            )
                        }
                    }
                    ShelfButton.SLEEP -> Box {
                        val sleepLabel = when {
                            state.sleepEndOfEpisode -> "End of episode"
                            state.sleepAtMillis > 0 -> "Sleep ${((state.sleepAtMillis - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)}m"
                            else -> "Sleep"
                        }
                        ShelfChip(b, sleepLabel, on = state.sleepEndOfEpisode || state.sleepAtMillis > 0) { sleepOpen = true }
                        DropdownMenu(expanded = sleepOpen, onDismissRequest = { sleepOpen = false }) {
                            listOf(5, 15, 30, 45, 60).forEach { m ->
                                DropdownMenuItem(text = { Text("$m minutes") }, onClick = { onSleep(m); sleepOpen = false })
                            }
                            DropdownMenuItem(text = { Text("End of episode") }, onClick = { onSleep(Commands.SLEEP_END_OF_EPISODE); sleepOpen = false })
                            DropdownMenuItem(text = { Text("Off") }, onClick = { onSleep(0); sleepOpen = false })
                        }
                    }
                    ShelfButton.EFFECTS -> ShelfChip(b, "Effects", on = effects.active) { effectsOpen = true }
                    ShelfButton.NEXT -> ShelfChip(b, "Next", onClick = onNextEpisode)
                    ShelfButton.STAR -> Box {
                        var open by remember { mutableStateOf(false) }
                        ShelfChip(b, if (stars == 0) "Stars" else if (stars == 1) "1 star" else "$stars stars", on = stars > 0, starred = stars > 0) { open = true }
                        DropdownMenu(open, { open = false }) { StarRow(stars, Modifier.padding(horizontal = 12.dp)) { onStars(it); open = false } }
                    }
                    ShelfButton.MARK_PLAYED -> ShelfChip(b, "Played", onClick = onMarkPlayed)
                    ShelfButton.DETAILS -> ShelfChip(b, "Details") { onOpenEpisode(state.episodeId) }
                    ShelfButton.PLAYLIST -> ShelfChip(b, "Playlist", onClick = onAddToPlaylist)
                    ShelfButton.SHARE -> ShelfChip(b, "Share", onClick = onShare)
                }
            }
            IconButton(onClick = { editShelf = true }) {
                Icon(Icons.Filled.Tune, "Change player buttons", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (editShelf) ShelfDialog(shelf, onSave = { onShelf(it); editShelf = false }, onDismiss = { editShelf = false })
        Spacer(Modifier.height(24.dp))
    }
}

/** Volume boost, voice clarity and mono, for every podcast. Changes apply straight away. */
@Composable
private fun EffectsDialog(effects: SpeechEffects, onChange: (SpeechEffects) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audio effects") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Volume boost", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VolumeBoost.entries.forEach { b ->
                        FilterChip(selected = effects.boost == b, onClick = { onChange(effects.copy(boost = b)) }, label = { Text(b.label) })
                    }
                }
                SwitchRow("Voice clarity", effects.voiceClarity) { onChange(effects.copy(voiceClarity = it)) }
                Text(
                    "Cuts rumble and lifts voices, for traffic, wind and car noise.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SwitchRow("Mono", effects.mono) { onChange(effects.copy(mono = it)) }
                Text(
                    "Same sound in both ears, for listening with one earbud.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** One shelf button: an icon and a short label, filled in when its setting is on. */
@Composable
private fun ShelfChip(button: ShelfButton, label: String, on: Boolean = false, starred: Boolean = false, onClick: () -> Unit) {
    if (on) {
        FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(button.icon(starred), null, Modifier.size(18.dp))
            Text(" $label")
        }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(button.icon(starred), null, Modifier.size(18.dp))
            Text(" $label")
        }
    }
}
