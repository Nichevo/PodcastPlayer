package app.podcastplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.util.Durations
import coil3.compose.AsyncImage
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date

@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 8.dp, icon: ImageVector = Icons.Filled.Podcasts) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        }
    }
}

/** The icon on a skip button: an arrow round the number of seconds it jumps. */
@Composable
fun SkipIcon(seconds: Int, forward: Boolean, description: String, size: Dp) {
    val drawn = when (seconds) {
        5 -> if (forward) Icons.Filled.Forward5 else Icons.Filled.Replay5
        10 -> if (forward) Icons.Filled.Forward10 else Icons.Filled.Replay10
        30 -> if (forward) Icons.Filled.Forward30 else Icons.Filled.Replay30
        else -> null
    }
    if (drawn != null) {
        Icon(drawn, description, Modifier.size(size))
        return
    }
    // No ready-made icon for the others (15, 45, 60): the plain arrow, with the number put in it.
    val number = with(LocalDensity.current) { (size * 0.28f).toSp() }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Replay, description, Modifier.size(size).scale(scaleX = if (forward) -1f else 1f, scaleY = 1f))
        Text(
            "$seconds",
            fontSize = number,
            lineHeight = number,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = size / 12),
        )
    }
}

object Format {
    private val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)

    fun date(millis: Long): String = if (millis <= 0) "" else dateFormat.format(Date(millis))

    fun relativeDate(millis: Long): String {
        if (millis <= 0) return ""
        // By the calendar, not in steps of 24 hours: last night's episode isn't from "today" this morning.
        val zone = ZoneId.systemDefault()
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(millis).atZone(zone).toLocalDate(), LocalDate.now(zone))
        return when {
            days < 1 -> "Today"
            days < 2 -> "Yesterday"
            days < 7 -> "$days days ago"
            else -> date(millis)
        }
    }

    /** "Expires in 2d" for an entry that leaves Up Next or a playlist on its own. */
    fun expiry(atMillis: Long): String {
        val left = atMillis - System.currentTimeMillis()
        return when {
            left <= 0 -> "Expiring"
            left < 3_600_000 -> "Expires soon"
            left < 86_400_000 -> "Expires in ${left / 3_600_000}h"
            else -> "Expires in ${left / 86_400_000}d"
        }
    }

    fun bytes(b: Long): String = when {
        b >= 1L shl 30 -> String.format("%.1f GB", b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "${b / (1L shl 20)} MB"
        b > 0 -> "${b / 1024} KB"
        else -> "0 MB"
    }

    /** "42m left" for part-played, "1h 5m" otherwise. */
    fun timeInfo(durationSec: Long?, positionMs: Long): String {
        val d = durationSec ?: return ""
        if (positionMs > 0 && d > 0) {
            val left = (d - positionMs / 1000).coerceAtLeast(0)
            return "${Durations.short(left)} left"
        }
        return Durations.short(d)
    }
}
