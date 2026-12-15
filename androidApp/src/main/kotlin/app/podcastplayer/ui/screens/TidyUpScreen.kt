package app.podcastplayer.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.discovery.ShowInterest
import app.podcastplayer.core.discovery.ShowInterests
import app.podcastplayer.core.discovery.TidyReason
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.data.PodcastWithCounts
import app.podcastplayer.ui.components.Artwork

private enum class TidyTab(val label: String) { NEVER("Never played"), RARELY("Rarely"), KEPT("Kept") }

/** Shows suggested for removal: tick some, then unsubscribe or stop their downloads in one go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TidyUpScreen(
    podcasts: List<PodcastWithCounts>,
    interests: Map<Long, ShowInterest>?,
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onUnsubscribe: (List<Long>) -> Unit,
    onStopDownloads: (List<Long>) -> Unit,
    onKeep: (Long) -> Unit,
    onUnkeep: (Long) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(TidyTab.NEVER) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf(false) }
    val now = remember(interests) { System.currentTimeMillis() }
    val byTab = remember(podcasts, interests) {
        val withI = podcasts.mapNotNull { p -> interests?.get(p.podcast.id)?.let { p to it } }
        mapOf(
            TidyTab.NEVER to withI.filter { it.second.tidy == TidyReason.NEVER },
            TidyTab.RARELY to withI.filter { it.second.tidy == TidyReason.RARELY },
            TidyTab.KEPT to withI.filter { it.second.keptUntil != null },
        ).mapValues { (_, l) -> l.sortedByDescending { it.first.downloadedBytes } }
    }
    val shown = byTab[tab].orEmpty()
    val chosen = shown.filter { it.first.podcast.id in selected }
    val ctx = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Shows you never play") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TidyTab.entries.forEach { t ->
                FilterChip(
                    selected = tab == t,
                    onClick = { tab = t; selected = emptySet() },
                    label = { Text("${t.label} (${byTab[t].orEmpty().size})") },
                )
            }
        }
        if (interests == null) {
            EmptyState("Working it out…", "Looking through your listening history.")
            return
        }
        if (shown.isEmpty()) {
            EmptyState(
                when (tab) {
                    TidyTab.KEPT -> "Nothing kept"
                    else -> "Nothing to tidy"
                },
                when (tab) {
                    TidyTab.NEVER -> "A show lands here when it has had nothing played for ${ShowInterests.WINDOW_DAYS} days " +
                        "(or since you started using this app), after at least ${ShowInterests.MIN_TRACKED_DAYS} days of history."
                    TidyTab.RARELY -> "A show lands here when you play less than 1 in 7 of its new episodes and nothing in the last month."
                    TidyTab.KEPT -> "Shows you keep are left off the list for 6 months."
                },
            )
            return
        }
        Text(
            when (tab) {
                TidyTab.NEVER -> "Nothing played in the last ${ShowInterests.WINDOW_DAYS} days. Bars show episodes played per month over the last year."
                TidyTab.RARELY -> "You skip most new episodes. Bars show episodes played per month over the last year."
                TidyTab.KEPT -> "Left off the suggestions until the date shown."
            } + " Unsubscribing deletes downloads but keeps your history and stats.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.first.podcast.id }) { (p, i) ->
                val id = p.podcast.id
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(id) }.padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (tab != TidyTab.KEPT) {
                        Checkbox(checked = id in selected, onCheckedChange = { selected = if (it) selected + id else selected - id })
                    } else Spacer(Modifier.width(8.dp))
                    Artwork(p.podcast.imageUrl, 56.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.podcast.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            facts(p, i, now, Formatter.formatShortFileSize(ctx, p.downloadedBytes)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Sparkline(i.monthly)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            if (tab == TidyTab.KEPT) {
                                OutlinedButton(onClick = { onUnkeep(id) }) { Text("Stop keeping") }
                            } else {
                                OutlinedButton(onClick = { onKeep(id); selected = selected - id }) { Text("Keep") }
                                if (p.podcast.autoDownload || p.downloadedBytes > 0) {
                                    OutlinedButton(onClick = { onStopDownloads(listOf(id)) }) { Text("Stop downloads") }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
        if (tab != TidyTab.KEPT) {
            Surface(tonalElevation = 2.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val freed = chosen.sumOf { it.first.downloadedBytes }
                    Text(
                        if (chosen.isEmpty()) "Tick shows to act on several" else "${chosen.size} selected · frees ${Formatter.formatShortFileSize(ctx, freed)}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (chosen.isEmpty()) {
                        TextButton(onClick = { selected = shown.map { it.first.podcast.id }.toSet() }) { Text("Select all") }
                    } else {
                        TextButton(onClick = { onStopDownloads(chosen.map { it.first.podcast.id }); selected = emptySet() }) { Text("Stop downloads") }
                        Button(onClick = { confirm = true }) { Text("Unsubscribe") }
                    }
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Unsubscribe from ${chosen.size} ${if (chosen.size == 1) "show" else "shows"}?") },
            text = { Text("Their downloads are deleted. What you listened to stays in your history and stats.") },
            confirmButton = {
                TextButton(onClick = {
                    onUnsubscribe(chosen.map { it.first.podcast.id })
                    selected = emptySet()
                    confirm = false
                }) { Text("Unsubscribe") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

private fun ago(at: Long, now: Long): String {
    val days = ((now - at) / LocalDates.DAY_MS).toInt()
    return when {
        days < 1 -> "today"
        days < 14 -> "$days days ago"
        days < 60 -> "${days / 7} weeks ago"
        else -> "${days / 30} months ago"
    }
}

private fun facts(p: PodcastWithCounts, i: ShowInterest, now: Long, size: String) = buildAnnotatedString {
    if (i.lastHeardAt == null) {
        append("Subscribed ${ago(p.podcast.subscribedAt, now).removeSuffix(" ago")} · ")
        withStyle(SpanStyle(color = Color(0xFFB3261E))) { append("never played") }
    } else {
        append("Last played ${ago(i.lastHeardAt!!, now)} · ${i.heard} heard")
    }
    i.playRate?.takeIf { i.lastHeardAt != null }?.let { append(" · ${i.recentHeard} of last ${i.recentReleased}") }
    append("\n${i.newSinceLastHeard} new since")
    if (p.downloadedBytes > 0) append(" · $size downloaded")
    i.keptUntil?.let { append("\nKept until ${java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it))}") }
}

/** Episodes heard per month over the last year, oldest first. */
@Composable
private fun Sparkline(monthly: List<Int>) {
    val max = (monthly.maxOrNull() ?: 0).coerceAtLeast(1)
    Row(Modifier.padding(top = 5.dp).height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        monthly.forEach { n ->
            Box(
                Modifier.width(9.dp).height(if (n == 0) 3.dp else (4 + 10 * n / max).dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (n == 0) MaterialTheme.colorScheme.outlineVariant else Color(0xFF8F86FF)),
            )
        }
    }
}
