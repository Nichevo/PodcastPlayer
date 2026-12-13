package app.podcastplayer.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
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
import androidx.compose.material.icons.filled.SwipeRight
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.podcastplayer.ui.components.AddedBadges
import app.podcastplayer.ui.components.EpisodeRow
import app.podcastplayer.ui.components.EpisodeSwipe
import app.podcastplayer.ui.components.SwipeSetup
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
    swipe: SwipeSetup,
    onOptions: ((RecentOptions) -> RecentOptions) -> Unit,
    onEditSwipes: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onPlay: (Long) -> Unit,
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
    val now = remember(episodes) { System.currentTimeMillis() }

    val facts: (EpisodeWithPodcast) -> RecentFacts = { w ->
        val e = w.episode
        RecentFacts(e.id, w.podcastTitle, e.publishedAt, e.durationSec, e.played, e.positionMs, e.id in swipe.upNextIds || e.id in swipe.inPlaylistIds)
    }
    val shown = remember(episodes, options, swipe.upNextIds, swipe.inPlaylistIds, now) { RecentFeed.arrange(episodes, options, now, facts) }
    val sections = remember(shown, options.sort, now) { RecentFeed.sections(shown, options.sort, now, zone, facts) }
    val listState = rememberLazyListState()
    LaunchedEffect(options.sort, options.window) { listState.scrollToItem(0) }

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
                                text = { Text("Swipe actions…") },
                                leadingIcon = { Icon(Icons.Filled.SwipeRight, null) },
                                onClick = { moreMenu = false; onEditSwipes() },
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
            "${swipe.hint()} Long-press to pick several.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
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
                    EpisodeSwipe(e.id, swipe, enabled = selected.isEmpty()) {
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
                            badges = { AddedBadges(e.id, swipe) },
                        )
                    }
                }
            }
        }
    }
}
