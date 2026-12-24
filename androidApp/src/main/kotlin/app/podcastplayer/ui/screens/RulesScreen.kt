package app.podcastplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.InsertAt
import app.podcastplayer.core.rules.PlayState
import app.podcastplayer.core.rules.PlaylistSort
import app.podcastplayer.core.rules.RuleAction
import app.podcastplayer.core.rules.RuleTarget
import app.podcastplayer.core.rules.SmartPlaylistQuery
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.PlaylistEntity
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.ui.components.ConditionsEditor
import app.podcastplayer.ui.components.EpisodeRow
import app.podcastplayer.ui.components.FieldLabel
import app.podcastplayer.ui.components.NumberField
import app.podcastplayer.ui.components.ToggleRow
import kotlinx.coroutines.delay
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** The auto-add rules, in priority order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
    rules: List<AutoAddRule>,
    podcasts: List<PodcastEntity>,
    playlists: List<PlaylistEntity>,
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onNew: () -> Unit,
    onToggle: (Long, Boolean) -> Unit,
    onMove: (Long, Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Auto-add rules") },
            navigationIcon = { BackButton(onBack) },
            actions = { IconButton(onClick = onNew) { Icon(Icons.Filled.Add, "New rule") } },
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(
                    "Rules look at new episodes each time feeds refresh, and add the ones that match to Up Next or a playlist. " +
                        "When two rules send an episode to the same place, the higher rule decides where it goes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                if (rules.isEmpty()) {
                    TextButton(onClick = onNew, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Create your first rule") }
                }
                HorizontalDivider()
            }
            items(rules, key = { it.id }) { r ->
                ListItem(
                    headlineContent = { Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(RuleText.describe(r, podcasts, playlists), maxLines = 3, overflow = TextOverflow.Ellipsis) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                IconButton(onClick = { onMove(r.id, true) }, enabled = r != rules.first()) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                                IconButton(onClick = { onMove(r.id, false) }, enabled = r != rules.last()) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                            }
                            Switch(checked = r.enabled, onCheckedChange = { onToggle(r.id, it) })
                        }
                    },
                    modifier = Modifier.clickable { onOpen(r.id) },
                )
            }
        }
    }
}

object RuleText {
    fun describe(r: AutoAddRule, podcasts: List<PodcastEntity>, playlists: List<PlaylistEntity>): String {
        val parts = conditions(r.conditions, podcasts)
        val a = r.action
        val where = when (a.target) {
            RuleTarget.UP_NEXT -> "Up Next"
            RuleTarget.PLAYLIST -> playlists.firstOrNull { it.id == a.playlistId }?.name ?: "a deleted playlist"
        }
        val action = (if (a.insertAt == InsertAt.TOP) "top of " else "end of ") + where +
            (a.expireAfterDays?.let { ", expires after $it days" } ?: "")
        return parts.joinToString(" · ") + " → " + action
    }

    fun conditions(c: EpisodeConditions, podcasts: List<PodcastEntity>): List<String> = buildList {
        val chosen = podcasts.filter { it.id in c.podcastIds }
        add(
            when {
                c.podcastIds.isEmpty() -> "Any podcast"
                chosen.size == 1 -> chosen.first().title
                else -> "${chosen.size} podcasts"
            }
        )
        when {
            c.minMinutes != null && c.maxMinutes != null -> add("${c.minMinutes}–${c.maxMinutes} min")
            c.minMinutes != null -> add("${c.minMinutes}+ min")
            c.maxMinutes != null -> add("up to ${c.maxMinutes} min")
        }
        c.maxAgeDays?.let { add("last $it days") }
        if (c.keywords.isNotEmpty()) add("mentions " + c.keywords.joinToString(" or ") { "\"$it\"" })
        if (c.excludeKeywords.isNotEmpty()) add("not " + c.excludeKeywords.joinToString(", ") { "\"$it\"" })
        if (c.downloadedOnly) add("downloaded")
        if (c.favouritesOnly) add("favourites")
    }
}

/** Keeps changes that aren't saved yet while another screen is on top, such as the player. */
private fun <T> editSaver(serializer: KSerializer<T>): Saver<T, String> =
    Saver(save = { Json.encodeToString(serializer, it) }, restore = { Json.decodeFromString(serializer, it) })

private val ruleSaver = editSaver(AutoAddRule.serializer())
private val querySaver = editSaver(SmartPlaylistQuery.serializer())

/** Asked on the way out of an editor with changes that aren't saved. Tapping beside it goes on editing. */
@Composable
private fun UnsavedChangesDialog(canSave: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save your changes?") },
        confirmButton = { TextButton(onClick = { onDismiss(); onSave() }, enabled = canSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onDismiss(); onDiscard() }) { Text("Discard") } },
    )
}

/** Create or change an auto-add rule, with a live preview of what it would catch. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RuleEditorScreen(
    initial: AutoAddRule,
    podcasts: List<PodcastEntity>,
    playlists: List<PlaylistEntity>,
    preview: suspend (AutoAddRule) -> List<EpisodeWithPodcast>,
    onSave: (AutoAddRule) -> Unit,
    onDelete: (() -> Unit)?,
    onBack: () -> Unit,
) {
    var rule by rememberSaveable(stateSaver = ruleSaver) { mutableStateOf(initial) }
    var matches by remember { mutableStateOf<List<EpisodeWithPodcast>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(rule.conditions) {
        delay(300)
        matches = preview(rule)
    }
    val manual = playlists.filter { !it.smart }
    val a = rule.action
    val canSave = a.target == RuleTarget.UP_NEXT || a.playlistId != null
    fun save() = onSave(rule.copy(name = rule.name.trim().ifEmpty { "Rule" }))

    BackHandler(enabled = rule != initial) { leaving = true }
    if (leaving) UnsavedChangesDialog(canSave, onSave = { save() }, onDiscard = onBack, onDismiss = { leaving = false })

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (initial.id == 0L) "New rule" else "Edit rule") },
            navigationIcon = { BackButton { if (rule != initial) leaving = true else onBack() } },
            actions = { TextButton(onClick = { save() }, enabled = canSave) { Text("Save") } },
        )
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(rule.name, { rule = rule.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ToggleRow("Rule is on", rule.enabled) { rule = rule.copy(enabled = it) }

                    Text("When a new episode…", style = MaterialTheme.typography.titleMedium)
                    ConditionsEditor(rule.conditions, { rule = rule.copy(conditions = it) }, podcasts, showPlayState = false)

                    Text("…then add it to", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = a.target == RuleTarget.UP_NEXT,
                            onClick = { rule = rule.copy(action = a.copy(target = RuleTarget.UP_NEXT, playlistId = null)) },
                            label = { Text("Up Next") },
                        )
                        manual.forEach { p ->
                            FilterChip(
                                selected = a.target == RuleTarget.PLAYLIST && a.playlistId == p.id,
                                onClick = { rule = rule.copy(action = a.copy(target = RuleTarget.PLAYLIST, playlistId = p.id)) },
                                label = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                    if (manual.isEmpty()) {
                        Text(
                            "To send episodes to a playlist instead, create a playlist on the Playlists tab first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FieldLabel("Where")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = a.insertAt == InsertAt.TOP, onClick = { rule = rule.copy(action = a.copy(insertAt = InsertAt.TOP)) }, label = { Text("At the top") })
                        FilterChip(selected = a.insertAt == InsertAt.BOTTOM, onClick = { rule = rule.copy(action = a.copy(insertAt = InsertAt.BOTTOM)) }, label = { Text("At the end") })
                    }
                    NumberField("Remove if not started after … days", a.expireAfterDays, Modifier.fillMaxWidth()) {
                        rule = rule.copy(action = a.copy(expireAfterDays = it?.takeIf { d -> d > 0 }))
                    }
                    Text(
                        "Counted from the release date. Leave empty to keep episodes until you play or remove them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val m = matches
                    Text(
                        when {
                            m == null -> "Checking recent episodes…"
                            m.isEmpty() -> "Would not have caught anything released in the last 30 days"
                            else -> "Would have caught ${m.size}${if (m.size >= 50) "+" else ""} episodes released in the last 30 days"
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            items(matches.orEmpty().take(20), key = { it.episode.id }) { item ->
                EpisodeRow(item.episode, selected = false, onClick = {}, onLongClick = {}, onPlay = {}, showArtworkUrl = item.artworkUrl, subtitle = item.podcastTitle)
            }
            if (onDelete != null) {
                item {
                    TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }, modifier = Modifier.padding(vertical = 16.dp)) {
                        Text(if (confirmDelete) "Tap again to delete this rule" else "Delete rule", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

private val sortLabels = listOf(
    PlaylistSort.NEWEST_FIRST to "Newest",
    PlaylistSort.OLDEST_FIRST to "Oldest",
    PlaylistSort.SHORTEST_FIRST to "Shortest",
    PlaylistSort.LONGEST_FIRST to "Longest",
)

/** Create or change a smart playlist, showing what it matches as you edit. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SmartPlaylistEditorScreen(
    isNew: Boolean,
    initialName: String,
    initialQuery: SmartPlaylistQuery,
    podcasts: List<PodcastEntity>,
    preview: suspend (SmartPlaylistQuery) -> List<EpisodeWithPodcast>,
    onSave: (String, SmartPlaylistQuery) -> Unit,
    onDelete: (() -> Unit)?,
    onBack: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var query by rememberSaveable(stateSaver = querySaver) { mutableStateOf(initialQuery) }
    var matches by remember { mutableStateOf<List<EpisodeWithPodcast>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        delay(300)
        matches = preview(query)
    }
    val changed = name != initialName || query != initialQuery
    fun save() = onSave(name.trim().ifEmpty { "Smart playlist" }, query)

    BackHandler(enabled = changed) { leaving = true }
    if (leaving) UnsavedChangesDialog(canSave = true, onSave = { save() }, onDiscard = onBack, onDismiss = { leaving = false })

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (isNew) "New smart playlist" else "Edit smart playlist") },
            navigationIcon = { BackButton { if (changed) leaving = true else onBack() } },
            actions = { TextButton(onClick = { save() }) { Text("Save") } },
        )
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ConditionsEditor(query.conditions, { query = query.copy(conditions = it) }, podcasts, showPlayState = true)
                    FieldLabel("Order")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sortLabels.forEach { (sort, label) ->
                            FilterChip(selected = query.sort == sort, onClick = { query = query.copy(sort = sort) }, label = { Text(label) })
                        }
                    }
                    NumberField("Show at most … episodes", query.limit, Modifier.fillMaxWidth()) { query = query.copy(limit = it?.takeIf { n -> n > 0 }) }
                    val m = matches
                    Text(
                        when {
                            m == null -> "Checking…"
                            m.isEmpty() -> "Nothing matches right now"
                            else -> "${m.size} episodes match right now"
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            items(matches.orEmpty().take(20), key = { it.episode.id }) { item ->
                EpisodeRow(item.episode, selected = false, onClick = {}, onLongClick = {}, onPlay = {}, showArtworkUrl = item.artworkUrl, subtitle = item.podcastTitle)
            }
            if (onDelete != null) {
                item {
                    TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }, modifier = Modifier.padding(vertical = 16.dp)) {
                        Text(if (confirmDelete) "Tap again to delete this playlist" else "Delete smart playlist", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** A fresh rule's starting point: unplayed new episodes to the end of Up Next. */
fun newRule() = AutoAddRule(name = "", conditions = EpisodeConditions(playState = PlayState.UNPLAYED), action = RuleAction())
