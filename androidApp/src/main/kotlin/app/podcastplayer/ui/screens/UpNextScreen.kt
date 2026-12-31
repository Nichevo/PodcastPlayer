package app.podcastplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.podcastplayer.core.library.SwipeTracker
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.core.queue.UpNext
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.QueuedEpisode
import app.podcastplayer.playback.PlayerUiState
import app.podcastplayer.ui.components.AboutLines
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.ArtworkWithProgress
import app.podcastplayer.ui.components.EpisodeMetaLine
import app.podcastplayer.ui.components.Format

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpNextScreen(
    /** Null while it's still being read. */
    queue: List<QueuedEpisode>?,
    player: PlayerUiState,
    onPlay: (Long) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onReorder: (List<Long>) -> Unit,
    onGetNow: (Long) -> Unit,
    title: String = "Up Next",
    /** Up Next keeps the playing episode first: it can't be dragged, and nothing goes above it. Null for playlists. */
    pinnedId: Long? = null,
    /** What "move to the top" is called here: "Play next" in Up Next. */
    topLabel: String = "Move to top",
    emptyTitle: String = "Up Next is empty",
    emptyBody: String = "Add episodes from a podcast page, or long-press several to queue them at once. Auto-add rules can fill it for you.",
    /** Goes under an episode's row: the music after it. */
    under: (@Composable (Long) -> Unit)? = null,
    /** Goes above the list: news about the app. */
    above: (@Composable () -> Unit)? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    // Local copy so drags feel instant; committed to the database when the drag ends.
    val items = remember { mutableStateListOf<QueuedEpisode>().apply { addAll(queue.orEmpty()) } }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(queue) {
        if (dragging == null) { items.clear(); items.addAll(queue.orEmpty()) }
    }
    val listState = rememberLazyListState()
    // The playing episode, when it heads the list; the service moves it there as it starts.
    val pinned = pinnedId?.takeIf { items.firstOrNull()?.episode?.id == it }
    fun commit(order: List<Long>) {
        val byId = items.associateBy { it.episode.id }
        items.clear()
        items.addAll(order.mapNotNull { byId[it] })
        onReorder(order)
    }
    // A drag's code is made once per row: it asks for these as they are when it's used.
    val pinnedNow by rememberUpdatedState(pinned)
    val queueNow by rememberUpdatedState(queue.orEmpty())
    val reorderNow by rememberUpdatedState(onReorder)
    fun endDrag(keep: Boolean) {
        // What was played or added during the drag shows too.
        val order = queueNow.map { it.episode.id }.let { now -> if (keep) UpNext.reorder(now, items.map { it.episode.id }) else now }
        val byId = queueNow.associateBy { it.episode.id }
        dragging = null
        dragOffset = 0f
        items.clear()
        items.addAll(order.mapNotNull { byId[it] })
        if (keep) reorderNow(order)
    }
    fun moveToTop(id: Long) = commit(UpNext.playNext(items.map { it.episode.id }, listOf(id), pinned))
    fun moveToBottom(id: Long) = commit(UpNext.playLast(items.map { it.episode.id }, listOf(id)))

    val remainingSec = items.sumOf { q ->
        val d = q.episode.durationSec ?: 0
        (d - q.episode.positionMs / 1000).coerceAtLeast(0)
    }
    val atSpeed = (remainingSec / player.speed.coerceAtLeast(0.5f)).toLong()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = navigationIcon,
            actions = actions,
            title = {
                Column {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (items.isNotEmpty()) {
                        Text(
                            "${items.size} episodes · ${Durations.short(atSpeed)} at ${Speed.label(player.speed)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
        above?.invoke()
        if (items.isEmpty()) {
            if (queue != null) EmptyState(emptyTitle, emptyBody)
            return
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(items, key = { _, q -> q.episode.id }) { index, q ->
                val isDragging = dragging == q.episode.id
                val isPinned = pinned == q.episode.id
                val dismiss = rememberSwipeToDismissBoxState()
                // Right = move to the top, left = remove. One action per swipe, taken once the row settles.
                val tracker = remember { SwipeTracker() }
                val moving = dismiss.dismissDirection != SwipeToDismissBoxValue.Settled
                LaunchedEffect(moving) {
                    if (moving && dismiss.settledValue == SwipeToDismissBoxValue.Settled) tracker.onDragStart(false)
                }
                LaunchedEffect(dismiss.settledValue) {
                    when (dismiss.settledValue) {
                        SwipeToDismissBoxValue.Settled -> tracker.onSettledClosed()
                        SwipeToDismissBoxValue.StartToEnd -> {
                            if (tracker.onSettledOpen() != null) moveToTop(q.episode.id)
                            dismiss.reset()
                        }
                        SwipeToDismissBoxValue.EndToStart ->
                            if (tracker.onSettledOpen() != null) onRemove(q.episode.id) else dismiss.reset()
                    }
                }
                Column(Modifier.zIndex(if (isDragging) 1f else 0f).graphicsLayer { translationY = if (isDragging) dragOffset else 0f }) {
                SwipeToDismissBox(
                    state = dismiss,
                    enableDismissFromStartToEnd = !isPinned && index > 0,
                    backgroundContent = {
                        val toTop = dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                        val scheme = MaterialTheme.colorScheme
                        Row(
                            Modifier.fillMaxSize()
                                .background(if (toTop) scheme.primaryContainer else scheme.errorContainer)
                                .padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (toTop) Arrangement.Start else Arrangement.End,
                        ) {
                            val fg = if (toTop) scheme.onPrimaryContainer else scheme.onErrorContainer
                            Icon(if (toTop) Icons.Filled.VerticalAlignTop else Icons.Filled.Delete, null, tint = fg)
                            Spacer(Modifier.width(8.dp))
                            Text(if (toTop) topLabel else "Remove", color = fg, style = MaterialTheme.typography.labelLarge)
                        }
                    },
                ) {
                    QueueRow(
                        q = q,
                        isCurrent = player.episodeId == q.episode.id,
                        isPlaying = player.isPlaying && player.episodeId == q.episode.id,
                        onClick = { onOpenEpisode(q.episode.id) },
                        onPlay = { onPlay(q.episode.id) },
                        onGetNow = { onGetNow(q.episode.id) },
                        isPinned = isPinned,
                        topLabel = topLabel,
                        canMoveUp = !isPinned && index > (if (pinned != null) 1 else 0),
                        canMoveDown = !isPinned && index < items.lastIndex,
                        onMoveToTop = { moveToTop(q.episode.id) },
                        onMoveToBottom = { moveToBottom(q.episode.id) },
                        onRemove = { onRemove(q.episode.id) },
                        dragModifier = Modifier.pointerInput(q.episode.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragging = q.episode.id; dragOffset = 0f },
                                onDragEnd = { endDrag(keep = true) },
                                onDragCancel = { endDrag(keep = false) },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffset += amount.y
                                    val from = items.indexOfFirst { it.episode.id == q.episode.id }
                                    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == from }
                                        ?: return@detectDragGesturesAfterLongPress
                                    // Nothing goes above the pinned playing episode.
                                    val top = if (pinnedNow != null) 1 else 0
                                    val target = when {
                                        dragOffset > info.size / 2 && from < items.lastIndex -> from + 1
                                        dragOffset < -info.size / 2 && from > top -> from - 1
                                        else -> from
                                    }
                                    if (target != from) {
                                        val moved = items.removeAt(from)
                                        items.add(target, moved)
                                        dragOffset -= if (target > from) info.size else -info.size
                                    }
                                },
                            )
                        },
                    )
                }
                if (under != null) under(q.episode.id)
                }
            }
        }
    }
}

@Composable
private fun QueueRow(
    q: QueuedEpisode,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onGetNow: () -> Unit,
    isPinned: Boolean,
    topLabel: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveToTop: () -> Unit,
    onMoveToBottom: () -> Unit,
    onRemove: () -> Unit,
    dragModifier: Modifier,
) {
    val e = q.episode
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.clickable(onClick = onPlay)) {
            ArtworkWithProgress(q.artworkUrl, 56.dp, e)
            if (isPlaying) Icon(Icons.Filled.GraphicEq, "Playing", Modifier.align(Alignment.Center), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val why = when {
                q.source == "auto" -> "Auto-added"
                q.source.startsWith("rule:") -> "Added by ${q.source.removePrefix("rule:")}"
                else -> null
            }
            EpisodeMetaLine(
                e,
                if (isPinned) "NOW PLAYING · ${q.podcastTitle}" else q.podcastTitle,
                leadingColor = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                if (why != null) Icon(Icons.Filled.AutoAwesome, why, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            AboutLines(e.id)
            // Only rows with something to say here get another line.
            val expiry = q.expiresAt
            val getNow = e.downloadState == DownloadState.QUEUED && !isCurrent
            if (expiry != null || getNow) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (expiry != null) {
                        Text(Format.expiry(expiry), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (getNow) {
                        Text(
                            "Get now",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable(onClick = onGetNow).padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
        if (isPinned) {
            Spacer(Modifier.width(12.dp))
        } else {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(topLabel) },
                        leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, null) },
                        enabled = canMoveUp,
                        onClick = { menu = false; onMoveToTop() },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to bottom") },
                        leadingIcon = { Icon(Icons.Filled.VerticalAlignBottom, null) },
                        enabled = canMoveDown,
                        onClick = { menu = false; onMoveToBottom() },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove") },
                        leadingIcon = { Icon(Icons.Filled.Delete, null) },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
            Box(dragModifier.padding(start = 4.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
                Icon(Icons.Filled.DragHandle, "Hold and drag to reorder")
            }
        }
    }
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
