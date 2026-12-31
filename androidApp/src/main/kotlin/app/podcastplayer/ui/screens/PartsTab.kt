package app.podcastplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongPart
import app.podcastplayer.music.MusicActions
import app.podcastplayer.music.PhoneMusic
import kotlin.math.roundToInt

/** Roughly what a song's parts take: they come with nothing left out. */
internal fun partsSize(s: Song): String = "about ${(s.durationMs / 60_000.0 * 14).roundToInt().coerceAtLeast(1)} MB"

/** The vocals, drums, bass and the rest of the song that plays: how loud each is, or how to get them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartsTab(song: Song, d: PhoneMusic, act: MusicActions) = Column(Modifier.fillMaxWidth()) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (song.id !in d.usableParts) {
        val asked = song.id in d.partsWanted
        Text(
            when {
                !asked -> "Get this song's vocals, drums and the rest apart from the PC. Then you can turn each up, down or off."
                song.id in d.partsReady -> "Its parts come from the PC when you're on your home Wi-Fi."
                song.id in d.split -> "The PC is getting its parts ready."
                else -> "The PC splits this song first. That takes it a few minutes."
            },
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 10.dp),
        )
        if (asked) TextButton(onClick = { act.parts(listOf(song.id), false) }) { Text("Don't get them") }
        else Button(onClick = { act.parts(listOf(song.id), true) }) { Text("Get them · ${partsSize(song)}") }
        return@Column
    }
    // The sliders move at once; what's chosen is written down when a finger lets go.
    var moving by remember(song.id) { mutableStateOf<PartsMix?>(null) }
    var before by remember(song.id) { mutableStateOf(PartsMix.AS_MADE) }
    val kept = d.shared.mix(song.id)
    val now = moving ?: kept
    fun set(m: PartsMix) { moving = null; act.mix(song.id, m) }
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PartsMix.PRESETS.forEach { (name, m) -> FilterChip(now.same(m), { set(m) }, { Text(name) }) }
    }
    SongPart.shown.forEach { p ->
        val v = now[p]
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconToggleButton(v > 0f, onCheckedChange = { on -> if (on) set(now.with(p, before[p].takeIf { it > 0f } ?: 1f)) else { before = before.with(p, v); set(now.with(p, 0f)) } }) {
                Icon(if (v > 0f) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff, if (v > 0f) "Turn ${p.label} off" else "Turn ${p.label} on")
            }
            Text(p.label, color = if (v > 0f) MaterialTheme.colorScheme.onSurface else quiet, maxLines = 1, modifier = Modifier.width(68.dp))
            Slider(
                value = v, valueRange = 0f..PartsMix.MOST,
                // In steps of 5 %, and it stays at 100 % for a moment.
                onValueChange = { x -> moving = (moving ?: kept).with(p, (x * 20).roundToInt().let { if (it in 19..21) 20 else it } / 20f) },
                onValueChangeFinished = { moving?.let(::set) },
                modifier = Modifier.weight(1f).semantics { contentDescription = p.label },
            )
            Text(if (v == 0f) "Off" else "${(v * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = quiet, maxLines = 1, modifier = Modifier.padding(start = 10.dp).width(44.dp))
        }
    }
    Text("Kept for this song, here and on the PC.", style = small, color = quiet, modifier = Modifier.padding(top = 6.dp))
    TextButton(onClick = { act.parts(listOf(song.id), false) }) { Text("Take the parts off this phone") }
}
