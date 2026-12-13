package app.podcastplayer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.rules.Conditions
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.PlayState
import app.podcastplayer.data.PodcastEntity

private val playStateLabels = listOf(
    PlayState.NOT_FINISHED to "Not finished",
    PlayState.UNPLAYED to "Unplayed",
    PlayState.IN_PROGRESS to "In progress",
    PlayState.PLAYED to "Played",
    PlayState.ANY to "Any",
)

/** Edits the "which episodes" part of a smart playlist or an auto-add rule. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConditionsEditor(
    c: EpisodeConditions,
    onChange: (EpisodeConditions) -> Unit,
    podcasts: List<PodcastEntity>,
    showPlayState: Boolean,
) {
    var picking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FieldLabel("From")
        val chosen = podcasts.filter { it.id in c.podcastIds }
        OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                when {
                    c.podcastIds.isEmpty() -> "All podcasts"
                    chosen.size == 1 -> chosen.first().title
                    else -> "${chosen.size} podcasts: " + chosen.joinToString(", ") { it.title }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showPlayState) {
            FieldLabel("Status")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                playStateLabels.forEach { (state, label) ->
                    FilterChip(selected = c.playState == state, onClick = { onChange(c.copy(playState = state)) }, label = { Text(label) })
                }
            }
        }

        FieldLabel("Length in minutes")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("At least", c.minMinutes, Modifier.weight(1f)) { onChange(c.copy(minMinutes = it)) }
            NumberField("At most", c.maxMinutes, Modifier.weight(1f)) { onChange(c.copy(maxMinutes = it)) }
        }
        NumberField("Released in the last … days", c.maxAgeDays, Modifier.fillMaxWidth()) { onChange(c.copy(maxAgeDays = it)) }

        KeywordField("Title or notes contain any of", c.keywords) { onChange(c.copy(keywords = it)) }
        KeywordField("Title contains none of", c.excludeKeywords) { onChange(c.copy(excludeKeywords = it)) }

        ToggleRow("Downloaded only", c.downloadedOnly) { onChange(c.copy(downloadedOnly = it)) }
        ToggleRow("Favourites only", c.favouritesOnly) { onChange(c.copy(favouritesOnly = it)) }
        ToggleRow("Include trailers and bonus episodes", c.includeTrailersAndBonus) { onChange(c.copy(includeTrailersAndBonus = it)) }
    }

    if (picking) {
        PodcastPicker(
            podcasts = podcasts,
            selected = c.podcastIds.toSet(),
            onDone = { onChange(c.copy(podcastIds = it.toList())); picking = false },
            onDismiss = { picking = false },
        )
    }
}

@Composable
fun FieldLabel(text: String) = Text(text, style = MaterialTheme.typography.labelLarge)

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A whole-number field where empty means "no limit". */
@Composable
fun NumberField(label: String, value: Int?, modifier: Modifier = Modifier, onChange: (Int?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            val digits = t.filter { it.isDigit() }.take(5)
            text = digits
            onChange(digits.toIntOrNull())
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun KeywordField(label: String, words: List<String>, onChange: (List<String>) -> Unit) {
    var text by remember { mutableStateOf(words.joinToString(", ")) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(Conditions.parseKeywords(it)) },
        label = { Text(label) },
        supportingText = { Text("Separate with commas") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun PodcastPicker(
    podcasts: List<PodcastEntity>,
    selected: Set<Long>,
    onDone: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf(selected) }
    var search by remember { mutableStateOf("") }
    val shown = podcasts.sortedBy { it.title.lowercase() }.filter { search.isBlank() || it.title.contains(search.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (chosen.isEmpty()) "All podcasts" else "${chosen.size} chosen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(search, { search = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.id }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { chosen = if (p.id in chosen) chosen - p.id else chosen + p.id },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = p.id in chosen, onCheckedChange = { chosen = if (it) chosen + p.id else chosen - p.id })
                            Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(chosen) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = { chosen = emptySet() }) { Text("Clear (all podcasts)") } },
    )
}
