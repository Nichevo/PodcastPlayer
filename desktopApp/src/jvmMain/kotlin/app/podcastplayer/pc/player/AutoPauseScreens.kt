package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun silence(seconds: Int) = when {
    seconds < 60 -> "$seconds seconds"
    seconds == 60 -> "1 minute"
    else -> "${seconds / 60} minutes"
} + " of silence"

private fun change(block: (AutoPausePrefs) -> AutoPausePrefs) = Prefs.change { it.copy(autoPause = block(it.autoPause)) }

/** The switches: over the player bar, and in Settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoPauseSettings(auto: AutoPause) {
    val prefs by Prefs.flow.collectAsState()
    val now by auto.now.collectAsState()
    val p = prefs.autoPause
    @Composable fun Line(title: String, on: Boolean, act: (Boolean) -> Unit, beside: @Composable () -> Unit = {}) =
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(title, fontSize = 14.sp); beside() }
            Switch(on, onCheckedChange = act)
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Pause music when something else plays", fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.weight(1f))
        Switch(p.on, onCheckedChange = { on -> change { it.copy(on = on) } })
    }
    Text("A YouTube video, for example. It waits about two seconds, so a short ping doesn't stop your music.", color = Quiet, fontSize = 13.sp)
    if (!p.on) return
    if (now.deaf) Text("Windows isn't saying what else is playing right now, so nothing is paused.", color = Color(0xFFB3261E), fontSize = 13.sp)
    Line("Start again afterwards", p.again, { on -> change { it.copy(again = on) } }) {
        if (p.again) Picker("After ${silence(p.seconds)}", listOf(10, 30, 60, 120, 300).map { it to "After ${silence(it)}" }) { s -> change { it.copy(seconds = s) } }
    }
    Line("Do the same for podcasts and audiobooks", p.all, { on -> change { it.copy(all = on) } })
    val programs = (now.heard + p.alongside).sortedBy { it.lowercase() }
    Text(
        if (programs.isEmpty()) "Programs that play something show up here. You can then let one play alongside your music."
        else "Programs heard so far. Click one to change whether it plays alongside your music. All sites in a browser go together.",
        color = Quiet, fontSize = 13.sp,
    )
    if (programs.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        programs.forEach { name ->
            val beside = name in p.alongside
            Pill(if (beside) "$name: plays alongside" else "$name: pauses music", !beside) { change { it.copy(alongside = if (beside) it.alongside - name else it.alongside + name) } }
        }
    }
}

/** In the music's player bar. */
@Composable
fun AutoPauseButton(auto: AutoPause) {
    val prefs by Prefs.flow.collectAsState()
    var open by remember { mutableStateOf(false) }
    val on = prefs.autoPause.on
    Box {
        BarChoice(if (on) "Auto-pause on" else "Auto-pause", on) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Color.White, shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.width(570.dp).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { AutoPauseSettings(auto) }
        }
    }
}

/** A choice in the player bar, darker when it's on. */
@Composable
internal fun BarChoice(label: String, on: Boolean, act: () -> Unit) = Text(
    label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Indigo else Quiet, maxLines = 1, softWrap = false,
    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Soft else Color.Transparent).clickable(onClick = act).padding(horizontal = 10.dp, vertical = 8.dp),
)

/** Over the player bar while something waits: what paused it, and what comes next. */
@Composable
fun AutoPauseLine(auto: AutoPause) {
    val now by auto.now.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val w = now.paused ?: return
    val p = prefs.autoPause
    val what = when (w.what) { Turn.Who.PODCAST -> "podcast"; Turn.Who.BOOK -> "audiobook"; else -> "music" }
    Row(Modifier.fillMaxWidth().background(Soft).padding(horizontal = 20.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (p.again) "❚❚  Paused while ${w.by} plays. The $what starts again after ${silence(p.seconds)}." else "❚❚  Paused because ${w.by} started playing.",
            color = Indigo, fontSize = 13.sp, modifier = Modifier.weight(1f),
        )
        @Composable fun Act(label: String, act: () -> Unit) = Text(label, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = act).padding(horizontal = 9.dp, vertical = 6.dp))
        Act("Play now", auto::playNow)
        Act(if (p.again) "Stay paused" else "OK", auto::stayPaused)
    }
}
