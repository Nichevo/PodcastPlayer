package app.podcastplayer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.playback.PlayerShelf
import app.podcastplayer.core.playback.ShelfButton

fun ShelfButton.icon(starred: Boolean = false): ImageVector = when (this) {
    ShelfButton.SPEED -> Icons.Filled.Speed
    ShelfButton.SLEEP -> Icons.Filled.Bedtime
    ShelfButton.EFFECTS -> Icons.Filled.GraphicEq
    ShelfButton.NEXT -> Icons.Filled.SkipNext
    ShelfButton.STAR -> if (starred) Icons.Filled.Star else Icons.Filled.StarBorder
    ShelfButton.MARK_PLAYED -> Icons.Filled.DoneAll
    ShelfButton.DETAILS -> Icons.Filled.Info
    ShelfButton.PLAYLIST -> Icons.AutoMirrored.Filled.PlaylistAdd
    ShelfButton.SHARE -> Icons.Filled.Share
}

/** Pick which buttons sit on the player's shelf, and their order. */
@Composable
fun ShelfDialog(current: List<ShelfButton>, onSave: (List<ShelfButton>) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Player buttons") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Up to ${PlayerShelf.MAX}, shown below the big controls in this order.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                (picked + ShelfButton.entries.filter { it !in picked }).forEach { b ->
                    val on = b in picked
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = on,
                            enabled = on || picked.size < PlayerShelf.MAX,
                            onCheckedChange = { picked = PlayerShelf.toggle(picked, b) },
                        )
                        Icon(b.icon(), null, Modifier.padding(end = 8.dp))
                        Text(b.label, Modifier.weight(1f))
                        if (on) {
                            IconButton(onClick = { picked = PlayerShelf.move(picked, b, up = true) }, enabled = picked.first() != b) {
                                Icon(Icons.Filled.KeyboardArrowUp, "Move ${b.label} up")
                            }
                            IconButton(onClick = { picked = PlayerShelf.move(picked, b, up = false) }, enabled = picked.last() != b) {
                                Icon(Icons.Filled.KeyboardArrowDown, "Move ${b.label} down")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(picked) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = { picked = PlayerShelf.defaults }) { Text("Reset") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
