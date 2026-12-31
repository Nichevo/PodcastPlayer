package app.podcastplayer.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

/** What episodes are about, by id; provided around the lists that show it (New and Up Next). */
val LocalEpisodeAbout = compositionLocalOf<Map<Long, String>> { emptyMap() }

/** Up to two quiet lines on what the episode is about, where that's shown and known. */
@Composable
fun AboutLines(episodeId: Long) {
    val text = LocalEpisodeAbout.current[episodeId] ?: return
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/**
 * Shows whether an episode has a transcript as a small icon: filled colour when it's done,
 * muted while it's waiting or being made. Nothing when there's none.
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
    Icon(Icons.AutoMirrored.Filled.Subject, label, Modifier.size(14.dp), tint = color)
}

/** Artwork with a thin progress bar along its bottom edge when the episode is part-played. */
@Composable
fun ArtworkWithProgress(url: String?, size: Dp, e: EpisodeEntity) {
    Box(Modifier.size(size)) {
        Artwork(url, size)
        val d = e.durationSec
        if (!e.played && e.positionMs > 0 && d != null && d > 0) {
            LinearProgressIndicator(
                progress = { (e.positionMs / 1000f / d).coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}

/**
 * The one-line header of a compact episode row: podcast and date on the left (cut short if
 * needed), then length or time left, status icons and any extra [badges] on the right.
 */
@Composable
fun EpisodeMetaLine(
    e: EpisodeEntity,
    leading: String,
    leadingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    badges: @Composable RowScope.() -> Unit = {},
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            leading,
            style = MaterialTheme.typography.labelSmall,
            color = leadingColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        StarCount(e.stars, 14.dp)
        if (e.played) {
            Icon(Icons.Filled.CheckCircle, "Played", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
        } else {
            val time = Format.timeInfo(e.durationSec, e.positionMs)
            if (time.isNotEmpty()) Text(time, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, softWrap = false)
        }
        DownloadBadge(e)
        TranscriptBadge(e.id)
        badges()
    }
}

/**
 * An episode in a list, about as tall as its artwork: one meta line (podcast · date, length,
 * status icons) over a title of up to two lines. Tap for details, long-press to select.
 */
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
    val withArt = showArtworkUrl != null || subtitle != null
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (withArt) {
            ArtworkWithProgress(showArtworkUrl, 56.dp, e)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            EpisodeMetaLine(
                e,
                listOfNotNull(subtitle, (dateText ?: Format.relativeDate(e.publishedAt)).ifEmpty { null }).joinToString(" · "),
                badges = badges,
            )
            Text(
                e.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (e.played) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            AboutLines(e.id)
            val d = e.durationSec
            if (!withArt && !e.played && e.positionMs > 0 && d != null && d > 0) {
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
