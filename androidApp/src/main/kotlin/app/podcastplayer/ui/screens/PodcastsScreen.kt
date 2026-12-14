package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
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
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Podcasts") },
            actions = {
                IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Add a podcast") }
                IconButton(onClick = onOpenStats) { Icon(Icons.Filled.BarChart, "Listening stats") }
                IconButton(onClick = onSearchTranscripts) { Icon(Icons.Filled.Search, "Search transcripts") }
                IconButton(onClick = onOpenClips) { Icon(Icons.Filled.ContentCut, "Clips") }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Refresh feeds") }
            },
        )
        if (podcasts.isEmpty()) {
            EmptyState("No podcasts yet", "Tap + to search, paste a feed link, or import an OPML file from your old app.")
            return
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(podcasts, key = { it.podcast.id }) { p ->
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
