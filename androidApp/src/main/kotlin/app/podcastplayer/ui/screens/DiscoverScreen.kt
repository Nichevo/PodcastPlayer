package app.podcastplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.discovery.GenreShare
import app.podcastplayer.core.discovery.Suggestion
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.data.Discovery
import app.podcastplayer.ui.components.Artwork

/** Colours for the taste bar, biggest genre first; the rest share the last one. */
@Composable
private fun tasteColors(): List<Color> = listOf(
    MaterialTheme.colorScheme.primary,
    Color(0xFF8F86FF),
    Color(0xFF3B8A6A),
    Color(0xFFC2643D),
    MaterialTheme.colorScheme.outlineVariant,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    page: Discovery.Page?,
    busy: Boolean,
    onLoad: (force: Boolean) -> Unit,
    onBack: () -> Unit,
    onOpen: (Suggestion) -> Unit,
    onSubscribe: (String) -> Unit,
    onDismiss: (String) -> Unit,
    hasPodcastIndexKey: Boolean,
) {
    LaunchedEffect(Unit) { onLoad(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Discover") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { IconButton(onClick = { onLoad(true) }, enabled = !busy) { Icon(Icons.Filled.Refresh, "Look again") } },
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (page == null) {
            if (!busy) EmptyState("Couldn't load Discover", "Check the connection and tap refresh.")
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { TasteCard(page.taste) }
            if (page.rows.isEmpty()) {
                item {
                    Text(
                        "No suggestions yet. They come from the shows you listen to most, so they fill in as you listen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            page.rows.forEach { row ->
                item(key = "t-${row.title}") {
                    Text(
                        row.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                    )
                }
                item(key = "r-${row.title}") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(row.items, key = { it.show.feedUrl }) { s ->
                            SuggestionCard(s, onOpen = { onOpen(s) }, onSubscribe = { onSubscribe(s.show.feedUrl) }, onDismiss = { onDismiss(s.show.feedUrl) })
                        }
                    }
                }
            }
            item {
                val notes = buildList {
                    if (page.failed.isNotEmpty()) add("Couldn't reach: ${page.failed.joinToString()}.")
                    if (!hasPodcastIndexKey) add("Some shows recommend others by id only; add a free Podcast Index key in Settings to see those too.")
                    add("+ subscribes. ✕ means not interested: that show won't be suggested again.")
                }
                Text(
                    notes.joinToString(" "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TasteCard(taste: List<GenreShare>) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "What you actually listen to (last 90 days, by time)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (taste.isEmpty()) {
                Text(
                    "Fills in once you've listened for a bit and your feeds have been refreshed.",
                    style = MaterialTheme.typography.bodySmall,
                )
                return@Column
            }
            val colors = tasteColors()
            val shown = taste.take(4)
            val rest = 1f - shown.sumOf { it.share.toDouble() }.toFloat()
            Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                shown.forEachIndexed { i, g -> Box(Modifier.weight(g.share.coerceAtLeast(0.001f)).fillMaxSize().background(colors[i])) }
                if (rest > 0.005f) Box(Modifier.weight(rest).fillMaxSize().background(colors.last()))
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                shown.forEachIndexed { i, g ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(colors[i]))
                        Spacer(Modifier.width(4.dp))
                        Text("${g.genre} ${(g.share * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(s: Suggestion, onOpen: () -> Unit, onSubscribe: () -> Unit, onDismiss: () -> Unit) {
    Column(Modifier.width(118.dp).clickable(onClick = onOpen)) {
        Box {
            Artwork(s.show.imageUrl, 118.dp, corner = 10.dp)
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp),
            ) {
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Not interested", Modifier.size(16.dp)) }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(34.dp),
            ) {
                IconButton(onClick = onSubscribe) { Icon(Icons.Filled.Add, "Subscribe", tint = MaterialTheme.colorScheme.primary) }
            }
        }
        Text(
            s.show.title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            s.reason,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A quick look at a suggested show: what it's about and its latest episodes. */
@Composable
fun ShowPreviewDialog(
    suggestion: Suggestion?,
    parsed: ParsedPodcast?,
    onSubscribe: () -> Unit,
    onDismissShow: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(parsed?.title ?: suggestion?.show?.title ?: "Loading…", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            if (parsed == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val about = remember(parsed) {
                    parsed.description?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim() }.orEmpty()
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Artwork(parsed.imageUrl ?: suggestion?.show?.imageUrl, 64.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            parsed.author?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                            suggestion?.reason?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                            parsed.categories.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    if (about.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(about, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis)
                    }
                    val latest = parsed.episodes.sortedByDescending { it.publishedAtMillis ?: 0 }.take(5)
                    if (latest.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("Latest episodes", style = MaterialTheme.typography.titleSmall)
                        latest.forEach { e ->
                            val mins = e.durationSeconds?.let { " · ${it / 60}m" }.orEmpty()
                            Text("• ${e.title}$mins", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSubscribe, enabled = parsed != null) { Text("Subscribe") } },
        dismissButton = {
            Row {
                TextButton(onClick = onDismissShow) { Text("Not interested") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        },
    )
}
