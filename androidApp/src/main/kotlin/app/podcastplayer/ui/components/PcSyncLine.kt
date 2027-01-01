package app.podcastplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcastplayer.core.sync.SyncWords
import app.podcastplayer.export.PhoneSync
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** How the sync with the PC is doing, and what the PC just did to Up Next. A tap syncs now. */
@Composable
fun PcSyncLine() {
    val s by PhoneSync.state.collectAsStateWithLifecycle()
    // "Just now" gets old by itself.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val bad = s.problem != null && !s.busy
    val color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Sync now") { PhoneSync.syncNow() }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (bad) Icons.Filled.SyncProblem else Icons.Filled.Sync, null, Modifier.size(18.dp), tint = color)
            Text(SyncWords.phone(s, now, ::clock), color = color, style = MaterialTheme.typography.bodySmall)
        }
        s.news?.let { news ->
            LaunchedEffect(news) { delay(60_000); PhoneSync.newsSeen(news) }
            Text(
                news.words, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }
    }
}

/** "at 2:41 PM", with the day in front if it wasn't today. */
private fun clock(ms: Long): String {
    val time = "at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
    val day = Format.relativeDate(ms)
    return if (day == "Today") time else "${day.replaceFirstChar { it.lowercase() }.takeIf { day == "Yesterday" } ?: day} $time"
}
