package app.podcastplayer.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.library.EpisodeFilter
import app.podcastplayer.core.library.EpisodeFilters
import app.podcastplayer.core.library.EpisodeState
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.data.isSubscribed
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.AddedBadges
import app.podcastplayer.ui.components.EpisodeRow
import app.podcastplayer.ui.components.EpisodeSwipe
import app.podcastplayer.ui.components.LocalTranscriptStatus
import app.podcastplayer.ui.components.SwipeSetup
import app.podcastplayer.ui.components.SelectionAction
import app.podcastplayer.ui.components.SelectionTopBar
import app.podcastplayer.data.TranscriptStatus

private val filterLabels = linkedMapOf(
    EpisodeFilter.ALL to "All",
    EpisodeFilter.UNPLAYED to "Unplayed",
    EpisodeFilter.IN_PROGRESS to "In progress",
    EpisodeFilter.PLAYED to "Played",
    EpisodeFilter.FAVOURITES to "Favourites",
    EpisodeFilter.DOWNLOADED to "Downloaded",
    EpisodeFilter.HAS_TRANSCRIPT to "Has transcript",
)

/**
 * Every episode of one podcast, with played / unplayed status, so the gaps
 * can be found and queued. Long-press starts multi-select.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastScreen(
    podcast: PodcastEntity?,
    /** Null while they're still being read. */
    episodes: List<EpisodeEntity>?,
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onPlay: (Long) -> Unit,
    onPlayNext: (List<Long>) -> Unit,
    onPlayLast: (List<Long>) -> Unit,
    onSetPlayed: (List<Long>, Boolean) -> Unit,
    onDownload: (List<Long>) -> Unit,
    onOpenSettings: () -> Unit,
    onAddToPlaylist: (List<Long>) -> Unit = {},
    swipe: SwipeSetup? = null,
    /** Subscribes to a show that's only here for an episode picked from guest search. */
    onSubscribe: () -> Unit = {},
) {
    // Still there on the way back from an episode, like the place in the list.
    var filter by rememberSaveable { mutableStateOf(EpisodeFilter.ALL) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val transcripts = LocalTranscriptStatus.current
    fun hasTranscript(id: Long) = transcripts[id] == TranscriptStatus.DONE

    val shown = remember(episodes, filter, newestFirst, transcripts) {
        episodes.orEmpty()
            .filter {
                EpisodeFilters.matches(
                    filter,
                    EpisodeState(it.played, it.positionMs, it.favourite, it.downloadState == DownloadState.DONE, hasTranscript(it.id)),
                )
            }
            .let { if (newestFirst) it else it.reversed() }
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty()) {
            TopAppBar(
                title = { Text(podcast?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { newestFirst = !newestFirst }) {
                        Icon(Icons.Filled.SwapVert, if (newestFirst) "Showing newest first" else "Showing oldest first")
                    }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Podcast settings") }
                },
            )
        } else {
            val ids = shown.filter { it.id in selected }.map { it.id }.let { if (newestFirst) it.reversed() else it }
            fun act(label: String, icon: ImageVector, run: () -> Unit) = SelectionAction(label, icon) { run(); selected = emptySet() }
            SelectionTopBar(
                count = ids.size,
                onClear = { selected = emptySet() },
                // Most-used first; whatever doesn't fit the screen width goes into the overflow menu.
                actions = listOf(
                    act("Play next", Icons.Filled.VerticalAlignTop) { onPlayNext(ids) },
                    act("Add to Up Next", Icons.AutoMirrored.Filled.PlaylistAdd) { onPlayLast(ids) },
                    act("Download", Icons.Filled.Download) { onDownload(ids) },
                    act("Mark played", Icons.Filled.Done) { onSetPlayed(ids, true) },
                    act("Add to playlist", Icons.AutoMirrored.Filled.QueueMusic) { onAddToPlaylist(ids) },
                    act("Mark unplayed", Icons.Filled.RemoveDone) { onSetPlayed(ids, false) },
                    SelectionAction("Select all shown", Icons.Filled.DoneAll) { selected = shown.map { it.id }.toSet() },
                ),
            )
        }

        // The list waits for its episodes: drawn short first, it would forget the place it was at.
        if (episodes == null) return
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                if (podcast != null) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(podcast.imageUrl, 88.dp)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(podcast.title, style = MaterialTheme.typography.titleMedium)
                            podcast.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            val unplayed = episodes.count { !it.played }
                            val transcribed = episodes.count { hasTranscript(it.id) }
                            val pending = episodes.count { transcripts[it.id] == TranscriptStatus.QUEUED || transcripts[it.id] == TranscriptStatus.WORKING }
                            Text(
                                listOfNotNull(
                                    "${episodes.size} episodes",
                                    "$unplayed unplayed",
                                    "$transcribed transcribed".takeIf { transcribed > 0 },
                                    "$pending transcript${if (pending == 1) "" else "s"} queued".takeIf { pending > 0 },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            podcast.lastRefreshError?.let {
                                Text("Last refresh failed: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    PodcastAbout(podcast, onSubscribe)
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    filterLabels.forEach { (f, label) ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(label) })
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }
            if (shown.isEmpty()) {
                item { Text("Nothing here.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(shown, key = { it.id }) { e ->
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
                        badges = { AddedBadges(e.id, swipe) },
                    )
                }
            }
        }
    }
}

/** The show's own description (with its links), website, and a Subscribe button if not subscribed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PodcastAbout(podcast: PodcastEntity, onSubscribe: () -> Unit) {
    val linkColor = MaterialTheme.colorScheme.primary
    val about = remember(podcast.description) {
        podcast.description?.takeIf { it.isNotBlank() }?.let { d ->
            AnnotatedString.fromHtml(
                if ('<' in d) d else d.replace("\n", "<br>"),
                linkStyles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
            )
        }
    }
    var expanded by remember(podcast.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        if (!podcast.isSubscribed) {
            Text(
                "You're not subscribed. Only episodes you picked from guest search are here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onSubscribe, modifier = Modifier.padding(vertical = 8.dp)) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Subscribe")
            }
        }
        if (about != null) {
            Text(
                about,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (about != null) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Less" else "More about the show") }
            }
            podcast.link?.takeIf { it.startsWith("http") }?.let { url ->
                TextButton(onClick = { runCatching { uri.openUri(url) } }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null); Spacer(Modifier.width(6.dp)); Text("Website")
                }
            }
        }
    }
}
