package app.podcastplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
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
import app.podcastplayer.core.library.RecentFacts
import app.podcastplayer.core.library.RecentFeed
import app.podcastplayer.core.library.RecentOptions
import app.podcastplayer.core.library.RecentSort
import app.podcastplayer.core.library.RecentWindow
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.PlaylistEntity
import app.podcastplayer.ui.components.EpisodeRow
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

private val zone = ZoneOffsets { TimeZone.getDefault().getOffset(it).toLong() }

/**
 * Recent episodes from every podcast. Swipe right to add to Up Next, swipe left
 * to add to a playlist; long-press to pick several.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RecentScreen(
    /** Null while loading. */
    loaded: List<EpisodeWithPodcast>?,
    options: RecentOptions,
    upNextIds: Set<Long>,
    inPlaylistIds: Set<Long>,
    playlists: List<PlaylistEntity>,
    swipePlaylistId: Long,
    onOptions: ((RecentOptions) -> RecentOptions) -> Unit,
    onSetSwipePlaylist: (Long) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onPlay: (Long) -> Unit,
    onSwipeUpNext: (Long) -> Unit,
    onSwipePlaylist: (Long) -> Unit,
    onPlayNext: (List<Long>) -> Unit,
    onPlayLast: (List<Long>) -> Unit,
    onAddToPlaylist: (List<Long>) -> Unit,
    onSetPlayed: (List<Long>, Boolean) -> Unit,
    onDownload: (List<Long>) -> Unit,
    onRefresh: () -> Unit,
    onAddPodcast: () -> Unit,
) {
    val episodes = loaded ?: emptyList()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var pickSwipePlaylist by remember { mutableStateOf(false) }
    val now = remember(episodes) { System.currentTimeMillis() }

    val facts: (EpisodeWithPodcast) -> RecentFacts = { w ->
        val e = w.episode
        RecentFacts(e.id, w.podcastTitle, e.publishedAt, e.durationSec, e.played, e.positionMs, e.id in upNextIds || e.id in inPlaylistIds)
    }
    val shown = remember(episodes, options, upNextIds, inPlaylistIds, now) { RecentFeed.arrange(episodes, options, now, facts) }
    val sections = remember(shown, options.sort, now) { RecentFeed.sections(shown, options.sort, now, zone, facts) }
    val swipePlaylist = playlists.firstOrNull { it.id == swipePlaylistId && !it.smart }
    val listState = rememberLazyListState()
    LaunchedEffect(options.sort, options.window) { listState.scrollToItem(0) }
    if (pickSwipePlaylist) {
        SwipePlaylistDialog(
            playlists = playlists.filter { !it.smart },
            current = swipePlaylist?.id ?: 0L,
            onPick = { onSetSwipePlaylist(it); pickSwipePlaylist = false },
            onDismiss = { pickSwipePlaylist = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty()) {
            TopAppBar(
                title = {
                    Column {
                        Text("New episodes", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val totalSec = shown.sumOf { it.episode.durationSec ?: 0 }
                        Text(
                            "${shown.size} episodes · ${Durations.short(totalSec)} · ${options.sort.label.lowercase()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            RecentSort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    leadingIcon = { if (s == options.sort) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                                    onClick = { sortMenu = false; onOptions { it.copy(sort = s) } },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Refresh feeds") }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Swipe left adds to…") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                                onClick = { moreMenu = false; pickSwipePlaylist = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Add a podcast") },
                                leadingIcon = { Icon(Icons.Filled.Add, null) },
                                onClick = { moreMenu = false; onAddPodcast() },
                            )
                        }
                    }
                },
            )
        } else {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Clear selection") } },
                actions = {
                    // Queue in the order shown.
                    val ids = shown.map { it.episode.id }.filter { it in selected }
                    IconButton(onClick = { selected = shown.map { it.episode.id }.toSet() }) { Icon(Icons.Filled.DoneAll, "Select all shown") }
                    IconButton(onClick = { onPlayNext(ids); selected = emptySet() }) { Icon(Icons.Filled.VerticalAlignTop, "Play next") }
                    IconButton(onClick = { onPlayLast(ids); selected = emptySet() }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to Up Next") }
                    IconButton(onClick = { onAddToPlaylist(ids); selected = emptySet() }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Add to playlist") }
                    IconButton(onClick = { onSetPlayed(ids, true); selected = emptySet() }) { Icon(Icons.Filled.Done, "Mark played") }
                    IconButton(onClick = { onDownload(ids); selected = emptySet() }) { Icon(Icons.Filled.Download, "Download") }
                },
            )
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecentWindow.entries.forEach { w ->
                FilterChip(selected = options.window == w, onClick = { onOptions { it.copy(window = w) } }, label = { Text(w.label) })
            }
            VerticalDivider(Modifier.height(24.dp))
            FilterChip(
                selected = options.unplayedOnly,
                onClick = { onOptions { it.copy(unplayedOnly = !it.unplayedOnly) } },
                label = { Text("Unplayed") },
            )
            FilterChip(
                selected = options.hideQueued,
                onClick = { onOptions { it.copy(hideQueued = !it.hideQueued) } },
                label = { Text("Hide added") },
            )
        }
        Text(
            "Swipe right for Up Next, left for ${swipePlaylist?.name ?: "a playlist"}. Long-press to pick several.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        HorizontalDivider()

        if (loaded == null) return
        if (shown.isEmpty()) {
            EmptyState(
                "Nothing new",
                if (episodes.isEmpty()) "No episodes were published in this time. Try a longer range or refresh your feeds."
                else "Everything here is played or already added. Turn off a filter to see it.",
            )
            return
        }

        val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            sections.forEachIndexed { index, section ->
                val heading = section.heading
                if (heading != null) {
                    stickyHeader(key = "h$index-$heading") {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                heading,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                items(section.items, key = { it.episode.id }) { w ->
                    val e = w.episode
                    val inUpNext = e.id in upNextIds
                    val inPlaylist = e.id in inPlaylistIds
                    SwipeActions(
                        enabled = selected.isEmpty(),
                        rightLabel = "Up Next",
                        leftLabel = swipePlaylist?.name ?: "Playlist…",
                        onRight = { onSwipeUpNext(e.id) },
                        onLeft = { onSwipePlaylist(e.id) },
                    ) {
                        EpisodeRow(
                            e = e,
                            selected = e.id in selected,
                            onClick = {
                                if (selected.isNotEmpty()) selected = if (e.id in selected) selected - e.id else selected + e.id
                                else onOpenEpisode(e.id)
                            },
                            onLongClick = { selected = if (e.id in selected) selected - e.id else selected + e.id },
                            onPlay = { onPlay(e.id) },
                            showArtworkUrl = w.artworkUrl,
                            subtitle = w.podcastTitle,
                            dateText = when {
                                e.publishedAt <= 0 -> ""
                                options.sort.byDay -> timeFormat.format(Date(e.publishedAt))
                                else -> RecentFeed.dayHeading(e.publishedAt, now, zone) + " " + timeFormat.format(Date(e.publishedAt))
                            },
                            badges = {
                                if (inUpNext) AddedBadge(Icons.AutoMirrored.Filled.QueueMusic, "Up Next")
                                if (inPlaylist) AddedBadge(Icons.AutoMirrored.Filled.PlaylistAddCheck, "Playlist")
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddedBadge(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

/** A row that runs an action when swiped right or left, then springs back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeActions(
    enabled: Boolean,
    rightLabel: String,
    leftLabel: String,
    onRight: () -> Unit,
    onLeft: () -> Unit,
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState()
    val right by rememberUpdatedState(onRight)
    val left by rememberUpdatedState(onLeft)
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> right()
            SwipeToDismissBoxValue.EndToStart -> left()
            SwipeToDismissBoxValue.Settled -> return@LaunchedEffect
        }
        state.reset()
    }
    SwipeToDismissBox(
        state = state,
        gesturesEnabled = enabled,
        backgroundContent = {
            val toRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val toLeft = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val bg = when {
                toRight -> MaterialTheme.colorScheme.primaryContainer
                toLeft -> MaterialTheme.colorScheme.tertiaryContainer
                else -> MaterialTheme.colorScheme.surface
            }
            val fg = if (toLeft) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
            Box(
                Modifier.fillMaxSize().background(bg).padding(horizontal = 24.dp),
                contentAlignment = if (toLeft) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (toRight || toLeft) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (toRight) Icons.AutoMirrored.Filled.QueueMusic else Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = fg)
                        Text(if (toRight) rightLabel else leftLabel, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        },
    ) { content() }
}

@Composable
private fun SwipePlaylistDialog(
    playlists: List<PlaylistEntity>,
    current: Long,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Swipe left adds to") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item { PlaylistChoice("Ask each time", current == 0L) { onPick(0L) } }
                items(playlists, key = { it.id }) { p -> PlaylistChoice(p.name, current == p.id) { onPick(p.id) } }
                if (playlists.isEmpty()) {
                    item {
                        Text(
                            "No playlists yet. Swipe left once to create one.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PlaylistChoice(label: String, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = chosen, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
