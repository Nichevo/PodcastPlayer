package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.discovery.GuestSearch
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.feed.ShowNoteTimes
import app.podcastplayer.core.feed.Person
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.ClipEntity
import app.podcastplayer.data.AdSegmentEntity
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.EpisodeInsightEntity
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.Format

/** Everything about an episode before (or while) playing it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EpisodeScreen(
    item: EpisodeWithPodcast?,
    isCurrent: Boolean,
    loadChapters: suspend () -> List<Chapter>,
    /** Chapters and summary made on the phone or the PC, if any. */
    insight: EpisodeInsightEntity? = null,
    persons: List<Person>,
    /** The podcast's website, shown with the episode's own page. */
    podcastLink: String? = null,
    onBack: () -> Unit,
    onOpenPodcast: (Long) -> Unit,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayLast: () -> Unit,
    onAddToPlaylist: () -> Unit = {},
    onDownload: (getNow: Boolean) -> Unit,
    onDeleteDownload: () -> Unit,
    onFavourite: (Boolean) -> Unit,
    onSetPlayed: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    transcript: TranscriptEntity? = null,
    hasFeedTranscript: Boolean = false,
    /** Ad breaks found for this episode; null while loading. */
    ads: List<AdSegmentEntity>? = null,
    adsMarked: Boolean = true,
    clips: List<ClipEntity> = emptyList(),
    onOpenTranscript: () -> Unit = {},
    onGetTranscript: () -> Unit = {},
    onPlayClip: (ClipEntity) -> Unit = {},
    onShareClip: (ClipEntity) -> Unit = {},
    onClipNote: (ClipEntity, String) -> Unit = { _, _ -> },
    onDeleteClip: (ClipEntity) -> Unit = {},
    /** Opens guest search for a name ("" to type one). */
    onFindGuest: (String) -> Unit = {},
    /** Plays this episode from a moment (a chapter or a timestamp in the show notes). */
    onPlayAt: (Long) -> Unit = onSeek,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Episode") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (item != null) {
                    IconButton(onClick = { onFavourite(!item.episode.favourite) }) {
                        Icon(
                            if (item.episode.favourite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            if (item.episode.favourite) "Remove from favourites" else "Add to favourites",
                            tint = if (item.episode.favourite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
        )
        if (item == null) return
        val e = item.episode
        var chapters by remember(e.id) { mutableStateOf<List<Chapter>>(emptyList()) }
        LaunchedEffect(e.id) { chapters = loadChapters() }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(item.artworkUrl, 96.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        item.podcastTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onOpenPodcast(e.podcastId) },
                    )
                    Text(e.title, style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.height(12.dp))

            // Facts line: date, length, time left, size, season and episode.
            val facts = listOfNotNull(
                Format.date(e.publishedAt).ifEmpty { null },
                e.durationSec?.let { Durations.short(it) },
                if (e.positionMs > 0 && !e.played) Format.timeInfo(e.durationSec, e.positionMs) else null,
                (e.sizeBytes ?: e.downloadedBytes.takeIf { it > 0 })?.let { Format.bytes(it) },
                listOfNotNull(e.season?.let { "S$it" }, e.episodeNumber?.let { "E$it" }).joinToString(" ").ifEmpty { null },
                e.episodeType?.takeIf { it != "full" }?.replaceFirstChar { it.uppercase() },
                if (e.played) "Played" else null,
                if (transcript?.status == TranscriptStatus.DONE) "Transcript" else if (hasFeedTranscript) "Transcript available" else null,
            )
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // People on the episode: tap one to find more episodes with them, in any podcast.
            val guessed = remember(e.title, persons) { if (persons.isEmpty()) GuestSearch.guessNames(e.title) else emptyList() }
            Spacer(Modifier.height(8.dp))
            Text(
                if (persons.isEmpty() && guessed.isEmpty()) "Hear more from someone on this episode" else "More with…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                persons.forEach { p ->
                    AssistChip(
                        onClick = { onFindGuest(p.name) },
                        label = { Text(listOfNotNull(p.name, p.role?.replaceFirstChar { it.uppercase() }).joinToString(" · ")) },
                        leadingIcon = {
                            if (p.imageUrl != null) Artwork(p.imageUrl, 20.dp, corner = 10.dp) else Icon(Icons.Filled.PersonSearch, null)
                        },
                    )
                }
                guessed.forEach { name ->
                    AssistChip(onClick = { onFindGuest(name) }, label = { Text(name) }, leadingIcon = { Icon(Icons.Filled.PersonSearch, null) })
                }
                AssistChip(
                    onClick = { onFindGuest("") },
                    label = { Text(if (persons.isEmpty() && guessed.isEmpty()) "Find a guest" else "Someone else") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                )
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay) {
                    Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp))
                    Text(if (e.positionMs > 0 && !e.played) "Resume" else "Play")
                }
                AssistChip(onClick = onPlayNext, label = { Text("Play next") }, leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, null) })
                AssistChip(onClick = onPlayLast, label = { Text("Play last") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) })
                AssistChip(onClick = onAddToPlaylist, label = { Text("Add to playlist") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) })
                when (e.downloadState) {
                    DownloadState.DONE -> AssistChip(onClick = onDeleteDownload, label = { Text("Delete download") }, leadingIcon = { Icon(Icons.Filled.Delete, null) })
                    DownloadState.DOWNLOADING -> AssistChip(onClick = onDeleteDownload, label = { Text("Downloading ${(e.downloadProgress * 100).toInt()}% · Cancel") })
                    DownloadState.QUEUED -> AssistChip(onClick = { onDownload(true) }, label = { Text("Waiting to download · Get now") }, leadingIcon = { Icon(Icons.Filled.Download, null) })
                    else -> AssistChip(onClick = { onDownload(false) }, label = { Text("Download") }, leadingIcon = { Icon(Icons.Filled.Download, null) })
                }
                if (e.played) AssistChip(onClick = { onSetPlayed(false) }, label = { Text("Mark unplayed") }, leadingIcon = { Icon(Icons.Filled.RemoveDone, null) })
                else AssistChip(onClick = { onSetPlayed(true) }, label = { Text("Mark played") }, leadingIcon = { Icon(Icons.Filled.Done, null) })
            }
            e.downloadError?.let { Text("Download problem: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }

            // Transcript: open it, or get one.
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.Notes, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    when (transcript?.status) {
                        TranscriptStatus.DONE -> "Transcript ready" + when (transcript!!.source) {
                            TranscriptSource.ON_DEVICE -> " (made on this phone)"
                            TranscriptSource.PC, TranscriptSource.PC_TEXT -> " (made on your PC)"
                            TranscriptSource.OTHER_COPY -> " (from an earlier download)"
                            else -> ""
                        }
                        TranscriptStatus.WORKING -> "Transcribing… ${(transcript!!.progress * 100).toInt()}%"
                        TranscriptStatus.QUEUED -> "Waiting to transcribe"
                        TranscriptStatus.FAILED -> "Transcript failed: ${transcript!!.error ?: "unknown error"}"
                        else -> if (hasFeedTranscript) "The publisher has a transcript" else "No transcript"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                when (transcript?.status) {
                    TranscriptStatus.DONE, TranscriptStatus.WORKING, TranscriptStatus.QUEUED -> TextButton(onClick = onOpenTranscript) { Text("Open") }
                    else -> TextButton(onClick = onGetTranscript) { Text(if (hasFeedTranscript) "Get" else "Transcribe") }
                }
            }
            if (adsMarked && ads != null) {
                val onPhone = transcript?.status == TranscriptStatus.DONE && TranscriptSource.matchesFile(transcript?.source)
                Text(
                    when {
                        ads.isNotEmpty() -> (if (ads.size == 1) "1 ad break" else "${ads.size} ad breaks") +
                            " marked (" + Durations.clock(ads.sumOf { it.endMs - it.startMs } / 1000) + ")"
                        onPhone -> "Checked for ads: none found"
                        else -> "Not checked for ads yet: that needs a transcript made on the phone from the download"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 32.dp),
                )
            }

            if (clips.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Your clips", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                clips.forEach { c ->
                    key(c.id) { ClipCard(c, onPlayClip, onShareClip, onClipNote, onDeleteClip) }
                    Spacer(Modifier.height(8.dp))
                }
            }

            insight?.summary?.let { summary ->
                Spacer(Modifier.height(16.dp))
                Text("Summary (made by AI)", style = MaterialTheme.typography.titleSmall)
                Text(summary, style = MaterialTheme.typography.bodyMedium)
            }
            val autoChapters = remember(insight) { AutoChapters.decode(insight?.chaptersJson) }
            if (chapters.isEmpty() && autoChapters.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Chapters (made by AI)", style = MaterialTheme.typography.titleSmall)
                autoChapters.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { onPlayAt(c.startMs) }.padding(vertical = 6.dp)) {
                        Text(
                            Durations.clock(c.startMs / 1000),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(64.dp),
                        )
                        Text(
                            c.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (c.ad) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (chapters.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Chapters", style = MaterialTheme.typography.titleSmall)
                chapters.filter { it.toc }.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPlayAt((c.startSeconds * 1000).toLong()) }.padding(vertical = 6.dp),
                    ) {
                        Text(
                            Durations.clock(c.startSeconds.toLong()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(64.dp),
                        )
                        Text(c.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            ShowNotes(e, podcastLink, onPlayAt)
            Spacer(Modifier.height(80.dp))
        }
    }
}

/** Show notes with tappable timestamps, and links to the episode's and podcast's web pages. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowNotes(e: EpisodeEntity, podcastLink: String?, onPlayAt: (Long) -> Unit) {
    Column {
        val linkColor = MaterialTheme.colorScheme.primary
        val linkStyles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        val notes = remember(e.showNotes, e.durationSec) {
            val base = AnnotatedString.fromHtml(
                (e.showNotes ?: "No show notes.").let { if ('<' in it) it else it.replace("\n", "<br>") },
                linkStyles = linkStyles,
            )
            // Timestamps in the notes ("12:34 Topic") play from that moment.
            buildAnnotatedString {
                append(base)
                ShowNoteTimes.find(base.text, e.durationSec).forEach { t ->
                    if (base.getLinkAnnotations(t.start, t.end).isEmpty()) {
                        addLink(
                            LinkAnnotation.Clickable("t${t.start}", linkStyles) { onPlayAt(t.seconds * 1000) },
                            t.start, t.end,
                        )
                    }
                }
            }
        }
        Text(notes, style = MaterialTheme.typography.bodyMedium)

        // The episode's and the show's web pages, where publishers put more links and details.
        val uri = LocalUriHandler.current
        val pages = listOfNotNull(
            e.link?.takeIf { it.startsWith("http") }?.let { "Episode web page" to it },
            podcastLink?.takeIf { it.startsWith("http") && it != e.link }?.let { "Podcast website" to it },
        )
        if (pages.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pages.forEach { (label, url) ->
                    AssistChip(
                        onClick = { runCatching { uri.openUri(url) } },
                        label = { Text(label) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                    )
                }
            }
        }
    }
}
