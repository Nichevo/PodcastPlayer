package app.podcastplayer.update

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

private fun Context.activity(): Activity? { var c: Context? = this; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

private fun sentence(what: String) = what.trim().let { if (it.isEmpty() || it.last() in ".!?") it else "$it." }

/** "Update ready", at the top of the first screen. Not while something [playing] would be cut off. */
@Composable
fun UpdateCard(updates: AppUpdates, playing: Boolean, after: String, modifier: Modifier = Modifier) {
    val s by updates.state.collectAsState()
    val u = s.update ?: return
    if (s.step == null && (s.hidden || playing)) return
    Card(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Update ready", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("${sentence(u.what)} It takes a few seconds. $after".trim(), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
            Doing(updates, s, u) { TextButton(updates::later) { Text("Later") } }
        }
    }
}

@Composable
private fun Doing(updates: AppUpdates, s: UpdateState, u: AppUpdate, enabled: Boolean = true, more: @Composable () -> Unit = {}) {
    val activity = LocalContext.current.activity()
    s.problem?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (s.step == null) {
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ activity?.let(updates::start) }, enabled = enabled && !s.looking) { Text("Update now") }
            more()
        }
        return
    }
    Text(
        if (s.step == UpdateStep.INSTALLING) "Installing. The app closes for a moment." else "Fetching ${(s.fetched * u.size / 1_000_000).toInt()} of ${u.size / 1_000_000} MB",
        Modifier.padding(top = 10.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall,
    )
    if (s.step == UpdateStep.INSTALLING) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ s.fetched }, Modifier.fillMaxWidth())
}

/** The same in Settings, where you can also look yourself. */
@Composable
fun UpdateSection(updates: AppUpdates, version: String, playing: Boolean = false, modifier: Modifier = Modifier) {
    val s by updates.state.collectAsState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth()) {
        Text(version, style = MaterialTheme.typography.bodyLarge)
        if (!updates.possible) { Text("A test version: it doesn't update itself.", style = MaterialTheme.typography.bodySmall, color = muted); return@Column }
        val u = s.update
        if (u != null) {
            Text("Version 0.1.${u.code} is ready: ${sentence(u.what)}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
            if (playing) Text("Pause what's playing to update.", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            Doing(updates, s, u, enabled = !playing)
            Text("The first time, Android asks if this app may install apps, and then if it may update. After that it's one tap.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = muted)
        } else {
            val at = s.lookedAt.takeIf { it > 0 }?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
            Text(if (at == null) "New versions show here when there are any." else "This is the newest version. Last looked $at.", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            s.problem?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            OutlinedButton(updates::lookNow, Modifier.padding(top = 8.dp), enabled = !s.looking) { Text(if (s.looking) "Looking" else "Look now") }
        }
    }
}
