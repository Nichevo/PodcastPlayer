package app.podcastplayer.ui.screens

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
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicReport
import app.podcastplayer.core.music.MusicStats
import app.podcastplayer.core.music.MusicTop
import app.podcastplayer.core.stats.Period
import app.podcastplayer.core.stats.PeriodKind
import app.podcastplayer.core.stats.Periods
import app.podcastplayer.core.stats.StatsText

/** The Music tab of the stats: songs on their own, never mixed with podcasts or audiobooks. */
internal fun LazyListScope.musicItems(days: List<MusicDay>, report: MusicReport, previous: MusicReport?, period: Period, today: Long) {
    if (report.ms == 0L && report.plays == 0) {
        item {
            Text("No music yet for this period. It's counted as you play it, on the PC and the phone.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    item { MusicHeadline(report, previous, period) }
    item {
        SectionTitle(if (report.days.size > 60) "By week" else "By day")
        DayBars(report.days, report.fromDay, report.toDay)
    }
    item {
        val months = MusicStats.months(days, if (period.kind == PeriodKind.YEAR) period.endDay else period.toDay, 12)
        if (months.count { it.listenedMs > 0 } > 1) {
            SectionTitle("Month by month", "dashed = your average")
            MonthBars(months, Periods.monthIndex(period.toDay), currentMonth = Periods.monthIndex(today))
        }
    }
    item {
        TileGrid(listOf("Songs played" to "${report.plays}", "Different songs" to "${report.different}", "Between podcasts" to StatsText.duration(report.betweenMs), "Days listened" to "${report.daysListened}"))
    }
    top("Songs", report.songs, 15)
    top("Artists", report.artists, 10)
    top("Albums", report.albums, 10)
    top("Genres", report.genres, 8)
}

private fun LazyListScope.top(title: String, list: List<MusicTop>, most: Int) {
    if (list.isEmpty()) return
    item { SectionTitle(title + if (list.size > most) " (the first $most of ${list.size})" else "") }
    list.take(most).forEach { t ->
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (t.about.isNotBlank()) Text(t.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "${StatsText.duration(t.ms)} · ${if (t.plays == 1) "1 play" else "${t.plays} plays"}", Modifier.padding(start = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MusicHeadline(report: MusicReport, previous: MusicReport?, period: Period) {
    val on = MaterialTheme.colorScheme.onPrimary
    Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)) {
        Column(Modifier.padding(16.dp)) {
            Text("Listened to music", style = MaterialTheme.typography.labelLarge, color = on.copy(alpha = 0.85f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(StatsText.duration(report.ms), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = on)
                if (previous != null && previous.ms > 0 && period.previousLabel != null) Text(
                    "${StatsText.duration(previous.ms)} in ${period.previousLabel}", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelMedium, color = on.copy(alpha = 0.9f),
                )
            }
            Text("Not part of the podcast or book times.", style = MaterialTheme.typography.bodyMedium, color = on.copy(alpha = 0.9f))
        }
    }
}
