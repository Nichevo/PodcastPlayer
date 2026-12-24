package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.discovery.GuestEpisode
import app.podcastplayer.core.discovery.GuestMatch
import app.podcastplayer.core.discovery.GuestSource
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.GuestFinder
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.Format

/** What to do with a guest-search result. Results not in the app yet are added when acted on. */
class GuestActions(
    val open: (GuestEpisode) -> Unit,
    val play: (GuestEpisode) -> Unit,
    val playNext: (GuestEpisode) -> Unit,
    val playLast: (GuestEpisode) -> Unit,
    val download: (GuestEpisode) -> Unit,
    val subscribe: (GuestEpisode) -> Unit,
)

/**
 * Episodes featuring a person, across every podcast: the ones already in the app first in each
 * group, then the rest of the podcast world. Grouped by how sure the match is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestScreen(
    initialName: String,
    results: GuestFinder.Results?,
    busy: Boolean,
    subscribedFeeds: Set<String>,
    onSearch: (String) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    actions: GuestActions,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val focus = remember { FocusRequester() }
    var opened by rememberSaveable(initialName) { mutableStateOf(false) }
    LaunchedEffect(initialName) {
        // Back from an episode: the results are still there, maybe for another name typed since.
        if (opened && results != null) return@LaunchedEffect
        opened = true
        if (name.isNotBlank()) onSearch(name) else runCatching { focus.requestFocus() }
    }
    var details by remember { mutableStateOf<GuestEpisode?>(null) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Find a guest") }, navigationIcon = { BackButton(onBack) })
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus),
            singleLine = true,
            placeholder = { Text("A person's name") },
            trailingIcon = { IconButton(onClick = { onSearch(name) }) { Icon(Icons.Filled.Search, "Search") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(name) }),
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))

        val r = results
        val note = when {
            r == null -> "Finds episodes with this person in your podcasts (guest tags, titles, show notes and " +
                "transcripts) and in every other podcast, so you can hear more from them."
            else -> buildString {
                val inLibrary = r.episodes.count { it.episodeId != null }
                append("${r.episodes.size} episodes")
                if (inLibrary > 0) append(", $inLibrary already in your app")
                append(". ")
                if (!r.usedPodcastIndex) append("Add a free Podcast Index key in Settings to also find episodes that list them as a guest.")
                if (r.failed.isNotEmpty()) append(" Couldn't reach ${r.failed.joinToString(" or ")}.")
            }
        }
        Text(
            note,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                .let { m -> if (r != null && !r.usedPodcastIndex) m.clickable(onClick = onOpenSettings) else m },
        )

        if (r != null) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                GuestMatch.entries.forEach { m ->
                    val group = r.episodes.filter { it.match == m }
                    if (group.isEmpty()) return@forEach
                    item(key = "h-$m") {
                        Text(
                            m.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                    itemsIndexed(group, key = { i, it -> "$m|$i|${it.audioUrl}" }) { _, g ->
                        GuestRow(
                            g = g,
                            subscribed = g.feedUrl in subscribedFeeds,
                            onClick = { if (g.episodeId != null) actions.open(g) else details = g },
                            actions = actions,
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    details?.let { g ->
        GuestDetailsDialog(g, subscribed = g.feedUrl in subscribedFeeds, actions = actions, onDismiss = { details = null })
    }
}

@Composable
private fun GuestRow(g: GuestEpisode, subscribed: Boolean, onClick: () -> Unit, actions: GuestActions) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(g.imageUrl, 52.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                g.podcastTitle + if (g.episodeId != null) " · In your app" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(g.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                facts(g),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        IconButton(onClick = { actions.play(g) }) { Icon(Icons.Filled.PlayArrow, "Play") }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val entries = listOfNotNull(
                    Triple("Play next", Icons.Filled.VerticalAlignTop, actions.playNext),
                    Triple("Play last", Icons.AutoMirrored.Filled.PlaylistAdd, actions.playLast),
                    Triple("Download", Icons.Filled.Download, actions.download),
                    Triple("Episode details", Icons.Filled.Info, actions.open),
                    if (subscribed) null else Triple("Subscribe to the podcast", Icons.Filled.Add, actions.subscribe),
                )
                entries.forEach { (label, icon, run) ->
                    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { menu = false; run(g) })
                }
            }
        }
    }
}

private fun facts(g: GuestEpisode): String = listOfNotNull(
    g.publishedAtMillis?.let { Format.date(it) }?.ifEmpty { null },
    g.durationSeconds?.let { Durations.short(it) },
    g.role?.replaceFirstChar { it.uppercase() },
    when (g.source) {
        GuestSource.LIBRARY -> null
        GuestSource.PODCAST_INDEX -> "Podcast Index"
        GuestSource.APPLE -> "Apple Podcasts"
    }.takeIf { g.episodeId == null },
).joinToString(" · ")

/** A result not in the app yet: its description and what can be done with it. */
@Composable
private fun GuestDetailsDialog(g: GuestEpisode, subscribed: Boolean, actions: GuestActions, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(g.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Artwork(g.imageUrl, 40.dp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(g.podcastTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(facts(g), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val text = remember(g.description) {
                    g.description?.let { d -> AnnotatedString.fromHtml(if ('<' in d) d else d.replace("\n", "<br>")) }
                }
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                    Text(text ?: AnnotatedString("No description."), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = { onDismiss(); actions.playNext(g) }) { Text("Play next") }
                    TextButton(onClick = { onDismiss(); actions.playLast(g) }) { Text("Play last") }
                }
                Row {
                    TextButton(onClick = { onDismiss(); actions.download(g) }) { Text("Download") }
                    TextButton(onClick = { onDismiss(); actions.open(g) }) { Text("Full details") }
                }
                if (!subscribed) {
                    TextButton(onClick = { onDismiss(); actions.subscribe(g) }) {
                        Icon(Icons.Filled.Podcasts, null); Spacer(Modifier.width(6.dp)); Text("Subscribe to the podcast")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); actions.play(g) }) { Text("Play") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
