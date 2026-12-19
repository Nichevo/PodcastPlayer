package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.Recaps
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.LocalDates

private val IndigoSoft = Color(0xFF443F8F)
private val LavenderPale = Color(0xFFEDEBFF)

/** A year in listening, told as a few big numbers and favourites. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecapScreen(stats: ListeningStats?, year: Int, onBack: () -> Unit, onOpenEpisode: (Long) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Stats") }
            Text("$year recap", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (stats == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val recap = remember(stats, year) { Recaps.of(stats, year) }
        val t = recap.totals
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp)
                        .background(Brush.verticalGradient(listOf(Indigo, IndigoSoft)), MaterialTheme.shapes.large)
                        .padding(20.dp)
                ) {
                    Text("$year in podcasts", style = MaterialTheme.typography.titleMedium, color = LavenderPale)
                    Text(StatsText.hours(t.listenedMs), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = LavenderPale)
                    Text("listened, covering ${StatsText.hours(t.audioMs)} of audio", color = LavenderPale)
                    Text(
                        "${StatsText.hours(t.savedBySpeedMs)} saved at ${StatsText.speed(t.averageSpeed)} on average",
                        color = Lavender,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            item {
                val facts = buildList {
                    add("${t.episodesFinished}" to "episodes finished")
                    add("${recap.podcastsHeard}" to "podcasts")
                    add("${t.daysListened}" to "days with listening")
                    add("${recap.longestStreakInYear}" to "day longest streak")
                    if (t.adsSkipped > 0) add("${t.adsSkipped}" to "ad breaks skipped")
                    if (t.clipsSaved > 0) add("${t.clipsSaved}" to "clips saved")
                    add("${t.episodesAbandoned}" to "started and dropped")
                    add("${t.episodesDismissed}" to "passed over")
                }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    facts.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (n, label) ->
                                Column(
                                    Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(12.dp)
                                ) {
                                    Text(n, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (row.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                SectionTitle("Your habits")
                Column(Modifier.padding(horizontal = 16.dp)) {
                    recap.busiestDay?.let { Fact("Biggest day", "${StatsText.date(it.epochDay)}, ${StatsText.duration(it.listenedMs)}") }
                    recap.busiestMonth?.let { Fact("Busiest month", LocalDates.monthNames[it - 1]) }
                    recap.favouriteWeekday?.let { Fact("Favourite day", LocalDates.dayNames[it - 1]) }
                    recap.favouriteHour?.let { Fact("Favourite time", StatsText.hourRange(it)) }
                    recap.favouriteSpeed?.let { Fact("Usual speed", StatsText.speed(it)) }
                    recap.mainOutput?.let { Fact("Mostly through", StatsText.output(it)) }
                }
            }
            item {
                SectionTitle("Month by month")
                val max = (recap.months.maxOrNull() ?: 0).coerceAtLeast(1)
                val bar = MaterialTheme.colorScheme.primary
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(100.dp)) {
                        val slot = size.width / 12
                        val w = slot * 0.65f
                        recap.months.forEachIndexed { i, v ->
                            val h = size.height * v / max
                            drawRoundRect(bar, Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(w / 5))
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        LocalDates.monthNames.forEach { m ->
                            Text(m.take(1), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (recap.topPodcasts.isNotEmpty()) {
                item { SectionTitle("Top podcasts") }
                itemsIndexed(recap.topPodcasts.take(5)) { i, p ->
                    Ranked(i + 1, p.title, "${StatsText.duration(p.listenedMs)} · ${p.finished} finished")
                }
            }
            if (recap.topEpisodes.isNotEmpty()) {
                item { SectionTitle("Most listened episodes") }
                itemsIndexed(recap.topEpisodes.take(5)) { i, e ->
                    Ranked(i + 1, e.history.title, "${e.history.podcastTitle} · ${StatsText.duration(e.listenedMs)}") {
                        if (e.history.info?.podcastId != null) onOpenEpisode(e.history.episodeId)
                    }
                }
            }
            if (recap.report.standouts.isNotEmpty()) {
                item { SectionTitle("Stood out") }
                itemsIndexed(recap.report.standouts.take(5)) { i, h ->
                    Ranked(i + 1, h.title, h.podcastTitle) { if (h.info?.podcastId != null) onOpenEpisode(h.episodeId) }
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Ranked(n: Int, title: String, detail: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$n", Modifier.width(28.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
