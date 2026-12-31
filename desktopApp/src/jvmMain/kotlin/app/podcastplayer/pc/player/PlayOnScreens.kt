package app.podcastplayer.pc.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** In each player bar: this PC, all HomePods or one of them. Not there without the program that plays on HomePods. */
@Composable
fun PlayOnButton(on: PlayOn = PlayOn.app) {
    if (!on.available) return
    val s by on.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    fun pick(names: List<String>) { open = false; on.choose(names) }
    Box {
        BarChoice(
            when {
                s.chosen.isEmpty() -> "Play on"
                s.connecting -> "Connecting…"
                s.chosen.size == 1 -> s.chosen.single()
                s.chosen.size == s.homePods.size -> "All HomePods"
                else -> "${s.chosen.size} HomePods"
            },
            s.chosen.isNotEmpty(),
        ) { open = true; if (s.homePods.isEmpty()) on.look() }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Color.White, shape = RoundedCornerShape(14.dp)) {
            @Composable fun item(label: String, picked: Boolean, act: () -> Unit) = DropdownMenuItem(
                text = { Text((if (picked) "✓  " else "     ") + label, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal) }, onClick = act,
            )
            item("This PC", s.chosen.isEmpty()) { pick(emptyList()) }
            if (s.homePods.size > 1) item("All HomePods", s.chosen.size == s.homePods.size) { pick(s.homePods) }
            s.homePods.forEach { name -> item(name, s.chosen == listOf(name)) { pick(listOf(name)) } }
            if (s.volumes.isNotEmpty()) Column(Modifier.width(300.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Volume, until you go back to this PC", color = Quiet, fontSize = 12.sp)
                s.chosen.forEach { name -> s.volumes[name]?.let { v -> Loudness(name, v) { on.volume(name, it) } } }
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
