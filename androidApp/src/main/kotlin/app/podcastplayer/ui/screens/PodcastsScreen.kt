package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.podcastplayer.core.library.PodcastList
import app.podcastplayer.core.library.PodcastListOptions
import app.podcastplayer.core.library.PodcastSort
import app.podcastplayer.core.library.PodcastSummary
import app.podcastplayer.data.PodcastWithCounts
import app.podcastplayer.ui.components.Artwork
import androidx.compose.foundation.layout.BoxWithConstraints

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsScreen(
    podcasts: List<PodcastWithCounts>,
    onOpen: (Long) -> Unit,
    onRefresh: () -> Unit,
    onSearchTranscripts: () -> Unit = {},
    onOpenClips: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onAdd: () -> Unit = {},
    sort: PodcastSort = PodcastSort.LATEST,
    onSort: (PodcastSort) -> Unit = {},
    onDiscover: () -> Unit = {},
    /** Shows suggested for removal; the card shows when there are any. */
    tidyCount: Int = 0,
    tidyBytes: Long = 0,
    onTidy: () -> Unit = {},
    onHideTidy: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var sortOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    val byId = remember(podcasts) { podcasts.associateBy { it.podcast.id } }
    val summaries = remember(podcasts) {
        podcasts.map {
            PodcastSummary(
                id = it.podcast.id,
                title = it.podcast.title,
                author = it.podcast.author,
                latestAt = it.latestAt,
                unplayed = it.unplayedCount,
                episodeCount = it.episodeCount,
                folder = it.podcast.folder,
                refreshError = it.podcast.lastRefreshError,
            )
        }
    }
    val folders = remember(summaries) { PodcastList.folders(summaries) }
    val shown = remember(summaries, query, folder, sort) {
        PodcastList.arrange(summaries, PodcastListOptions(query, folder, sort)).mapNotNull { s -> byId[s.id]?.let { it to s } }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Podcasts") },
            actions = {
                IconButton(onClick = onDiscover) { Icon(Icons.Filled.Explore, "Discover podcasts") }
                IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Add a podcast") }
                Box {
                    IconButton(onClick = { sortOpen = true }) { Icon(Icons.Filled.Sort, "Sort podcasts") }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        PodcastSort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(if (s == sort) "✓  ${s.label}" else s.label) },
                                onClick = { onSort(s); sortOpen = false },
                            )
                        }
                    }
                }
                IconButton(onClick = onSearchTranscripts) { Icon(Icons.Filled.Search, "Search transcripts") }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
                Box {
                    IconButton(onClick = { moreOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Listening stats") },
                            leadingIcon = { Icon(Icons.Filled.BarChart, null) },
                            onClick = { moreOpen = false; onOpenStats() },
                        )
                        DropdownMenuItem(
                            text = { Text("Clips") },
                            leadingIcon = { Icon(Icons.Filled.ContentCut, null) },
                            onClick = { moreOpen = false; onOpenClips() },
                        )
                        DropdownMenuItem(
                            text = { Text("Refresh feeds") },
                            leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                            onClick = { moreOpen = false; onRefresh() },
                        )
                        DropdownMenuItem(
                            text = { Text("Shows you never play") },
                            leadingIcon = { Icon(Icons.Filled.CleaningServices, null) },
                            onClick = { moreOpen = false; onTidy() },
                        )
                    }
                }
            },
        )
        if (podcasts.isEmpty()) {
            EmptyState("No podcasts yet", "Tap + to search, paste a feed link, or import an OPML file from your old app.")
            return
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true,
            placeholder = { Text("Filter ${podcasts.size} podcasts") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear filter") } },
        )
        if (folders.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("All") })
                folders.forEach { f -> FilterChip(selected = folder == f, onClick = { folder = if (folder == f) null else f }, label = { Text(f) }) }
                FilterChip(selected = folder == "", onClick = { folder = if (folder == "") null else "" }, label = { Text("No folder") })
            }
        }
        if (shown.isEmpty()) {
            Text(
                "No podcasts match.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (tidyCount > 0 && query.isEmpty()) {
                item(key = "tidy", span = { GridItemSpan(maxLineSpan) }) {
                    TidyCard(tidyCount, tidyBytes, onTidy, onHideTidy)
                }
            }
            items(shown, key = { it.first.podcast.id }) { (p, summary) ->
                Column(Modifier.padding(6.dp).clickable { onOpen(p.podcast.id) }) {
                    Box {
                        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f)) {
                            Artwork(p.podcast.imageUrl, maxWidth)
                        }
                        if (p.unplayedCount > 0) {
                            Badge(Modifier.align(Alignment.TopEnd).padding(4.dp)) { Text("${p.unplayedCount}") }
                        }
                    }
                    Text(
                        p.podcast.title,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (summary.hasProblem) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(end = 2.dp).size(12.dp))
                            Text(
                                if (summary.refreshError != null) "Feed error" else "No episodes",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                    }
                    if (p.transcriptCount > 0) {
                        Text(
                            "${p.transcriptCount} transcript${if (p.transcriptCount == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** "N shows you never play" with a way into the tidy-up list; Later hides it for a month. */
@Composable
private fun TidyCard(count: Int, bytes: Long, onReview: () -> Unit, onLater: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(6.dp).clickable(onClick = onReview),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "$count ${if (count == 1) "show" else "shows"} you never play",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    "Nothing played lately" + if (bytes > 0) " · ${android.text.format.Formatter.formatShortFileSize(ctx, bytes)} downloaded" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            TextButton(onClick = onLater) { Text("Later") }
            OutlinedButton(onClick = onReview) { Text("Review") }
        }
    }
}
