package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** In each player bar: this PC, all HomePods or one of them. Not there without the program that plays on HomePods. */
@Composable
fun PlayOnButton(/** Only a speaker, where there's no room for its name. */ small: Boolean = false, on: PlayOn = PlayOn.app) {
    if (!on.available) return
    val s by on.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    fun pick(names: List<String>, withPc: Boolean = false) { open = false; on.choose(names, withPc) }
    Box {
        val name = when {
            s.chosen.isEmpty() -> "Play on"
            s.connecting -> "Connecting…"
            s.withPc -> "PC + HomePods"
            s.chosen.size == 1 -> s.chosen.single()
            s.chosen.size == s.homePods.size -> "All HomePods"
            else -> "${s.chosen.size} HomePods"
        }
        val show = { open = true; if (s.homePods.isEmpty()) on.look() }
        if (small) SpeakerIcon(name, s.chosen.isNotEmpty(), show) else BarChoice(name, s.chosen.isNotEmpty(), show)
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Color.White, shape = RoundedCornerShape(14.dp)) {
            @Composable fun item(label: String, picked: Boolean, act: () -> Unit) = DropdownMenuItem(
                text = { Text((if (picked) "✓  " else "     ") + label, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal) }, onClick = act,
            )
            item("This PC", s.chosen.isEmpty()) { pick(emptyList()) }
            if (s.homePods.size > 1) item("All HomePods", s.chosen.size == s.homePods.size && !s.withPc) { pick(s.homePods) }
            if (s.homePods.isNotEmpty()) item(if (s.homePods.size > 1) "This PC and all HomePods" else "This PC and ${s.homePods.single()}", s.withPc) { pick(s.homePods, withPc = true) }
            s.homePods.forEach { name -> item(name, s.chosen == listOf(name) && !s.withPc) { pick(listOf(name)) } }
            if (s.volumes.isNotEmpty()) Column(Modifier.width(300.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (s.withPc) "Volume. HomePods get their own back later." else "Volume, until you go back to this PC", color = Quiet, fontSize = 12.sp)
                if (s.withPc) {
                    val pc by PcVolume.level.collectAsState()
                    Loudness("This PC", (pc.heard * 100).roundToInt()) { on.pcVolume(it / 100f) }
                }
                s.chosen.forEach { name -> s.volumes[name]?.let { v -> Loudness(name, v) { on.volume(name, it) } } }
            }
            if (s.withPc) Column(Modifier.width(300.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                val prefs by Prefs.flow.collectAsState()
                Text("If you hear an echo, move this PC's sound", color = Quiet, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    fun move(by: Int) = Prefs.change { it.copy(pcLaterMs = (it.pcLaterMs + by).coerceIn(-500, 500)) }
                    TextButton(onClick = { move(-20) }) { Text("Earlier") }
                    Text(prefs.pcLaterMs.let { if (it == 0) "0 ms" else "${kotlin.math.abs(it)} ms ${if (it > 0) "later" else "earlier"}" }, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    TextButton(onClick = { move(20) }) { Text("Later") }
                }
            }
            s.problem?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.width(300.dp).padding(horizontal = 16.dp, vertical = 4.dp)) }
            DropdownMenuItem(enabled = !s.looking, text = { Text(if (s.looking) "Looking for HomePods…" else "Look for HomePods again", color = Quiet, fontSize = 13.sp) }, onClick = { on.look() })
        }
    }
}

@Composable
private fun Loudness(name: String, now: Int, set: (Int) -> Unit) {
    var dragging by remember(name) { mutableStateOf<Float?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
        Slider(
            value = dragging ?: now.toFloat(), valueRange = 0f..100f, onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { set(it.roundToInt()) }; dragging = null }, modifier = Modifier.weight(1f),
        )
        Text("${(dragging ?: now.toFloat()).roundToInt()}", color = Quiet, fontSize = 12.sp, modifier = Modifier.width(26.dp))
    }
}

/** Sound that goes to a speaker somewhere else: filled in while it does. */
@Composable
private fun SpeakerIcon(name: String, away: Boolean, open: () -> Unit) {
    Canvas(
        Modifier.clip(RoundedCornerShape(8.dp)).background(if (away) Accent else Color.Transparent).clickable(onClickLabel = "Play on", onClick = open)
            .semantics { contentDescription = if (away) "Playing on $name" else "Play on" }.padding(7.dp).size(18.dp),
    ) {
        val u = size.width / 18
        val color = if (away) Color.White else Accent
        val pen = Stroke(1.5f * u, cap = StrokeCap.Round)
        drawPath(Path().apply { moveTo(4.5f * u, 13f * u); lineTo(1.5f * u, 13f * u); lineTo(1.5f * u, 2.5f * u); lineTo(16.5f * u, 2.5f * u); lineTo(16.5f * u, 13f * u); lineTo(13.5f * u, 13f * u) }, color, style = pen)
        drawPath(Path().apply { moveTo(9f * u, 9.5f * u); lineTo(14f * u, 16.5f * u); lineTo(4f * u, 16.5f * u); close() }, color)
    }
}
