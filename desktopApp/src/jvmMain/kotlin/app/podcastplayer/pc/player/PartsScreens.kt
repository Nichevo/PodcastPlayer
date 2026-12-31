package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongPart
import kotlin.math.roundToInt

private val Track = Color(0xFFDAD6EE)
private val Off = Color(0xFFA9A5C4)

/** How loud the vocals, drums, bass and the rest of the song in the player are. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartsPanel(desk: MusicDesk, song: Song) = Column {
    val d by desk.music.data.collectAsState()
    val state by desk.parts.state.collectAsState()
    LaunchedEffect(song.id) { desk.parts.wake() }
    val mix = d.shared.mix(song.id)
    val split = song.id in state.known
    fun change(to: PartsMix) {
        desk.music.mix(song.id, to)
        if (!split && !to.asMade) desk.parts.ask(listOf(song.id))
        desk.player.mixChanged(song.id)
        desk.syncSoon()
    }
    Row(Modifier.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Parts of this song", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (!mix.asMade) TextButton(onClick = { change(PartsMix.AS_MADE) }) { Text("Reset") }
    }
    Text(song.title, color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (!split) NotSplit(desk, song, state)
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PartsMix.PRESETS.forEach { (name, m) -> Pill(name, mix.same(m)) { change(m) } }
    }
    // What a part goes back to when it's turned on again.
    var before by remember(song.id) { mutableStateOf(PartsMix.AS_MADE) }
    Column(Modifier.padding(top = 8.dp)) {
        SongPart.shown.forEach { p ->
            val v = mix[p]
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(if (v == 0f) Indigo else Color.White).border(1.dp, if (v == 0f) Indigo else Track, RoundedCornerShape(6.dp))
                        .clickable { if (v == 0f) change(mix.with(p, before[p].takeIf { it > 0f } ?: 1f)) else { before = before.with(p, v); change(mix.with(p, 0f)) } }
                        .semantics { contentDescription = if (v == 0f) "Turn ${p.label} on" else "Turn ${p.label} off" },
                    contentAlignment = Alignment.Center,
                ) { Text(if (v == 0f) "✕" else "♪", color = if (v == 0f) Color.White else Accent, fontSize = 12.sp) }
                Text(p.label, color = if (v == 0f) Off else Color.Unspecified, fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 10.dp).width(66.dp))
                Slider(
                    value = v, valueRange = 0f..PartsMix.MOST,
                    // In steps of 5 %, and it stays at 100 % for a moment.
                    onValueChange = { x -> change(mix.with(p, (x * 20).roundToInt().let { if (it in 19..21) 20 else it } / 20f)) },
                    colors = SliderDefaults.colors(thumbColor = if (v == 0f) Off else Accent, activeTrackColor = Accent, inactiveTrackColor = Track),
                    modifier = Modifier.weight(1f).height(24.dp).semantics { contentDescription = p.label },
                )
                Text(if (v == 0f) "Off" else "${(v * 100).roundToInt()}%", color = Quiet, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp).width(40.dp))
            }
        }
    }
    Text("Kept for this song. The next one plays its own way.", color = Quiet, fontSize = 12.sp)
    if (desk.linked) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("On the phone too", fontSize = 14.sp)
            Text("Takes about ${(song.durationMs / 60_000.0 * MB_A_MINUTE).roundToInt()} MB there", color = Quiet, fontSize = 12.sp)
        }
        Switch(song.id in d.partsWanted, onCheckedChange = { on -> desk.music.sendParts(listOf(MusicFiles.songKey(song.id)), on); desk.parts.wake(); desk.syncSoon() })
    }
    Box(Modifier.padding(vertical = 16.dp).fillMaxWidth().height(1.dp).background(Track))
}

/** Roughly what the parts take on the phone. */
internal const val MB_A_MINUTE = 14

@Composable
private fun NotSplit(desk: MusicDesk, song: Song, state: PartsState) = Column(Modifier.padding(top = 8.dp).fillMaxWidth().background(Soft, RoundedCornerShape(10.dp)).padding(12.dp)) {
    val prefs by Prefs.flow.collectAsState()
    val coming = song.id in state.asked || prefs.songParts && desk.parts.usual(song)
    Text(
        when {
            state.now == song.id -> state.step ?: "Splitting this song, ${(state.far * 100).toInt()}%"
            song.id in state.failed -> "This song couldn't be split."
            state.problem != null && coming -> state.problem
            coming -> "This song is split next. It takes two or three minutes."
            else -> "This song isn't split yet."
        },
        fontSize = 13.sp,
    )
    if (state.now == song.id && state.step == null) LinearProgressIndicator(progress = { state.far }, color = Accent, trackColor = Color(0xFFDAD6F0), gapSize = 0.dp, drawStopIndicator = {}, modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
    if (!coming || song.id in state.failed) TextButton(onClick = { desk.parts.ask(listOf(song.id)) }) { Text(if (song.id in state.failed) "Try again" else "Split it now") }
    else Text("What you choose below is heard as soon as it's done.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

/** The switch in Settings, how far it is, and the space it takes. */
@Composable
internal fun PartsSettings(desk: MusicDesk) {
    val prefs by Prefs.flow.collectAsState()
    val d by desk.music.data.collectAsState()
    val state by desk.parts.state.collectAsState()
    var sure by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Split my music into parts", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(if (prefs.songParts) "One by one in the background, songs up to 12 minutes" else "Off: only songs you ask for", color = Quiet, fontSize = 13.sp)
        }
        Switch(prefs.songParts, onCheckedChange = { on -> Prefs.change { it.copy(songParts = on) }; desk.parts.wake() })
    }
    if (prefs.songParts) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Songs I play, star or put in a playlist", !prefs.songPartsAll) { Prefs.change { it.copy(songPartsAll = false) }; desk.parts.wake() }
        Pill("All my music", prefs.songPartsAll) { Prefs.change { it.copy(songPartsAll = true) }; desk.parts.wake() }
    }
    if (d.songs.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Soft).padding(14.dp)) {
        val have = remember(state.known, d.byId) { state.known.filterKeys { it in d.byId } }
        val gb = have.values.sumOf { it.bytes } / 1e9
        val target = remember(d.songs, d.favourites, prefs.songPartsAll) { desk.parts.target(d) }
        val done = target.count { it.id in have }
        val minutes = target.sumOf { it.durationMs } / 60_000.0
        Text(if (target.isEmpty()) "%,d songs are split".format(have.size) else "%,d of %,d songs are split".format(done, target.size), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        LinearProgressIndicator(progress = { if (target.isEmpty()) 0f else done.toFloat() / target.size }, color = Accent, trackColor = Color(0xFFDAD6F0), gapSize = 0.dp, drawStopIndicator = {}, modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth())
        Text(state.problem ?: state.step ?: state.now?.let { id -> "Splitting \"${d.byId[id]?.title.orEmpty()}\", ${(state.far * 100).toInt()}%" } ?: "Nothing to split now", color = Quiet, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // 3 MB a minute, at 384 kbit a second.
        Text("The parts take %.1f GB, and about %.0f GB when it's done. A song takes two or three minutes.".format(gb, (minutes * 2.9 / 1000).coerceAtLeast(1.0)), color = Quiet, fontSize = 13.sp)
        if (have.isNotEmpty() && !prefs.songParts) TextButton(onClick = { if (sure) desk.parts.removeAll(); sure = !sure }) { Text(if (sure) "Really delete the parts? Your songs stay" else "Delete the parts") }
    }
    Text("Then you can turn vocals or drums up, down or off, under Sound in the player bar. The first time, it fetches a free model of 165 MB. Your music stays on the PC.", color = Quiet, fontSize = 13.sp)
}
