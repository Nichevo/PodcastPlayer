package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** How an episode from the history should be played again. */
enum class Again { RESUME, NOW, NEXT, LAST }

/**
 * Listening history as a diary (from the phone's listening log, which includes what was played
 * here): each day's total and a 24-hour strip, then every episode heard that day with each
 * sitting's times, length, the part covered, speed and output.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(
    stats: ListeningStats?,
    error: String?,
    note: String?,
    onRetry: () -> Unit,
    artwork: (feedUrl: String) -> String?,
    onOpenEpisode: (Long) -> Unit,
    onPlay: (Long, Again) -> Unit,
    /** YouTube videos (not podcast episodes) watched on this PC. */
    videoWatches: List<VideoWatch> = emptyList(),
    onWatchVideo: (String) -> Unit = {},
) {
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    var showVideos by remember { mutableStateOf(true) }
    var showPodcasts by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        // Title and search on one line, the filters below (they wrap): all on one line, they
        // didn't fit beside the episode pane and were squeezed into broken words.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("History", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(16.dp))
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search episodes or shows") }, modifier = Modifier.width(280.dp).typing())
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("Podcasts", showPodcasts) { showPodcasts = !showPodcasts }
            Toggle("YouTube videos", showVideos) { showVideos = !showVideos }
            Spacer(Modifier.width(8.dp))
            HistoryFilter.entries.forEach { f ->
                Toggle(if (f == HistoryFilter.FAVOURITES) "★ Starred" else f.label, f == filter) { filter = f }
            }
        }
        note?.let { Text(it, color = Quiet, fontSize = 12.sp) }
        if (error != null && stats == null && (videoWatches.isEmpty() || !showVideos)) {
            Text("Couldn't read the listening history", color = Color(0xFFB3261E), modifier = Modifier.padding(top = 12.dp))
            Text(error, color = Quiet, fontSize = 13.sp)
            OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) { Text("Try again") }
            return@Column
        }
        if (stats == null && (videoWatches.isEmpty() || !showVideos)) {
            Text("Loading the history from the phone…", color = Quiet, modifier = Modifier.padding(top = 12.dp))
            return@Column
        }
        val podcastDays = remember(stats, filter, query, showPodcasts) {
            if (stats == null || !showPodcasts) emptyList() else ListeningHistory.days(stats, filter, query)
        }.associateBy { it.epochDay }
        // YouTube videos only match "All" and "Finished" (they have no stars).
        val videoDays = remember(videoWatches, filter, query, showVideos) {
            val q = query.trim()
            if (!showVideos || filter == HistoryFilter.FAVOURITES) emptyMap()
            else videoWatches.filter { w ->
                (q.isEmpty() || w.title.contains(q, true) || w.channel.contains(q, true)) &&
                    (filter != HistoryFilter.FINISHED || w.finished) && (filter != HistoryFilter.PART_WAY || !w.finished)
            }.groupBy { localDay(it.startedAt) }
        }
        val today = stats?.today ?: localDay(System.currentTimeMillis())
        val allDays = (podcastDays.keys + videoDays.keys).sortedDescending()
        if (allDays.isEmpty()) {
            Text(if (filter == HistoryFilter.ALL && query.isBlank()) "Nothing played yet." else "Nothing matches.", color = Quiet, modifier = Modifier.padding(top = 12.dp))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            allDays.forEach { dayNo ->
                val day = podcastDays[dayNo]
                val vids = videoDays[dayNo].orEmpty()
                val videoMs = vids.sumOf { it.endedAt - it.startedAt }
                item(key = "day-$dayNo") {
                    if (day != null && stats != null) DayHeader(day, stats, videoMs)
                    else Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                        Text(dayTitle(dayNo, today), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = Accent)
                        Text("${StatsText.duration(videoMs)} of YouTube", fontSize = 12.sp, color = Quiet)
                    }
                }
                // Podcasts and videos together, most recent first.
                val rows: List<Pair<Long, Any>> = (day?.entries.orEmpty().map { it.lastAt to it } + vids.map { it.endedAt to it }).sortedByDescending { it.first }
                items(rows, key = { (_, r) -> if (r is HistoryEntry) "e-$dayNo-${r.episodeId}" else "v-$dayNo-${(r as VideoWatch).key}-${r.startedAt}" }) { (_, r) ->
                    if (r is HistoryEntry) HistoryRow(r, artwork(r.history.info?.feedUrl.orEmpty()), onOpen = { onOpenEpisode(r.episodeId) }, onPlay = { onPlay(r.episodeId, it) })
                    else VideoWatchRow(r as VideoWatch) { onWatchVideo(r.key) }
                }
            }
        }
    }
}

@Composable
fun Toggle(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.sp,
        color = if (on) Color.White else Indigo,
        // Never wrapped: squeezed into a narrow space, a label broke into a column of letters.
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Accent else Soft).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

private fun localDay(ms: Long): Long = Math.floorDiv(ms + java.util.TimeZone.getDefault().getOffset(ms), LocalDates.DAY_MS)

@Composable
private fun VideoWatchRow(w: VideoWatch, onWatch: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onWatch).padding(10.dp), verticalAlignment = Alignment.Top) {
        ArtworkBox(w.thumb, 52.dp, Lavender)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("▶ YouTube · " + w.channel, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(w.title.ifBlank { "YouTube video" }, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            w.durationMs?.takeIf { it > 0 }?.let { d ->
                LinearProgressIndicator(
                    progress = { if (w.finished) 1f else (w.toMs.toFloat() / d).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(0.6f).padding(vertical = 5.dp).height(4.dp).clip(CircleShape),
                    color = Lavender, trackColor = Soft,
                )
            }
            Text(
                listOf(
                    "${clockOf(w.startedAt)} – ${clockOf(w.endedAt)}",
                    StatsText.duration(w.endedAt - w.startedAt),
                    "${Durations.clock(w.fromMs / 1000)} → ${Durations.clock(w.toMs / 1000)}",
                ).joinToString(" · ") + if (w.finished) " · Finished" else "",
                color = Quiet, fontSize = 12.sp,
            )
        }
        TextButton(onClick = onWatch) { Text(if (w.finished) "↻ Watch again" else "▶ Resume") }
    }
}

@Composable
private fun DayHeader(day: HistoryDay, stats: ListeningStats, videoMs: Long = 0) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(dayTitle(day.epochDay, stats.today), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = Accent)
            Text(
                buildList {
                    add("${StatsText.duration(day.listenedMs)} listened")
                    if (day.audioMs > day.listenedMs + 60_000) add("${StatsText.duration(day.audioMs)} of audio")
                    if (videoMs > 60_000) add("${StatsText.duration(videoMs)} of YouTube")
                }.joinToString(" · "),
                fontSize = 12.sp, color = Quiet,
            )
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val r = CornerRadius(4.dp.toPx())
            drawRoundRect(Soft, cornerRadius = r)
            val total = 24f * 60
            day.spans.forEach { (from, to) ->
                val x = size.width * from / total
                val w = maxOf(size.width * (to - from) / total, 3.dp.toPx())
                drawRoundRect(Lavender, topLeft = Offset(x, 0f), size = Size(minOf(w, size.width - x), size.height), cornerRadius = r)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("12am", "6am", "noon", "6pm", "12am").forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp, color = Quiet) }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, artworkUrl: String?, onOpen: () -> Unit, onPlay: (Again) -> Unit) {
    val h = entry.history
    val known = h.info?.feedUrl?.isNotBlank() == true
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = known, onClick = onOpen).padding(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ArtworkBox(artworkUrl, 52.dp, Lavender)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.podcastTitle, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(h.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            h.fractionHeard?.let { f ->
                LinearProgressIndicator(
                    progress = { if (h.outcome == EpisodeOutcome.FINISHED) 1f else f },
                    modifier = Modifier.fillMaxWidth(0.6f).padding(vertical = 5.dp).height(4.dp).clip(CircleShape),
                    color = Lavender, trackColor = Soft,
                )
            }
            Text(stateLine(entry), color = Quiet, fontSize = 12.sp)
            entry.sittings.forEach { SittingLine(it) }
        }
        if (known) {
            if (h.outcome == EpisodeOutcome.FINISHED) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }) { Text("↻ Again") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text("Play now from the start") }, onClick = { open = false; onPlay(Again.NOW) })
                        DropdownMenuItem(text = { Text("Play next (from the start)") }, onClick = { open = false; onPlay(Again.NEXT) })
                        DropdownMenuItem(text = { Text("Add to end of Up Next") }, onClick = { open = false; onPlay(Again.LAST) })
                    }
                }
            } else TextButton(onClick = { onPlay(Again.RESUME) }) { Text("▶ Resume") }
        }
    }
}

private fun stateLine(entry: HistoryEntry): String {
    val h = entry.history
    val finishedAt = entry.finishedAt
    val first = when {
        finishedAt != null -> "Finished ${clockOf(finishedAt)}"
        h.outcome == EpisodeOutcome.FINISHED -> "Finished later"
        else -> buildString {
            append("Stopped at ${Durations.clock(entry.sittings.last().toMs / 1000)}")
            h.info?.durationMs?.takeIf { it > 0 }?.let { d ->
                append(" of ${Durations.clock(d / 1000)} · ${(entry.sittings.last().toMs * 100 / d).coerceIn(0, 100)}%")
            }
        }
    }
    return "$first · ${StatsText.duration(entry.audioMs)} in ${StatsText.duration(entry.listenedMs)}"
}

@Composable
private fun SittingLine(s: HistorySitting) {
    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(7.dp).clip(CircleShape).background(Lavender))
        Spacer(Modifier.width(6.dp))
        Text(
            buildList {
                add("${ListeningHistory.clock(s.start.minuteOfDay)} – ${ListeningHistory.clock(s.end.minuteOfDay)}")
                add(StatsText.duration(s.listenedMs))
                add("${Durations.clock(s.fromMs / 1000)} → ${Durations.clock(s.toMs / 1000)}")
                add(StatsText.speed(s.speed))
                (s.devices.firstOrNull() ?: s.outputs.firstOrNull()?.let { StatsText.output(it) })?.let { add(it) }
            }.joinToString(" · "),
            fontSize = 12.sp, color = Quiet,
        )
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

private fun clockOf(utcMillis: Long): String {
    val local = utcMillis + java.util.TimeZone.getDefault().getOffset(utcMillis)
    return ListeningHistory.clock(((local.mod(LocalDates.DAY_MS)) / 60_000).toInt())
}
