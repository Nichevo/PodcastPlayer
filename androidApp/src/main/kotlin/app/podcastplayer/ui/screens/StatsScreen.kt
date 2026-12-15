package app.podcastplayer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.net.Uri
import app.podcastplayer.core.stats.EpisodeHistory
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.StatsReport
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.Durations

private enum class StatsRange(val label: String) { WEEK("7 days"), MONTH("30 days"), YEAR("This year"), ALL("All time") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    stats: ListeningStats?,
    error: String? = null,
    onRetry: () -> Unit = {},
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onOpenRecap: (Int) -> Unit,
    onExportCsv: (Uri) -> Unit,
    onOpenHistory: () -> Unit = {},
) {
    var range by rememberSaveable { mutableStateOf(StatsRange.WEEK) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(onExportCsv) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Listening stats") },
            navigationIcon = { BackButton(onBack) },
            actions = {
                IconButton(onClick = onOpenHistory) { Icon(Icons.Filled.History, "Listening history") }
                IconButton(onClick = { export.launch("podcastplayer-stats.zip") }) { Icon(Icons.Filled.FileDownload, "Export as CSV") }
            },
        )
        if (error != null) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Couldn't work out the stats", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) { Text("Try again") }
            }
        }
        if (stats == null) {
            if (error == null) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(
                        "Going through your listening history…",
                        Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            return
        }
        val report = remember(stats, range) {
            when (range) {
                StatsRange.WEEK -> stats.lastDays(7)
                StatsRange.MONTH -> stats.lastDays(30)
                StatsRange.YEAR -> stats.year(LocalDates.civil(stats.today).year)
                StatsRange.ALL -> stats.report()
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatsRange.entries.forEach { r -> FilterChip(selected = r == range, onClick = { range = r }, label = { Text(r.label) }) }
                }
            }
            if (report.isEmpty) {
                item {
                    Text(
                        "Nothing yet for this period. Everything you play is recorded, so stats fill in as you listen.",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                reportItems(report, stats, onOpenEpisode)
            }
            val years = stats.years
            if (years.isNotEmpty()) {
                item {
                    SectionTitle("Yearly recaps")
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        years.forEach { y ->
                            OutlinedButton(onClick = { onOpenRecap(y) }) {
                                Icon(Icons.Filled.AutoAwesome, null)
                                Spacer(Modifier.width(6.dp))
                                Text("$y")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.reportItems(report: StatsReport, stats: ListeningStats, onOpenEpisode: (Long) -> Unit) {
    val t = report.totals
    item { Headline(report) }
    item {
        TileGrid(
            listOf(
                "Finished" to "${t.episodesFinished}",
                "Streak" to "${report.streaks.current} ${if (report.streaks.current == 1) "day" else "days"}",
                "Dropped" to "${t.episodesAbandoned}",
                "Passed over" to "${t.episodesDismissed}",
                "Ads skipped" to if (t.adsSkipped > 0) "${t.adsSkipped} · ${StatsText.duration(t.adsSkippedMs)}" else "0",
                "Longest streak" to "${report.streaks.longest} days",
            )
        )
    }
    item {
        SectionTitle(if (report.days.size > 60) "By week" else "By day")
        DayBars(report)
    }
    if (report.podcasts.any { it.listenedMs > 0 }) {
        item { SectionTitle("Top podcasts") }
        val top = report.podcasts.filter { it.listenedMs > 0 }.take(10)
        val max = top.maxOf { it.listenedMs }.coerceAtLeast(1)
        top.forEach { p ->
            item {
                BarRow(
                    label = p.title,
                    value = StatsText.duration(p.listenedMs),
                    detail = buildList {
                        add("${p.episodesHeard} heard")
                        if (p.finished > 0) add("${p.finished} finished")
                        if (p.abandoned > 0) add("${p.abandoned} dropped")
                        add(StatsText.speed(p.averageSpeed))
                    }.joinToString(" · "),
                    fraction = p.listenedMs.toFloat() / max,
                )
            }
        }
    }
    item {
        SectionTitle("When you listen")
        MiniBars(report.byHour, labels = listOf("0", "6", "12", "18", "23"), labelAt = listOf(0, 6, 12, 18, 23))
        Spacer(Modifier.height(12.dp))
        MiniBars(report.byWeekday, labels = listOf("M", "T", "W", "T", "F", "S", "S"), labelAt = (0..6).toList())
    }
    item {
        SectionTitle("How you listen")
        val total = report.totals.listenedMs.coerceAtLeast(1)
        report.byOutput.entries.sortedByDescending { it.value }.forEach { (o, ms) ->
            BarRow(StatsText.output(o), "${ms * 100 / total}%", StatsText.duration(ms), ms.toFloat() / total)
        }
        Spacer(Modifier.height(6.dp))
        report.bySpeed.entries.sortedByDescending { it.value }.take(5).forEach { (s, ms) ->
            BarRow("At ${StatsText.speed(s)}", "${ms * 100 / total}%", StatsText.duration(ms), ms.toFloat() / total)
        }
    }
    if (report.byDevice.isNotEmpty()) item {
        SectionTitle("By device")
        val total = report.totals.listenedMs.coerceAtLeast(1)
        report.byDevice.take(12).forEach { d ->
            BarRow(
                label = StatsText.device(d),
                value = "${d.listenedMs * 100 / total}%",
                detail = listOf(
                    StatsText.duration(d.listenedMs),
                    "${d.episodes} episode" + if (d.episodes == 1) "" else "s",
                    "${d.days} day" + if (d.days == 1) "" else "s",
                    "avg ${StatsText.speed(d.averageSpeed)}",
                ).joinToString(" · "),
                fraction = d.listenedMs.toFloat() / total,
            )
        }
    }
    episodeList("Stood out", report.standouts, onOpenEpisode) { h ->
        buildList {
            if (h.info?.favourite == true) add("★ favourite")
            if (h.clips > 0) add("${h.clips} clips")
            if (h.skipBacks > 0) add("rewound ${h.skipBacks}×")
            if (h.transcriptSeeks > 0) add("transcript ${h.transcriptSeeks}×")
        }.joinToString(" · ")
    }
    episodeList("Finished", report.finished, onOpenEpisode) { h ->
        "${StatsText.duration(h.listenedMs)} at ${StatsText.speed(if (h.listenedMs > 0) h.audioMs.toFloat() / h.listenedMs else 1f)}"
    }
    episodeList("Dropped part-way", report.abandoned, onOpenEpisode) { h ->
        "Stopped at ${Durations.clock(h.furthestMs / 1000)}" + (h.fractionHeard?.let { " (${(it * 100).toInt()}%)" } ?: "")
    }
    episodeList("Passed over", report.dismissed, onOpenEpisode) { h ->
        h.droppedAt?.let { "Removed ${StatsText.date(LocalDates.epochDay(it, stats.zone))}" }.orEmpty()
    }
}

private fun LazyListScope.episodeList(title: String, list: List<EpisodeHistory>, onOpen: (Long) -> Unit, detail: (EpisodeHistory) -> String) {
    if (list.isEmpty()) return
    item { SectionTitle(title + if (list.size > 10) " (${list.size})" else "") }
    list.take(10).forEach { h ->
        item {
            Column(
                Modifier.fillMaxWidth().clickable(enabled = h.info != null && h.info?.podcastId != null) { onOpen(h.episodeId) }
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(h.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(h.podcastTitle, detail(h)).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Headline(report: StatsReport) {
    val t = report.totals
    Card(
        Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Listened", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                StatsText.duration(t.listenedMs),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                "${StatsText.duration(t.audioMs)} of audio · saved ${StatsText.duration(t.savedBySpeedMs)} at ${StatsText.speed(t.averageSpeed)} on average",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            val days = report.days.size
            if (days > 1) {
                Text(
                    "${StatsText.duration(t.listenedMs / days)} a day · listened on ${t.daysListened} of $days days",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun TileGrid(tiles: List<Pair<String, String>>) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) ->
                    Card(Modifier.weight(1f)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Time per day (or per week for long ranges) as bars, with the first and last dates under them. */
@Composable
private fun DayBars(report: StatsReport) {
    val weekly = report.days.size > 60
    val values: List<Long> = if (weekly) {
        report.days.groupBy { LocalDates.weekStart(it.epochDay) }.toSortedMap().values.map { w -> w.sumOf { it.listenedMs } }
    } else {
        report.days.map { it.listenedMs }
    }
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Most: ${StatsText.duration(max)}" + if (weekly) " in a week" else " in a day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(120.dp).padding(top = 4.dp)) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val w = (slot * 0.7f).coerceAtLeast(1f)
            values.forEachIndexed { i, v ->
                val h = size.height * v / max
                val x = i * slot + (slot - w) / 2
                drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 4))
                if (v > 0) drawRoundRect(bar, Offset(x, size.height - h), Size(w, h), CornerRadius(w / 4))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(shortDate(report.fromDay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(shortDate(report.toDay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun shortDate(epochDay: Long): String {
    val d = LocalDates.civil(epochDay)
    return "${d.day} ${LocalDates.monthNames[d.month - 1].take(3)}"
}

@Composable
private fun MiniBars(values: List<Long>, labels: List<String>, labelAt: List<Int>) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.secondary
    Column(Modifier.padding(horizontal = 16.dp)) {
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val slot = size.width / values.size
            val w = slot * 0.7f
            values.forEachIndexed { i, v ->
                val h = (size.height * v / max).coerceAtLeast(if (v > 0) 2f else 0f)
                drawRoundRect(bar, Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(w / 4))
            }
        }
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth()) {
                values.indices.forEach { i ->
                    val idx = labelAt.indexOf(i)
                    Text(
                        if (idx >= 0) labels[idx] else "",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun BarRow(label: String, value: String, detail: String, fraction: Float) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(MaterialTheme.colorScheme.primary))
        }
        if (detail.isNotEmpty()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
