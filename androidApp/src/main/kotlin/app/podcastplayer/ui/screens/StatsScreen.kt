package app.podcastplayer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.BookHistory
import app.podcastplayer.core.books.BookStats
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicStats
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.stats.EpisodeHistory
import app.podcastplayer.core.stats.Habits
import app.podcastplayer.core.stats.ListeningInsights
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.MilestoneKind
import app.podcastplayer.core.stats.MonthTotal
import app.podcastplayer.core.stats.Period
import app.podcastplayer.core.stats.PeriodKind
import app.podcastplayer.core.stats.Periods
import app.podcastplayer.core.stats.Rhythm
import app.podcastplayer.core.stats.ShareOverTime
import app.podcastplayer.core.stats.ShowTrend
import app.podcastplayer.core.stats.StatsReport
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.LocalDates
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val RANGE_LABELS = mapOf(PeriodKind.WEEK to "Week", PeriodKind.MONTH to "Month", PeriodKind.YEAR to "Year", PeriodKind.ALL to "All time")
private val STATS_TABS = listOf("Overview", "Rhythm", "Shows", "Habits")
private const val BOOKS_TAB = "Books"
private const val MUSIC_TAB = "Music"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    stats: ListeningStats?,
    error: String? = null,
    onRetry: () -> Unit = {},
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onOpenRecap: (Int) -> Unit,
    /** Audiobooks get a tab of their own, if there are any. */
    books: BookHistory = BookHistory(),
    onOpenBook: (String) -> Unit = {},
    /** Music too: what was played, on the phone and the PC. */
    music: List<MusicDay> = emptyList(),
    songs: Map<String, Song> = emptyMap(),
    startOnMusic: Boolean = false,
    onExportCsv: (Uri) -> Unit,
    onOpenHistory: () -> Unit = {},
) {
    var kind by rememberSaveable { mutableStateOf(PeriodKind.MONTH) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val tabs = STATS_TABS + listOfNotNull(BOOKS_TAB.takeIf { books.books.isNotEmpty() }, MUSIC_TAB.takeIf { music.isNotEmpty() || songs.isNotEmpty() })
    var picked by rememberSaveable { mutableStateOf(if (startOnMusic) MUSIC_TAB else STATS_TABS[0]) }
    val tab = tabs.indexOf(picked).coerceAtLeast(0)
    val onBooks = tabs[tab] == BOOKS_TAB
    val onMusic = tabs[tab] == MUSIC_TAB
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
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
            tabs.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { picked = title }, text = { Text(title, maxLines = 1) })
            }
        }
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
        val insights = remember(stats) { ListeningInsights(stats) }
        val period = remember(stats, kind, offset) { Periods.of(kind, offset, stats.today) }
        val from = period.fromDay ?: stats.firstDay ?: period.toDay
        val report = remember(stats, period) { stats.report(period.fromDay, period.toDay) }
        val previous = remember(stats, period) { Periods.previous(period, stats.today)?.let { stats.report(it.fromDay, it.toDay) } }
        val bookReport = remember(books, period, onBooks) { if (onBooks) BookStats.report(books, period, stats.zone) else null }
        val bookPrevious = remember(books, period, onBooks) { if (onBooks) Periods.previous(period, stats.today)?.let { BookStats.report(books, it, stats.zone) } else null }
        val musicReport = remember(music, songs, period, onMusic) { if (onMusic) MusicStats.report(music, songs, period) else null }
        val musicPrevious = remember(music, songs, period, onMusic) { if (onMusic) Periods.previous(period, stats.today)?.let { MusicStats.report(music, songs, it) } else null }
        val firstDay = if (onBooks) BookStats.firstDay(books, stats.zone) else if (onMusic) music.minOfOrNull { it.day } else stats.firstDay
        val canGoBack = period.fromDay != null && (firstDay ?: stats.today) < period.fromDay!!

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PeriodKind.entries.forEach { k ->
                        FilterChip(selected = k == kind, onClick = { kind = k; offset = 0 }, label = { Text(RANGE_LABELS.getValue(k)) })
                    }
                }
                if (kind != PeriodKind.ALL) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { offset-- }, enabled = canGoBack) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier")
                        }
                        Text(
                            period.label,
                            Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        IconButton(onClick = { offset++ }, enabled = offset < 0) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later")
                        }
                    }
                }
            }
            if (musicReport != null) musicItems(music, musicReport, musicPrevious, period, stats.today)
            else if (bookReport != null) bookItems(books, bookReport, bookPrevious, period, stats, onOpenBook)
            else if (report.isEmpty) {
                item {
                    Text(
                        "Nothing yet for this period. Everything you play is recorded, so stats fill in as you listen.",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                when (tab) {
                    0 -> overviewItems(report, previous, period, insights, stats, onOpenEpisode)
                    1 -> rhythmItems(insights.rhythm(from, period.toDay))
                    2 -> showsItems(report, insights, from, period.toDay, stats)
                    else -> habitsItems(report, insights, from, period.toDay, stats)
                }
            }
            if (tab == 0) {
                val years = stats.years
                if (years.isNotEmpty()) {
                    item {
                        SectionTitle("Yearly recaps")
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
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
}

// ---------------------------------------------------------------- Overview

private fun LazyListScope.overviewItems(
    report: StatsReport,
    previous: StatsReport?,
    period: Period,
    insights: ListeningInsights,
    stats: ListeningStats,
    onOpenEpisode: (Long) -> Unit,
) {
    val t = report.totals
    item { Headline(report, previous, period) }
    item {
        when (period.kind) {
            PeriodKind.MONTH -> {
                SectionTitle("Every day", "darker = more")
                MonthCalendar(report)
            }
            PeriodKind.YEAR -> {
                SectionTitle("Every day", "darker = more")
                YearGrid(report, period)
            }
            else -> {
                SectionTitle(if (report.days.size > 60) "By week" else "By day")
                DayBars(report)
            }
        }
    }
    item {
        val (months, highlight) = when (period.kind) {
            PeriodKind.ALL -> insights.months.takeLast(36) to Periods.monthIndex(stats.today)
            PeriodKind.YEAR -> insights.monthsEnding(period.endDay, 12) to Periods.monthIndex(period.toDay)
            else -> insights.monthsEnding(period.toDay, 12) to Periods.monthIndex(period.toDay)
        }
        if (months.any { it.listenedMs > 0 }) {
            SectionTitle("Month by month", "dashed = your average")
            MonthBars(months, highlight, currentMonth = Periods.monthIndex(stats.today))
        }
    }
    item {
        TileGrid(
            listOf(
                "Finished" to "${t.episodesFinished}",
                "Streak" to "${report.streaks.current} ${if (report.streaks.current == 1) "day" else "days"}",
                "Dropped" to "${t.episodesAbandoned}",
                "Passed over" to "${t.episodesDismissed}",
                "Ads skipped" to if (t.adsSkipped > 0) "${t.adsSkipped} · ${StatsText.duration(t.adsSkippedMs)}" else "0",
                "Clips saved" to "${t.clipsSaved}",
            )
        )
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

@Composable
private fun Headline(report: StatsReport, previous: StatsReport?, period: Period) {
    val t = report.totals
    val on = MaterialTheme.colorScheme.onPrimary
    Card(
        Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Listened", style = MaterialTheme.typography.labelLarge, color = on.copy(alpha = 0.85f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(StatsText.duration(t.listenedMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = on)
                val before = previous?.totals?.listenedMs ?: 0
                if (before > 0 && period.previousLabel != null) {
                    val pct = ((t.listenedMs - before) * 100 / before).toInt()
                    Text(
                        (if (pct >= 0) "▲ " else "▼ ") + "${abs(pct)}% vs ${period.previousLabel}",
                        Modifier.padding(start = 10.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Text(
                "${StatsText.duration(t.audioMs)} of audio at ${StatsText.speed(t.averageSpeed)} · saved ${StatsText.duration(t.savedBySpeedMs)}",
                style = MaterialTheme.typography.bodyMedium,
                color = on.copy(alpha = 0.9f),
            )
            val days = report.days.size
            if (days > 1) {
                Text(
                    "${StatsText.duration(t.listenedMs / days)} a day · listened on ${t.daysListened} of $days days" +
                        if (report.streaks.current > 1) " · ${report.streaks.current}-day streak" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = on.copy(alpha = 0.85f),
                )
            }
        }
    }
}

/** Shade for a value 0..1 on the single-hue heat scale; empty cells get the plain track colour. */
@Composable
private fun heatColors(): Pair<Color, Color> = MaterialTheme.colorScheme.let { lerp(it.surfaceVariant, it.primary, 0.08f) to it.primary }

private fun heat(low: Color, high: Color, v: Float): Color = lerp(low, high, 0.12f + 0.88f * v.coerceIn(0f, 1f))

@Composable
private fun MonthCalendar(report: StatsReport) {
    val (low, high) = heatColors()
    val track = MaterialTheme.colorScheme.surfaceContainer
    val max = (report.days.maxOfOrNull { it.listenedMs } ?: 0).coerceAtLeast(1)
    val first = report.days.firstOrNull()?.epochDay ?: return
    val lead = LocalDates.dayOfWeek(first) - 1
    val lastDay = Periods.monthBounds(Periods.monthIndex(first)).second
    val cells: List<Long?> = List(lead) { null } + (first..lastDay).toList()
    val byDay = report.days.associateBy { it.epochDay }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LocalDates.dayNames.forEach {
                Text(it.take(1), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).height(34.dp)) {
                        if (d != null) {
                            val ms = byDay[d]?.listenedMs
                            val v = (ms ?: 0).toFloat() / max
                            val color = when {
                                ms == null -> Color.Transparent // still to come
                                ms <= 0 -> track
                                else -> heat(low, high, v)
                            }
                            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(color).padding(4.dp)) {
                                Text(
                                    "${LocalDates.civil(d).day}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (ms != null && ms > 0 && v > 0.5f) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        val busiest = report.days.maxByOrNull { it.listenedMs }?.takeIf { it.listenedMs > 0 }
        if (busiest != null) {
            Text(
                "Most: ${StatsText.duration(busiest.listenedMs)} on ${shortDate(busiest.epochDay)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A year as a grid of days: one column per week, Monday at the top. */
@Composable
private fun YearGrid(report: StatsReport, period: Period) {
    val (low, high) = heatColors()
    val track = MaterialTheme.colorScheme.surfaceContainer
    val from = period.fromDay ?: return
    val start = LocalDates.weekStart(from)
    val weeks = ((period.endDay - start) / 7 + 1).toInt()
    val byDay = report.days.associateBy({ it.epochDay }, { it.listenedMs })
    val max = (byDay.values.maxOrNull() ?: 0).coerceAtLeast(1)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(Modifier.fillMaxWidth().height(110.dp).padding(horizontal = 16.dp)) {
        val gap = 1.5.dp.toPx()
        val cell = min((size.width - gap * weeks) / weeks, (size.height - 16.dp.toPx() - gap * 7) / 7)
        for (w in 0 until weeks) for (r in 0 until 7) {
            val d = start + w * 7 + r
            if (d < from || d > period.endDay) continue
            val ms = byDay[d]
            val color = when {
                ms == null -> continue
                ms <= 0 -> track
                else -> heat(low, high, ms.toFloat() / max)
            }
            drawRoundRect(color, Offset(w * (cell + gap), r * (cell + gap)), Size(cell, cell), CornerRadius(cell / 4))
        }
        for (m in 1..12) {
            val d = LocalDates.epochDay(app.podcastplayer.core.util.CivilDate(LocalDates.civil(from).year, m, 1))
            val w = ((d - start) / 7).toInt()
            if (m % 2 == 1) drawText(measurer, LocalDates.monthNames[m - 1].take(3), Offset(w * (cell + gap), 7 * (cell + gap) + 2.dp.toPx()), labelStyle)
        }
    }
}

@Composable
internal fun MonthBars(months: List<MonthTotal>, highlight: Int, currentMonth: Int) {
    val measurer = rememberTextMeasurer()
    val strong = MaterialTheme.colorScheme.primary
    val soft = lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary, 0.3f)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall
    // The average leaves out the month still running, and months before listening began.
    val complete = months.filter { it.index != currentMonth }.dropWhile { it.listenedMs == 0L }
    val avg = if (complete.isNotEmpty()) complete.sumOf { it.listenedMs } / complete.size else 0L
    val max = max(months.maxOf { it.listenedMs }, avg).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 16.dp)) {
        val top = 16.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        val h = bottom - top
        val slot = size.width / months.size
        val w = slot * 0.7f
        months.forEachIndexed { i, m ->
            val x = i * slot + (slot - w) / 2
            val bh = h * m.listenedMs / max
            val on = m.index == highlight
            if (m.listenedMs > 0) drawRoundRect(if (on) strong else soft, Offset(x, bottom - bh), Size(w, bh), CornerRadius(min(4.dp.toPx(), w / 3)))
            val every = if (months.size > 18) 3 else 1
            if (i % every == 0 || on) {
                val label = LocalDates.monthNames[m.month - 1].take(1)
                val tl = measurer.measure(label, labelStyle.copy(color = if (on) strong else muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal))
                drawText(tl, topLeft = Offset(x + w / 2 - tl.size.width / 2, bottom + 3.dp.toPx()))
            }
            if (on && m.listenedMs > 0) {
                val tl = measurer.measure(StatsText.hours(m.listenedMs).replace(" h", "h"), labelStyle.copy(color = strong, fontWeight = FontWeight.Bold))
                drawText(tl, topLeft = Offset((x + w / 2 - tl.size.width / 2).coerceIn(0f, size.width - tl.size.width), bottom - bh - tl.size.height))
            }
        }
        if (avg > 0) {
            val y = bottom - h * avg / max
            drawLine(muted, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            val tl = measurer.measure("avg ${StatsText.hours(avg).replace(" h", "h")}", labelStyle.copy(color = muted))
            drawText(tl, topLeft = Offset(0f, y - tl.size.height))
        }
    }
}

// ---------------------------------------------------------------- Rhythm

private fun LazyListScope.rhythmItems(r: Rhythm) {
    item {
        SectionTitle("Your listening day")
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ClockDial(r) }
    }
    item {
        SectionTitle("Hour by weekday", "darker = more")
        WeekGrid(r)
    }
    item {
        val cards = buildList {
            val w = r.peakWindowStart
            if (w != null) {
                val days = daysText(r.peakWindowDays)
                add(
                    "$days, ${clockHour(w)}–${clockHour(w + 2)}" to
                        "your busiest two hours" + (r.peakWindowOutput?.let { ", mostly on ${StatsText.output(it).lowercase()}" } ?: "")
                )
            }
            if (r.weekdayPerDayMs > 0 && r.weekendPerDayMs >= 0) {
                val pct = ((r.weekendPerDayMs - r.weekdayPerDayMs) * 100 / r.weekdayPerDayMs).toInt()
                val sit = if (r.weekdayMedianSittingMs != null && r.weekendMedianSittingMs != null) {
                    "sittings ${StatsText.duration(r.weekendMedianSittingMs!!)} vs ${StatsText.duration(r.weekdayMedianSittingMs!!)} on weekdays"
                } else {
                    "${StatsText.duration(r.weekendPerDayMs)} a day vs ${StatsText.duration(r.weekdayPerDayMs)}"
                }
                add("Weekends ${if (pct >= 0) "+" else "−"}${abs(pct)}%" to sit)
            }
            val bestDay = r.byWeekday.indices.maxByOrNull { r.byWeekday[it] }
            if (bestDay != null && r.byWeekday[bestDay] > 0) add(LocalDates.dayNames[bestDay] + "s" to "your biggest day of the week")
        }
        InsightCards(cards)
    }
    item {
        SectionTitle("By day of week")
        MiniBars(r.byWeekday, labels = listOf("M", "T", "W", "T", "F", "S", "S"), labelAt = (0..6).toList())
    }
}

private fun clockHour(h: Int): String = when (val x = h % 24) {
    0 -> "midnight"
    12 -> "noon"
    in 1..11 -> "$x am"
    else -> "${x - 12} pm"
}

private fun daysText(days: List<Int>): String {
    if (days.isEmpty()) return "Every day"
    if (days == (0..4).toList()) return "Weekdays"
    if (days == listOf(5, 6)) return "Weekends"
    if (days.size == 7) return "Every day"
    val short = days.map { LocalDates.dayNames[it].take(3) }
    val contiguous = days.zipWithNext().all { (a, b) -> b == a + 1 }
    return when {
        days.size == 1 -> LocalDates.dayNames[days[0]] + "s"
        contiguous && days.size >= 3 -> "${short.first()}–${short.last()}"
        else -> short.joinToString(", ")
    }
}

/** A 24-hour clock with a bar per hour, midnight at the top. */
@Composable
private fun ClockDial(r: Rhythm) {
    val (low, high) = heatColors()
    val ring = MaterialTheme.colorScheme.surfaceVariant
    val hub = MaterialTheme.colorScheme.surfaceContainer
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val big = MaterialTheme.typography.headlineSmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    val max = (r.byHour.maxOrNull() ?: 0).coerceAtLeast(1)
    Canvas(Modifier.size(300.dp)) {
        val c = Offset(size.width / 2, size.height / 2)
        val r1 = size.minDimension / 2 - 26.dp.toPx()
        val r0 = r1 * 0.45f
        drawCircle(ring, r1, c, style = Stroke(1.dp.toPx()))
        drawCircle(hub, r0, c)
        val gapAngle = 0.025f
        r.byHour.forEachIndexed { h, v ->
            if (v <= 0) return@forEachIndexed
            val frac = v.toFloat() / max
            val outer = r0 + 4.dp.toPx() + (r1 - r0 - 4.dp.toPx()) * frac
            val a0 = (h / 24f) * 2 * PI.toFloat() - PI.toFloat() / 2 + gapAngle
            val a1 = ((h + 1) / 24f) * 2 * PI.toFloat() - PI.toFloat() / 2 - gapAngle
            val inner = r0 + 3.dp.toPx()
            val path = Path().apply {
                moveTo(c.x + inner * cos(a0), c.y + inner * sin(a0))
                lineTo(c.x + outer * cos(a0), c.y + outer * sin(a0))
                arcTo(androidx.compose.ui.geometry.Rect(c, outer), Math.toDegrees(a0.toDouble()).toFloat(), Math.toDegrees((a1 - a0).toDouble()).toFloat(), false)
                lineTo(c.x + inner * cos(a1), c.y + inner * sin(a1))
                arcTo(androidx.compose.ui.geometry.Rect(c, inner), Math.toDegrees(a1.toDouble()).toFloat(), -Math.toDegrees((a1 - a0).toDouble()).toFloat(), false)
                close()
            }
            drawPath(path, heat(low, high, 0.15f + 0.85f * frac))
        }
        listOf(0 to "midnight", 6 to "6am", 12 to "noon", 18 to "6pm").forEach { (h, label) ->
            val a = (h / 24f) * 2 * PI.toFloat() - PI.toFloat() / 2
            val tl = measurer.measure(label, muted)
            val p = Offset(c.x + (r1 + 14.dp.toPx()) * cos(a), c.y + (r1 + 14.dp.toPx()) * sin(a))
            drawText(tl, topLeft = Offset(p.x - tl.size.width / 2, p.y - tl.size.height / 2))
        }
        r.peakHour?.let { h ->
            val t1 = measurer.measure(clockHour(h), big)
            val t2 = measurer.measure("busiest hour", muted)
            drawText(t1, topLeft = Offset(c.x - t1.size.width / 2, c.y - t1.size.height + 2.dp.toPx()))
            drawText(t2, topLeft = Offset(c.x - t2.size.width / 2, c.y + 2.dp.toPx()))
        }
    }
}

/** Seven rows (Monday first) of 24 hour cells. */
@Composable
private fun WeekGrid(r: Rhythm) {
    val (low, high) = heatColors()
    val track = MaterialTheme.colorScheme.surfaceContainer
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val max = (r.grid.maxOfOrNull { it.maxOrNull() ?: 0 } ?: 0).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(190.dp).padding(horizontal = 16.dp)) {
        val labelW = 34.dp.toPx()
        val gap = 2.dp.toPx()
        val cw = (size.width - labelW) / 24
        val ch = (size.height - 18.dp.toPx()) / 7
        r.grid.forEachIndexed { d, hours ->
            val tl = measurer.measure(LocalDates.dayNames[d].take(3), muted)
            drawText(tl, topLeft = Offset(0f, d * ch + (ch - gap - tl.size.height) / 2))
            hours.forEachIndexed { h, v ->
                val color = if (v <= 0) track else heat(low, high, v.toFloat() / max)
                drawRoundRect(color, Offset(labelW + h * cw, d * ch), Size(cw - gap, ch - gap), CornerRadius(3.dp.toPx()))
            }
        }
        listOf(0 to "12a", 6 to "6a", 12 to "12p", 18 to "6p").forEach { (h, label) ->
            drawText(measurer.measure(label, muted), topLeft = Offset(labelW + h * cw, 7 * ch + 2.dp.toPx()))
        }
    }
}

@Composable
private fun InsightCards(cards: List<Pair<String, String>>) {
    if (cards.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (title, body) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f))
                            .padding(10.dp)
                    ) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ---------------------------------------------------------------- Shows

/** Podcast colours, in fixed order: one per position in the chart, "Other" always neutral. */
@Composable
internal fun seriesColors(): List<Color> {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (dark) {
        listOf(Color(0xFF338CED), Color(0xFFE76624), Color(0xFF00A888), Color(0xFF9887EF), Color(0xFFD28E05))
    } else {
        listOf(Color(0xFF257DE0), Color(0xFFF47230), Color(0xFF00B894), Color(0xFF6A4CE2), Color(0xFFF2A600))
    }
}

@Composable
private fun trendColors(): Pair<Color, Color> {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return (if (dark) Color(0xFF6FDC8C) else Color(0xFF0B7A33)) to MaterialTheme.colorScheme.error
}

private fun LazyListScope.showsItems(report: StatsReport, insights: ListeningInsights, from: Long, to: Long, stats: ListeningStats) {
    val share = insights.shareOverTime(from, to)
    if (share.buckets.size >= 2 && share.series.isNotEmpty()) {
        item {
            SectionTitle("Who you've favoured", "share of time")
            ShareChart(share)
        }
    }
    val trends = insights.trends(to)
    if (trends.rising.isNotEmpty() || trends.fading.isNotEmpty()) {
        if (trends.rising.isNotEmpty()) {
            item { SectionTitle("Rising", "last ${trends.recentDays} days vs the ${trends.earlierDays / 30} months before") }
            trends.rising.forEach { t -> item { TrendRow(t, rising = true, stats) } }
        }
        if (trends.fading.isNotEmpty()) {
            item { SectionTitle("Fading", if (trends.rising.isEmpty()) "last ${trends.recentDays} days vs the ${trends.earlierDays / 30} months before" else null) }
            trends.fading.forEach { t -> item { TrendRow(t, rising = false, stats) } }
        }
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
}

/** Each podcast's share of every bucket, stacked to 100%, named at the right-hand end. */
@Composable
private fun ShareChart(share: ShareOverTime) {
    val colors = seriesColors()
    val other = lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary, 0.18f)
    val gapColor = MaterialTheme.colorScheme.background
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val shares = share.shares
    Canvas(Modifier.fillMaxWidth().height(230.dp).padding(horizontal = 16.dp)) {
        val labelW = 104.dp.toPx()
        val w = size.width - labelW - 8.dp.toPx()
        val h = size.height - 18.dp.toPx()
        val n = share.buckets.size
        val x = { i: Int -> i * w / (n - 1) }
        var lower = FloatArray(n)
        val mids = mutableListOf<Pair<Int, Float>>()
        share.series.forEachIndexed { j, s ->
            val upper = FloatArray(n) { i -> lower[i] + shares[i][j] }
            val path = Path().apply {
                moveTo(x(0), h - lower[0] * h)
                for (i in 1 until n) lineTo(x(i), h - lower[i] * h)
                for (i in n - 1 downTo 0) lineTo(x(i), h - upper[i] * h)
                close()
            }
            val color = if (s.isOther) other else colors[j % colors.size]
            drawPath(path, color)
            drawPath(path, gapColor, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
            mids += j to h - (lower[n - 1] + upper[n - 1]) / 2 * h
            lower = upper
        }
        // Names at the right, nudged apart so they never overlap.
        val lineH = 14.dp.toPx()
        val placed = mids.sortedBy { it.second }.map { it.first to it.second }.toMutableList()
        for (i in placed.indices) {
            val prev = if (i > 0) placed[i - 1].second else -lineH
            if (placed[i].second < prev + lineH) placed[i] = placed[i].first to prev + lineH
        }
        for (i in placed.indices.reversed()) {
            val limit = if (i < placed.lastIndex) placed[i + 1].second - lineH else h - lineH / 2
            if (placed[i].second > limit) placed[i] = placed[i].first to limit
        }
        placed.forEach { (j, y) ->
            val s = share.series[j]
            val tl = measurer.measure(s.title, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = labelW.toInt()))
            drawText(tl, topLeft = Offset(w + 8.dp.toPx(), y - tl.size.height / 2))
        }
        val every = max(1, (n + 11) / 12)
        share.buckets.forEachIndexed { i, b ->
            if (i % every != 0 && i != n - 1) return@forEachIndexed
            val label = if (b.label.length == 3 && n > 7) b.label.take(1) else b.label
            val tl = measurer.measure(label, muted)
            drawText(tl, topLeft = Offset((x(i) - tl.size.width / 2).coerceIn(0f, w - tl.size.width / 2), h + 3.dp.toPx()))
        }
    }
}

@Composable
private fun TrendRow(t: ShowTrend, rising: Boolean, stats: ListeningStats) {
    val (up, down) = trendColors()
    val color = if (rising) up else down
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = buildList {
                t.recentRank?.let { add("now #$it") }
                add("${pct(t.earlierShare)} → ${pct(t.recentShare)} of your time")
                if (!rising) t.lastHeardAt?.let { add("last heard ${StatsText.date(LocalDates.epochDay(it, stats.zone)).substringBeforeLast(' ')}") }
            }.joinToString(" · ")
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Canvas(Modifier.width(64.dp).height(28.dp).padding(horizontal = 4.dp)) {
            val max = (t.history.maxOrNull() ?: 0f).coerceAtLeast(0.01f)
            val step = size.width / (t.history.size - 1).coerceAtLeast(1)
            val path = Path()
            t.history.forEachIndexed { i, v ->
                val p = Offset(i * step, size.height - v / max * size.height)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val rankText = when {
            t.recentRank != null && t.earlierRank != null && t.recentRank != t.earlierRank -> {
                val moved = abs(t.earlierRank!! - t.recentRank!!)
                "$moved place" + if (moved == 1) "" else "s"
            }
            t.earlierRank == null -> "new"
            else -> "${(abs(t.change) * 100).roundToInt()} pts"
        }
        Text(
            (if (rising) "▲ " else "▼ ") + rankText,
            Modifier.width(76.dp),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}

private fun pct(f: Float): String = "${(f * 100).roundToInt()}%"

// ---------------------------------------------------------------- Habits

private fun LazyListScope.habitsItems(report: StatsReport, insights: ListeningInsights, from: Long, to: Long, stats: ListeningStats) {
    val h = insights.habits(from, to)
    if (h.freshness.sum() > 0) item {
        SectionTitle("How fresh", "episode's age when you start it")
        FreshnessBar(h)
    }
    if (h.sittingLengths.sum() > 0) item {
        SectionTitle("Sitting length", h.medianSittingMs?.let { "median ${StatsText.duration(it)}" })
        SittingBars(h)
    }
    if (h.speedOverTime.count { it != null } >= 2) item {
        SectionTitle("Speed over time")
        SpeedLine(h)
    }
    item {
        InsightCards(
            buildList {
                h.medianUpNextWaitMs?.let { add(waitText(it) to "median wait in Up Next before you start an episode") }
                h.finishRate?.let { add("${pct(it)} finished" to "of the episodes you started and then finished or dropped") }
            }
        )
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
    val milestones = insights.milestones
    if (milestones.isNotEmpty()) {
        item { SectionTitle("Milestones", "all time") }
        milestones.forEach { m ->
            item {
                val ep = m.episodeId?.let { stats.histories[it] }
                val (icon, title) = when (m.kind) {
                    MilestoneKind.HOURS -> "★" to "%,d hours listened".format(m.value)
                    MilestoneKind.FINISHED -> "✓" to "%,d episodes finished".format(m.value)
                    MilestoneKind.LONGEST_SITTING -> "⏱" to "Longest sitting: ${StatsText.duration(m.value)}"
                    MilestoneKind.BIGGEST_DAY -> "☀" to "Biggest day: ${StatsText.duration(m.value)}"
                    MilestoneKind.LONGEST_STREAK -> "🔥" to "Longest streak: ${m.value} days"
                    MilestoneKind.FIRST_LISTEN -> "▶" to "Where it started"
                }
                val detail = buildList {
                    add(StatsText.date(m.epochDay))
                    ep?.let { add(if (m.kind == MilestoneKind.FIRST_LISTEN) it.title else it.podcastTitle) }
                    if (m.episodes > 1) add("${m.episodes} episodes")
                }.joinToString(" · ")
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) { Text(icon, color = MaterialTheme.colorScheme.onPrimaryContainer) }
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyMedium)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun waitText(ms: Long): String {
    val hours = ms / 3_600_000.0
    return when {
        hours < 1 -> "${(ms / 60_000).coerceAtLeast(1)} min"
        hours < 48 -> "${hours.roundToInt()} h"
        else -> "${"%.1f".format(hours / 24)} days"
    }
}

@Composable
private fun FreshnessBar(h: Habits) {
    val total = h.freshness.sum().coerceAtLeast(1)
    val p = MaterialTheme.colorScheme.primary
    val tint = MaterialTheme.colorScheme.surfaceVariant
    val shades = listOf(p, lerp(tint, p, 0.65f), lerp(tint, p, 0.35f), tint)
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            h.freshness.forEachIndexed { i, c ->
                if (c > 0) Box(Modifier.weight(c.toFloat()).fillMaxSize().clip(RoundedCornerShape(4.dp)).background(shades[i]))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            h.freshness.forEachIndexed { i, c ->
                Column(Modifier.weight(1f)) {
                    Text("${c * 100 / total}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(ListeningInsights.FRESHNESS_LABELS[i], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SittingBars(h: Habits) {
    val measurer = rememberTextMeasurer()
    val strong = MaterialTheme.colorScheme.primary
    val soft = lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary, 0.35f)
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val max = (h.sittingLengths.maxOrNull() ?: 0).coerceAtLeast(1)
    val peak = h.sittingLengths.indices.maxByOrNull { h.sittingLengths[it] }
    Canvas(Modifier.fillMaxWidth().height(110.dp).padding(horizontal = 16.dp)) {
        val bottom = size.height - 18.dp.toPx()
        val slot = size.width / h.sittingLengths.size
        val w = slot * 0.72f
        h.sittingLengths.forEachIndexed { i, c ->
            val x = i * slot + (slot - w) / 2
            val bh = bottom * c / max
            if (c > 0) drawRoundRect(if (i == peak) strong else soft, Offset(x, bottom - bh), Size(w, bh), CornerRadius(4.dp.toPx()))
            val tl = measurer.measure(ListeningInsights.SITTING_LABELS[i], muted)
            drawText(tl, topLeft = Offset(x + w / 2 - tl.size.width / 2, bottom + 3.dp.toPx()))
        }
    }
}

@Composable
private fun SpeedLine(h: Habits) {
    val measurer = rememberTextMeasurer()
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.surfaceVariant
    val surface = MaterialTheme.colorScheme.background
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val strong = muted.copy(color = line, fontWeight = FontWeight.SemiBold)
    val known = h.speedOverTime.filterNotNull()
    val lo = (known.min() * 10).toInt() / 10f - 0.1f
    val hi = (known.max() * 10).toInt() / 10f + 0.2f
    Canvas(Modifier.fillMaxWidth().height(100.dp).padding(horizontal = 16.dp)) {
        val right = 30.dp.toPx()
        val w = size.width - right
        val top = 14.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        val n = h.speedOverTime.size
        val x = { i: Int -> if (n > 1) i * w / (n - 1) else w / 2 }
        val y = { s: Float -> bottom - (s - lo) / (hi - lo) * (bottom - top) }
        listOf(lo + 0.1f, hi - 0.2f).distinct().forEach { g ->
            drawLine(grid, Offset(0f, y(g)), Offset(w, y(g)), 1.dp.toPx())
            drawText(measurer.measure(StatsText.speed(g), muted), topLeft = Offset(w + 4.dp.toPx(), y(g) - 7.dp.toPx()))
        }
        val path = Path()
        var started = false
        var last: Pair<Int, Float>? = null
        h.speedOverTime.forEachIndexed { i, s ->
            if (s == null) return@forEachIndexed
            if (!started) { path.moveTo(x(i), y(s)); started = true } else path.lineTo(x(i), y(s))
            last = i to s
        }
        drawPath(path, line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        last?.let { (i, s) ->
            drawCircle(surface, 6.dp.toPx(), Offset(x(i), y(s)))
            drawCircle(line, 4.dp.toPx(), Offset(x(i), y(s)))
            val tl = measurer.measure("${StatsText.speed(s)} lately", strong)
            drawText(tl, topLeft = Offset((x(i) - tl.size.width).coerceAtLeast(0f), y(s) - tl.size.height - 4.dp.toPx()))
        }
        val every = max(1, (n + 11) / 12)
        h.buckets.forEachIndexed { i, b ->
            if (i % every != 0) return@forEachIndexed
            val label = if (b.label.length == 3 && n > 7) b.label.take(1) else b.label
            val tl = measurer.measure(label, muted)
            drawText(tl, topLeft = Offset((x(i) - tl.size.width / 2).coerceIn(0f, w), bottom + 3.dp.toPx()))
        }
    }
}

// ---------------------------------------------------------------- Shared pieces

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
internal fun TileGrid(tiles: List<Pair<String, String>>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
fun SectionTitle(title: String, note: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        if (note != null) {
            Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Time per day (or per week for long ranges) as bars, with the first and last dates under them. */
@Composable
private fun DayBars(report: StatsReport) = DayBars(report.days.map { it.epochDay to it.listenedMs }, report.fromDay, report.toDay)

/** [days] are days with how long was listened. */
@Composable
internal fun DayBars(days: List<Pair<Long, Long>>, fromDay: Long, toDay: Long) {
    val weekly = days.size > 60
    val values: List<Long> = if (weekly) {
        days.groupBy { LocalDates.weekStart(it.first) }.toSortedMap().values.map { w -> w.sumOf { it.second } }
    } else {
        days.map { it.second }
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
            Text(shortDate(fromDay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(shortDate(toDay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Row(Modifier.fillMaxWidth()) {
            values.indices.forEach { i ->
                val idx = labelAt.indexOf(i)
                Text(
                    if (idx >= 0) labels[idx] else "",
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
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
