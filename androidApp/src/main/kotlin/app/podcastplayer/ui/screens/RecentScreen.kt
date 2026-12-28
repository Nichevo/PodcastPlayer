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
import androidx.compose.material.icons.filled.Settings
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
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.ui.components.AddedBadges
import app.podcastplayer.ui.components.EpisodeRow
import app.podcastplayer.ui.components.EpisodeSwipe
import app.podcastplayer.ui.components.SelectionAction
import app.podcastplayer.ui.components.SelectionTopBar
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
    /** Podcasts you usually play; null while unknown (everything counts as usual). */
    usualShows: Set<Long>? = null,
    onOpenSettings: () -> Unit = {},
) {
    val episodes = loaded ?: emptyList()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val now = remember(episodes) { System.currentTimeMillis() }

    val facts: (EpisodeWithPodcast) -> RecentFacts = { w ->
        val e = w.episode
        RecentFacts(
            e.id, w.podcastTitle, e.publishedAt, e.durationSec, e.played, e.positionMs, e.id in swipe.upNextIds || e.id in swipe.inPlaylistIds,
            usual = usualShows?.contains(e.podcastId) ?: true,
        )
    }
    val shown = remember(episodes, options, swipe.upNextIds, swipe.inPlaylistIds, now, usualShows) { RecentFeed.arrange(episodes, options, now, facts) }
    // What "My usual shows" is hiding, for the note at the end of the list.
    val hidden = remember(episodes, options, swipe.upNextIds, swipe.inPlaylistIds, now, usualShows) {
        if (!options.usualOnly) emptyList()
        else RecentFeed.arrange(episodes, options.copy(usualOnly = false), now, facts).filter { usualShows?.contains(it.episode.podcastId) == false }
    }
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
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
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
            // Queue in the order shown.
            val ids = shown.map { it.episode.id }.filter { it in selected }
            fun act(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: () -> Unit) =
                SelectionAction(label, icon) { run(); selected = emptySet() }
            SelectionTopBar(
                count = selected.size,
                onClear = { selected = emptySet() },
                actions = listOf(
                    act("Play next", Icons.Filled.VerticalAlignTop) { onPlayNext(ids) },
                    act("Add to Up Next", Icons.AutoMirrored.Filled.PlaylistAdd) { onPlayLast(ids) },
                    act("Add to playlist", Icons.AutoMirrored.Filled.QueueMusic) { onAddToPlaylist(ids) },
                    act("Download", Icons.Filled.Download) { onDownload(ids) },
                    act("Mark played", Icons.Filled.Done) { onSetPlayed(ids, true) },
                    SelectionAction("Select all shown", Icons.Filled.DoneAll) { selected = shown.map { it.episode.id }.toSet() },
                ),
            )
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = options.usualOnly,
                onClick = { onOptions { it.copy(usualOnly = !it.usualOnly) } },
                label = { Text("My usual shows") },
            )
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
        if (shown.isEmpty() && hidden.isNotEmpty()) {
            HiddenNote(hidden.size, hidden.map { it.episode.podcastId }.distinct().size) { onOptions { it.copy(usualOnly = false) } }
            return
        }
        if (shown.isEmpty()) {
            EmptyState(
                "Nothing new",
                if (episodes.isEmpty()) "Nothing was published in the last week. Pull in new episodes with refresh."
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
            if (hidden.isNotEmpty()) {
                item(key = "hidden") {
                    HiddenNote(hidden.size, hidden.map { it.episode.podcastId }.distinct().size) { onOptions { it.copy(usualOnly = false) } }
                }
            }
        }
    }
}

/** "18 more from 7 shows you rarely play · Show", under the list when "My usual shows" hides some. */
@Composable
private fun HiddenNote(episodes: Int, shows: Int, onShow: () -> Unit) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$episodes more from $shows ${if (shows == 1) "show" else "shows"} you rarely play",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.TextButton(onClick = onShow) { Text("Show") }
        }
    }
}
