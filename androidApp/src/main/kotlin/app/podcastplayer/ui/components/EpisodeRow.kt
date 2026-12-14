package app.podcastplayer.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.automirrored.filled.Subject
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.TranscriptStatus

@Composable
fun DownloadBadge(e: EpisodeEntity) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    when (e.downloadState) {
        DownloadState.DONE -> Icon(Icons.Filled.DownloadDone, "Downloaded", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        DownloadState.DOWNLOADING -> Icon(Icons.Filled.Downloading, "Downloading", Modifier.size(16.dp), tint = tint)
        DownloadState.QUEUED -> Icon(Icons.Filled.Schedule, "Waiting to download", Modifier.size(16.dp), tint = tint)
        DownloadState.FAILED -> Icon(Icons.Filled.ErrorOutline, "Download failed", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
    }
}

/** Transcript state (TranscriptStatus) by episode id; provided once at the app root. */
val LocalTranscriptStatus = compositionLocalOf<Map<Long, Int>> { emptyMap() }

/**
 * Shows whether an episode has a transcript: a filled "Transcript" tag when it's done,
 * a muted one while it's waiting or being made. Nothing when there's none.
 */
@Composable
fun TranscriptBadge(episodeId: Long) {
    val status = LocalTranscriptStatus.current[episodeId] ?: return
    val (label, color) = when (status) {
        TranscriptStatus.DONE -> "Transcript" to MaterialTheme.colorScheme.primary
        TranscriptStatus.WORKING -> "Transcribing" to MaterialTheme.colorScheme.onSurfaceVariant
        TranscriptStatus.QUEUED -> "Transcript queued" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(Icons.AutoMirrored.Filled.Subject, null, Modifier.size(14.dp), tint = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

/** An episode in a podcast's list: status at a glance, tap for details, long-press to select. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRow(
    e: EpisodeEntity,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPlay: () -> Unit,
    showArtworkUrl: String? = null,
    subtitle: String? = null,
    /** Replaces the relative date ("Today", "3 days ago"), e.g. with a time of day. */
    dateText: String? = null,
    /** Extra badges after the download state, e.g. "In Up Next". */
    badges: @Composable RowScope.() -> Unit = {},
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArtworkUrl != null || subtitle != null) {
            Artwork(showArtworkUrl, 48.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    listOfNotNull(subtitle, (dateText ?: Format.relativeDate(e.publishedAt)).ifEmpty { null }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (e.favourite) Icon(Icons.Filled.Star, "Favourite", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
            }
            Text(
                e.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (e.played) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (e.played) {
                    Icon(Icons.Filled.CheckCircle, "Played", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Played", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(
                        Format.timeInfo(e.durationSec, e.positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadBadge(e)
                TranscriptBadge(e.id)
                badges()
            }
            val d = e.durationSec
            if (!e.played && e.positionMs > 0 && d != null && d > 0) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (e.positionMs / 1000f / d).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(0.5f).height(3.dp),
                )
            }
        }
        IconButton(onClick = onPlay) { Icon(Icons.Filled.PlayArrow, "Play") }
    }
}
