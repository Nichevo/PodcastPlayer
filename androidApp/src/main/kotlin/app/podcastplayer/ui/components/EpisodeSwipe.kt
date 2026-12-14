package app.podcastplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.data.PlaylistEntity
import app.podcastplayer.data.SwipeAction
import app.podcastplayer.core.library.SwipeTracker

/**
 * What swiping an episode row does, shared by the New tab, podcast pages and smart playlists.
 * An Up Next action on an episode that is already in Up Next removes it instead.
 */
data class SwipeSetup(
    val right: SwipeAction,
    val left: SwipeAction,
    val upNextIds: Set<Long>,
    val inPlaylistIds: Set<Long>,
    /** The default playlist for [SwipeAction.PLAYLIST], or null to ask each time. */
    val playlistName: String?,
    /** [removeFromUpNext] is decided when the swipe began: true only if the episode was already in Up Next. */
    val onSwipe: (episodeId: Long, action: SwipeAction, removeFromUpNext: Boolean) -> Unit,
) {
    fun removes(id: Long, action: SwipeAction) = action.upNext && id in upNextIds

    /** One line for the top of a list, e.g. "Swipe right to play next, left to add to the end of Up Next." */
    fun hint(): String {
        fun what(a: SwipeAction) = when (a) {
            SwipeAction.PLAYLIST -> "add to ${playlistName ?: "a playlist"}"
            else -> a.verb
        }
        val parts = listOfNotNull(
            right.takeIf { it != SwipeAction.NONE }?.let { "right to ${what(it)}" },
            left.takeIf { it != SwipeAction.NONE }?.let { "left to ${what(it)}" },
        )
        if (parts.isEmpty()) return "Long-press to pick several."
        val again = if (right.upNext || left.upNext) " Swipe again to remove from Up Next." else ""
        return "Swipe ${parts.joinToString(", ")}.$again"
    }
}

@Composable
fun AddedBadges(id: Long, setup: SwipeSetup?) {
    if (setup == null) return
    if (id in setup.upNextIds) AddedBadge(Icons.AutoMirrored.Filled.QueueMusic, "Up Next")
    if (id in setup.inPlaylistIds) AddedBadge(Icons.AutoMirrored.Filled.PlaylistAddCheck, "Playlist")
}

@Composable
private fun AddedBadge(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

/** An episode row that runs the swipe actions in [setup] and springs back. With no setup it's just the row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeSwipe(
    episodeId: Long,
    setup: SwipeSetup?,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (setup == null) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState()
    val current by rememberUpdatedState(setup)
    // Whether the episode was in Up Next when this swipe began. Kept for the whole swipe, so
    // the background doesn't flip to "Remove from Up Next" once the add has gone through.
    val moving = state.dismissDirection != SwipeToDismissBoxValue.Settled
    val queuedAtStart = remember(moving) { episodeId in setup.upNextIds }
    // One swipe, one action: the tracker only answers once per drag it saw start.
    val tracker = remember { SwipeTracker() }
    LaunchedEffect(moving) {
        if (moving && state.settledValue == SwipeToDismissBoxValue.Settled) tracker.onDragStart(episodeId in current.upNextIds)
    }
    // Act only once the row has fully settled after the finger lifts. Reacting to currentValue
    // fired mid-drag, and the spring-back then lost to the still-running drag, leaving the row stuck.
    LaunchedEffect(state.settledValue) {
        val action = when (state.settledValue) {
            SwipeToDismissBoxValue.StartToEnd -> current.right
            SwipeToDismissBoxValue.EndToStart -> current.left
            SwipeToDismissBoxValue.Settled -> { tracker.onSettledClosed(); return@LaunchedEffect }
        }
        tracker.onSettledOpen()?.let { current.onSwipe(episodeId, action, action.upNext && it.removeFromUpNext) }
        state.reset()
    }
    SwipeToDismissBox(
        state = state,
        gesturesEnabled = enabled,
        enableDismissFromStartToEnd = setup.right != SwipeAction.NONE,
        enableDismissFromEndToStart = setup.left != SwipeAction.NONE,
        backgroundContent = {
            val dir = state.dismissDirection
            val action = when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> setup.right
                SwipeToDismissBoxValue.EndToStart -> setup.left
                SwipeToDismissBoxValue.Settled -> null
            }
            val removing = action != null && action.upNext && queuedAtStart
            val scheme = MaterialTheme.colorScheme
            val (bg, fg) = when {
                action == null -> scheme.surface to scheme.onSurface
                removing -> scheme.errorContainer to scheme.onErrorContainer
                action == SwipeAction.PLAYLIST -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                else -> scheme.primaryContainer to scheme.onPrimaryContainer
            }
            Box(
                Modifier.fillMaxSize().background(bg).padding(horizontal = 24.dp),
                contentAlignment = if (dir == SwipeToDismissBoxValue.EndToStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (action != null) {
                    val icon = when {
                        removing -> Icons.Filled.RemoveCircleOutline
                        action == SwipeAction.PLAY_NEXT -> Icons.Filled.VerticalAlignTop
                        action == SwipeAction.PLAY_LAST -> Icons.Filled.VerticalAlignBottom
                        else -> Icons.AutoMirrored.Filled.PlaylistAdd
                    }
                    val label = when {
                        removing -> "Remove from Up Next"
                        action == SwipeAction.PLAYLIST -> setup.playlistName ?: "Add to playlist…"
                        else -> action.label
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(icon, null, tint = fg)
                        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
    ) { content() }
}

/** Choose what each swipe direction does, and the playlist that "Add to playlist" uses. */
@Composable
fun SwipeSettingsDialog(
    right: SwipeAction,
    left: SwipeAction,
    playlists: List<PlaylistEntity>,
    playlistId: Long,
    onSave: (right: SwipeAction, left: SwipeAction, playlistId: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var r by remember { mutableStateOf(right) }
    var l by remember { mutableStateOf(left) }
    var p by remember { mutableStateOf(playlistId.takeIf { id -> playlists.any { it.id == id } } ?: 0L) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Swipe actions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Swipe right", style = MaterialTheme.typography.titleSmall)
                SwipeAction.entries.forEach { a -> Choice(a.label, r == a) { r = a } }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Swipe left", style = MaterialTheme.typography.titleSmall)
                SwipeAction.entries.forEach { a -> Choice(a.label, l == a) { l = a } }
                if (r == SwipeAction.PLAYLIST || l == SwipeAction.PLAYLIST) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Playlist", style = MaterialTheme.typography.titleSmall)
                    Choice("Ask each time", p == 0L) { p = 0L }
                    playlists.forEach { pl -> Choice(pl.name, p == pl.id) { p = pl.id } }
                }
                Text(
                    "Swiping an episode that's already in Up Next with an Up Next action removes it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(r, l, p) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = chosen, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
