package app.podcastplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.stats.HistoryDay
import app.podcastplayer.core.stats.HistoryEntry
import app.podcastplayer.core.stats.HistoryFilter
import app.podcastplayer.core.stats.HistorySitting
import app.podcastplayer.core.stats.ListeningHistory
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.ui.ListenAgain
import app.podcastplayer.ui.components.AddedBadges
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.EpisodeSwipe
import app.podcastplayer.ui.components.SwipeSetup

/**
 * Listening history as a diary: each day's total and a 24-hour strip of when you listened, then every
 * episode heard that day with each sitting's start and end time, length, the part covered, speed and output.
 * Finished episodes can be queued again from the start; part-way ones resumed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    stats: ListeningStats?,
    error: String?,
    onRetry: () -> Unit,
    /** Podcast artwork by podcast id. */
    artwork: Map<Long, String?>,
    swipe: SwipeSetup?,
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onListenAgain: (Long, ListenAgain) -> Unit,
    onAddToPlaylist: (Long) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun stopSearching() { searching = false; query = "" }
    BackHandler(enabled = searching) { stopSearching() }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                if (searching) {
                    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { focus.requestFocus() } }
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Episode or podcast") },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                } else {
                    Text("History")
                }
            },
            navigationIcon = { BackButton(onBack) },
            actions = {
                if (searching) {
                    IconButton(onClick = { stopSearching() }) { Icon(Icons.Filled.Close, "Stop searching") }
                } else {
                    IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search history") }
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistoryFilter.entries.forEach { f -> FilterChip(selected = f == filter, onClick = { filter = f }, label = { Text(f.label) }) }
        }
        if (error != null && stats == null) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Couldn't read the listening history", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) { Text("Try again") }
            }
            return
        }
        if (stats == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val days = remember(stats, filter, query) { ListeningHistory.days(stats, filter, query) }
        if (days.isEmpty()) {
            Text(
                if (filter == HistoryFilter.ALL && query.isBlank()) "Nothing played yet. Everything you listen to shows up here, with when and for how long."
                else "Nothing matches.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }
        if (swipe != null) {
            Text(
                swipe.hint(),
                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            days.forEach { day ->
                item(key = "day-${day.epochDay}") { DayHeader(day, stats) }
                items(day.entries, key = { "e-${day.epochDay}-${it.episodeId}" }) { e ->
                    EpisodeSwipe(e.episodeId, swipe, enabled = e.history.info?.podcastId != null) {
                        HistoryRow(
                            entry = e,
                            artworkUrl = e.history.info?.podcastId?.let { artwork[it] },
                            swipe = swipe,
                            onOpen = { onOpenEpisode(e.episodeId) },
                            onResume = { onResume(e.episodeId) },
                            onListenAgain = { onListenAgain(e.episodeId, it) },
                            onAddToPlaylist = { onAddToPlaylist(e.episodeId) },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DayHeader(day: HistoryDay, stats: ListeningStats) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                dayTitle(day.epochDay, stats.today),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                buildList {
                    add("${StatsText.duration(day.listenedMs)} listened")
                    if (day.audioMs > day.listenedMs + 60_000) add("${StatsText.duration(day.audioMs)} of audio")
                }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        DayStrip(day.spans)
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            listOf("12am", "6am", "noon", "6pm", "12am").forEachIndexed { i, s ->
                Text(
                    s,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    textAlign = when (i) {
                        0 -> androidx.compose.ui.text.style.TextAlign.Start
                        4 -> androidx.compose.ui.text.style.TextAlign.End
                        else -> androidx.compose.ui.text.style.TextAlign.Center
                    },
                )
            }
        }
    }
}

/** When in the day there was listening: a 24-hour bar with a block per sitting. */
@Composable
private fun DayStrip(spans: List<Pair<Int, Int>>) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val block = MaterialTheme.colorScheme.secondary
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val r = CornerRadius(4.dp.toPx())
        drawRoundRect(track, cornerRadius = r)
        val day = 24f * 60
        spans.forEach { (from, to) ->
            val x = size.width * from / day
            // At least 3dp wide, so a few minutes still shows.
            val w = maxOf(size.width * (to - from) / day, 3.dp.toPx())
            drawRoundRect(block, topLeft = Offset(x, 0f), size = Size(minOf(w, size.width - x), size.height), cornerRadius = r)
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    artworkUrl: String?,
    swipe: SwipeSetup?,
    onOpen: () -> Unit,
    onResume: () -> Unit,
    onListenAgain: (ListenAgain) -> Unit,
    onAddToPlaylist: () -> Unit,
) {
    val h = entry.history
    val exists = h.info?.podcastId != null
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(enabled = exists, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Artwork(artworkUrl, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.podcastTitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(h.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            h.fractionHeard?.let { f ->
                LinearProgressIndicator(
                    progress = { if (h.outcome == EpisodeOutcome.FINISHED) 1f else f },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).height(4.dp).clip(CircleShape),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
            Text(stateLine(entry), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            entry.sittings.forEach { s -> SittingLine(s) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { AddedBadges(entry.episodeId, swipe) }
        }
        if (exists) {
            Spacer(Modifier.width(8.dp))
            if (h.outcome == EpisodeOutcome.FINISHED) AgainButton(onListenAgain, onAddToPlaylist)
            else RoundAction(Icons.Filled.PlayArrow, "Resume", onResume)
        }
    }
}

@Composable
private fun stateLine(entry: HistoryEntry) = buildAnnotatedString {
    val h = entry.history
    val strong = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    val finishedAt = entry.finishedAt
    when {
        finishedAt != null -> {
            withStyle(strong) { append("Finished") }
            append(" ${clockOf(finishedAt)}")
        }
        h.outcome == EpisodeOutcome.FINISHED -> withStyle(strong) { append("Finished later") }
        else -> {
            append("Stopped at ")
            withStyle(strong) { append(Durations.clock(entry.sittings.last().toMs / 1000)) }
            h.info?.durationMs?.takeIf { it > 0 }?.let { d ->
                append(" of ${Durations.clock(d / 1000)}")
                append(" · ${(entry.sittings.last().toMs * 100 / d).coerceIn(0, 100)}%")
            }
        }
    }
    append(" · ${StatsText.duration(entry.audioMs)} in ${StatsText.duration(entry.listenedMs)}")
}

/** "8:02 am – 8:16 am · 14m · 0:00 → 28:20 · 2x · Car" */
@Composable
private fun SittingLine(s: HistorySitting) {
    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary))
        Spacer(Modifier.width(6.dp))
        Text(
            buildList {
                add("${ListeningHistory.clock(s.start.minuteOfDay)} – ${ListeningHistory.clock(s.end.minuteOfDay)}")
                add(StatsText.duration(s.listenedMs))
                add("${Durations.clock(s.fromMs / 1000)} → ${Durations.clock(s.toMs / 1000)}")
                add(StatsText.speed(s.speed))
                (s.devices.firstOrNull() ?: s.outputs.firstOrNull()?.let { StatsText.output(it) })?.let { add(it) }
            }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AgainButton(onListenAgain: (ListenAgain) -> Unit, onAddToPlaylist: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundAction(Icons.Filled.Replay, "Again") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Play now from start") },
                leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                onClick = { open = false; onListenAgain(ListenAgain.NOW) },
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Play next")
                        Text("Top of Up Next, from the start", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, null) },
                onClick = { open = false; onListenAgain(ListenAgain.NEXT) },
            )
            DropdownMenuItem(
                text = { Text("Add to end of Up Next") },
                leadingIcon = { Icon(Icons.Filled.VerticalAlignBottom, null) },
                onClick = { open = false; onListenAgain(ListenAgain.LAST) },
            )
            DropdownMenuItem(
                text = { Text("Add to playlist…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                onClick = { open = false; onAddToPlaylist() },
            )
        }
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(56.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

private fun dayTitle(epochDay: Long, today: Long): String = when (epochDay) {
    today -> "Today"
    today - 1 -> "Yesterday"
    else -> {
        val c = LocalDates.civil(epochDay)
        val dow = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[LocalDates.dayOfWeek(epochDay) - 1]
        val month = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[c.month - 1]
        val year = if (c.year != LocalDates.civil(today).year) " ${c.year}" else ""
        "$dow $month ${c.day}$year"
    }
}

/** Local clock time of a moment, in the phone's time zone. */
private fun clockOf(utcMillis: Long): String {
    val local = utcMillis + java.util.TimeZone.getDefault().getOffset(utcMillis)
    return ListeningHistory.clock(((local.mod(LocalDates.DAY_MS)) / 60_000).toInt())
}
