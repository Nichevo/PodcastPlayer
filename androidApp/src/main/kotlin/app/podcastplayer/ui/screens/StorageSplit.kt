package app.podcastplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.sync.PhoneStorage
import app.podcastplayer.ui.components.Format

private const val FIRST_SHOWS = 6

/** What the app takes on the phone: podcasts, audiobooks and music, and the shows that take the most. */
@Composable
internal fun StorageSplit(s: PhoneStorage) {
    var all by rememberSaveable { mutableStateOf(false) }
    val colors = seriesColors()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val parts = listOf(
        Triple("Podcasts", s.podcasts, colors[0]) to count(s.episodes, "episode"),
        Triple("Audiobooks", s.books, colors[1]) to count(s.bookCount, "book"),
        Triple("Music", s.music, colors[2]) to count(s.songCount, "song"),
        Triple("Everything else", s.other, MaterialTheme.colorScheme.outline) to "speech models, transcripts, pictures",
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${Format.bytes(s.used)} used", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (s.free > 0) Text("${Format.bytes(s.free)} free on the phone", style = MaterialTheme.typography.bodySmall, color = quiet)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            parts.forEach { (p, _) -> (p.second.toFloat() / s.used.coerceAtLeast(1)).let { f -> if (f > 0.003f) Box(Modifier.weight(f).fillMaxSize().background(p.third)) } }
        }
        parts.forEach { (p, about) -> if (p.second > 0 || p.third != MaterialTheme.colorScheme.outline) Line(p.first, about, p.second, p.third) }
        if (s.shows.isNotEmpty()) {
            Text("Shows taking the most", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
            val most = s.shows.first().bytes.coerceAtLeast(1)
            s.shows.take(if (all) Int.MAX_VALUE else FIRST_SHOWS).forEach { show ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(show.title.ifBlank { "A show you left" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(count(show.episodes, "episode"), Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.bodySmall, color = quiet)
                        Text(Format.bytes(show.bytes), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    Box(Modifier.padding(top = 3.dp).fillMaxWidth((show.bytes.toFloat() / most).coerceIn(0.01f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors[0]))
                }
            }
            if (s.shows.size > FIRST_SHOWS) Text(
                if (all) "Show fewer" else "All ${s.shows.size} shows", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { all = !all }.padding(vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun Line(name: String, about: String, bytes: Long, color: Color) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(color))
    Text(name, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
    Text(about, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(Format.bytes(bytes), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
}

private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "${"%,d".format(n)} ${one}s"
