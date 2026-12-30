package app.podcastplayer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.playback.PlayerUiState

/** Always-visible player bar with a large play/pause target. */
@Composable
fun MiniPlayer(state: PlayerUiState, skipBackSeconds: Int, onOpen: () -> Unit, onPlayPause: () -> Unit, onSkipBack: () -> Unit, onNextSong: () -> Unit = {}) {
    if (state.episodeId == null && state.bookId == null && state.songId == null) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Column {
            LinearProgressIndicator(
                progress = { if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(state.artworkUrl, 44.dp, icon = if (state.songId != null) Icons.Filled.MusicNote else Icons.Filled.Podcasts)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (state.gapOf != null) listOf(state.podcastTitle, "between podcasts").filter { it.isNotBlank() }.joinToString(" · ") else state.podcastTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.songId == null) IconButton(onClick = onSkipBack) { SkipIcon(skipBackSeconds, forward = false, "Back $skipBackSeconds seconds", 24.dp) }
                FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(52.dp), shape = CircleShape) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(32.dp),
                    )
                }
                if (state.songId != null) IconButton(onClick = onNextSong) { Icon(Icons.Filled.SkipNext, if (state.gapOf != null && state.gapSong == state.gapSongs) "On to the podcast" else "Next song", Modifier.size(28.dp)) }
            }
        }
    }
}
