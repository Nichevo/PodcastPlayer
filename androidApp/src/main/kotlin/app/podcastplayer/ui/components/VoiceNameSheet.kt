package app.podcastplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.audio.NamedVoices

/** The colour of a voice or person, in any order. */
fun personColor(index: Int): Color = VoiceColors[index.mod(VoiceColors.size)]

/** A round badge with the first letter of a name ("2" for "Voice 2"). */
@Composable
fun PersonBadge(label: String, index: Int, size: Dp = 20.dp) {
    val mark = if (label.startsWith("Voice ")) label.removePrefix("Voice ") else label.take(1).uppercase()
    Box(Modifier.size(size).background(personColor(index), CircleShape), contentAlignment = Alignment.Center) {
        Text(mark, color = Color.White, style = if (size > 24.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

/** "Who is this voice?": hear it, pick a name or type one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceNameSheet(
    voices: NamedVoices,
    voice: Int,
    /** Plays a few seconds of the voice; null when the episode isn't on the phone. */
    onHear: (() -> Unit)?,
    onName: (name: String, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember(voice) { mutableStateOf("") }
    var keep by remember(voice) { mutableStateOf(true) }
    val now = voices.names[voice]?.name
    val others = voices.names.filterKeys { it != voice }.values.map { it.name }
    val offers = (listOfNotNull(now) + others + voices.suggestions).distinctBy { it.lowercase() }.take(7)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PersonBadge(voices.label(voice), voice, 30.dp)
                Text("Who is this voice?", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp))
            }
            if (onHear != null) TextButton(onClick = onHear) {
                Icon(Icons.Filled.PlayArrow, null)
                Text(" Play a few seconds of this voice")
            }
            offers.forEach { n ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (n == now) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .clickable { onName(n, keep) }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(n, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (n in others) Text("same person", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(typed, { typed = it }, placeholder = { Text("Type a name") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(onClick = { onName(typed, keep) }, enabled = typed.isNotBlank(), modifier = Modifier.padding(start = 10.dp)) { Text("Save") }
            }
            Row(Modifier.fillMaxWidth().clickable { keep = !keep }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = keep, onCheckedChange = { keep = it })
                Text("Remember this voice for this podcast", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
