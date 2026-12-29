package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.books.BookHistory
import app.podcastplayer.core.books.BookReport
import app.podcastplayer.core.books.BookStats
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.Period
import app.podcastplayer.core.stats.PeriodKind
import app.podcastplayer.core.stats.Periods
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.LocalDates

/** The Books tab of the stats: audiobooks on their own, never mixed with the podcasts. */
internal fun LazyListScope.bookItems(h: BookHistory, report: BookReport, previous: BookReport?, period: Period, stats: ListeningStats, onOpen: (String) -> Unit) {
    if (report.isEmpty) {
        item {
            Text(
                "Nothing yet for this period. Listening to books is counted from this version on, on the phone and the PC.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    item { BookHeadline(report, previous, period) }
    if (report.listenedMs > 0) item {
        SectionTitle(if (report.days.size > 60) "By week" else "By day")
        DayBars(report.days, report.fromDay, report.toDay)
    }
    item {
        val end = if (period.kind == PeriodKind.YEAR) period.endDay else period.toDay
        val months = BookStats.months(h, end, 12)
        if (months.count { it.listenedMs > 0 } > 1) {
            SectionTitle("Month by month", "dashed = your average")
            MonthBars(months, Periods.monthIndex(period.toDay), currentMonth = Periods.monthIndex(stats.today))
        }
    }
    item {
        TileGrid(
            listOf(
                "Books finished" to "${report.finished.size}",
                "Their length together" to StatsText.duration(report.finishedMs),
                "Days listened" to "${report.daysListened}",
                "Average speed" to if (report.listenedMs > 0) StatsText.speed(report.speed) else "-",
            )
        )
    }
    bookList("Finished", report.finished.map { s -> s.id to (s.finishedAt?.let { StatsText.date(LocalDates.epochDay(it, stats.zone)) } ?: "No date") }, h, onOpen)
    bookList("Time per book", report.books.map { it.id to "${StatsText.duration(it.listenedMs)} at ${StatsText.speed(if (it.listenedMs > 0) it.audioMs.toFloat() / it.listenedMs else 1f)}" }, h, onOpen)
    if (report.authors.any { it.second > 1 }) item {
        SectionTitle("Authors you finished most")
        report.authors.take(8).forEach { (name, n) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (n == 1) "1 book" else "$n books", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun LazyListScope.bookList(title: String, list: List<Pair<String, String>>, h: BookHistory, onOpen: (String) -> Unit) {
    if (list.isEmpty()) return
    item { SectionTitle(title + if (list.size > 15) " (the first 15 of ${list.size})" else "") }
    list.take(15).forEach { (id, detail) ->
        item {
            val b = h.book(id)
            Column(Modifier.fillMaxWidth().clickable(enabled = b != null) { onOpen(id) }.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(b?.title ?: "A book that's no longer here", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(b?.author?.ifBlank { null }, detail).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun BookHeadline(report: BookReport, previous: BookReport?, period: Period) {
    val on = MaterialTheme.colorScheme.onPrimary
    Card(
        Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Listened to books", style = MaterialTheme.typography.labelLarge, color = on.copy(alpha = 0.85f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(StatsText.duration(report.listenedMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = on)
                if (previous != null && previous.listenedMs > 0 && period.previousLabel != null) Text(
                    "${StatsText.duration(previous.listenedMs)} in ${period.previousLabel}", Modifier.padding(start = 12.dp),
                    style = MaterialTheme.typography.labelMedium, color = on.copy(alpha = 0.9f),
                )
            }
            if (report.listenedMs > 0) Text(
                "${StatsText.duration(report.audioMs)} of book at ${StatsText.speed(report.speed)} · saved ${StatsText.duration((report.audioMs - report.listenedMs).coerceAtLeast(0))}",
                style = MaterialTheme.typography.bodyMedium, color = on.copy(alpha = 0.9f),
            ) else Text("Time is counted from this version on. The finished books are from your list.", style = MaterialTheme.typography.bodyMedium, color = on.copy(alpha = 0.9f))
        }
    }
}
