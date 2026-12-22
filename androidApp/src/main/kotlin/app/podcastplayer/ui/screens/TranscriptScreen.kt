package app.podcastplayer.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.transcript.TranscriptSearch
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.AdSegmentEntity
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptSegmentEntity
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.data.toModel

/**
 * Follow-along transcript: the line being spoken is highlighted and kept in view,
 * tap a line to play from there, long-press to start selecting lines for a clip.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TranscriptScreen(
    item: EpisodeWithPodcast?,
    transcript: TranscriptEntity?,
    lines: List<TranscriptSegmentEntity>,
    ads: List<AdSegmentEntity>,
    /** Playback position if this episode is the one playing, else null. */
    positionMs: Long?,
    hasFeedTranscript: Boolean,
    startAtMs: Long?,
    /** Null when shown as one of the player's pages. */
    onBack: (() -> Unit)?,
    onPlayFrom: (Long) -> Unit,
    onGetTranscript: () -> Unit,
    onTranscribeOnDevice: () -> Unit,
    onDelete: () -> Unit,
    onSaveClip: (startMs: Long, endMs: Long, text: String) -> Unit,
) {
    var finding by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        val actions: @Composable RowScope.() -> Unit = {
            if (transcript?.status == TranscriptStatus.DONE) {
                IconButton(onClick = { finding = !finding; if (!finding) find = "" }) { Icon(Icons.Filled.Search, "Find in transcript") }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Transcribe on the phone") }, onClick = { menu = false; onTranscribeOnDevice() })
                    if (transcript != null) DropdownMenuItem(text = { Text("Delete transcript") }, onClick = { menu = false; onDelete() })
                }
            }
        }
        if (onBack != null) {
            TopAppBar(
                title = {
                    Column {
                        Text("Transcript", style = MaterialTheme.typography.titleMedium)
                        item?.let { Text(it.episode.title, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = actions,
            )
        } else {
            // Inside the player's pages: the tabs already say where we are.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
        }
        when (transcript?.status) {
            TranscriptStatus.DONE -> TranscriptBody(
                transcript = transcript!!,
                lines = lines,
                ads = ads,
                positionMs = positionMs,
                find = if (finding) find else "",
                findField = if (finding) ({ modifier ->
                    OutlinedTextField(find, { find = it }, placeholder = { Text("Find in this episode") }, singleLine = true, modifier = modifier)
                }) else null,
                startAtMs = startAtMs,
                onPlayFrom = onPlayFrom,
                onSaveClip = onSaveClip,
            )
            TranscriptStatus.QUEUED, TranscriptStatus.WORKING -> Column(Modifier.fillMaxWidth().padding(24.dp)) {
                Text(
                    if (transcript!!.status == TranscriptStatus.WORKING) "Transcribing on the phone… ${(transcript.progress * 100).toInt()}%"
                    else "Waiting to transcribe",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { transcript!!.progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Text(
                    "This runs in the background; you can leave this screen. By default the phone only transcribes while charging, unless you asked for this episode now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("No transcript yet", style = MaterialTheme.typography.titleMedium)
                transcript?.error?.let { Text("Last try: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Text(
                    if (hasFeedTranscript) "The publisher provides a transcript for this episode."
                    else "This episode has no publisher transcript. The phone can transcribe it for free, privately, once it's downloaded.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onGetTranscript) { Text(if (hasFeedTranscript) "Get transcript" else "Transcribe on the phone") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TranscriptBody(
    transcript: TranscriptEntity,
    lines: List<TranscriptSegmentEntity>,
    ads: List<AdSegmentEntity>,
    positionMs: Long?,
    find: String,
    findField: (@Composable (Modifier) -> Unit)?,
    startAtMs: Long?,
    onPlayFrom: (Long) -> Unit,
    onSaveClip: (startMs: Long, endMs: Long, text: String) -> Unit,
) {
    val listState = rememberLazyListState()
    val models = remember(lines) { lines.map { it.toModel() } }
    val current = if (positionMs != null && transcript.timed) Transcripts.indexAt(models, positionMs) else -1
    var follow by remember { mutableStateOf(true) }
    // Starts over when the text changes (the next episode, or a better transcript): old line numbers may not exist in it.
    var selStart by remember(lines) { mutableIntStateOf(-1) }
    var selEnd by remember(lines) { mutableIntStateOf(-1) }
    val selecting = selStart >= 0
    val matches = remember(find, lines) {
        if (TranscriptSearch.terms(find).isEmpty()) emptyList()
        else lines.indices.filter { TranscriptSearch.highlights(lines[it].text, find).isNotEmpty() }
    }
    var matchIdx by remember(find) { mutableIntStateOf(0) }

    // Stop following when the listener scrolls by hand.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false }
    }
    LaunchedEffect(current, follow) {
        if (follow && current >= 0 && !selecting) {
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.none { it.index == current } || visible.lastOrNull()?.index == current) {
                listState.animateScrollToItem((current - 2).coerceAtLeast(0))
            }
        }
    }
    LaunchedEffect(startAtMs, lines.size) {
        if (startAtMs != null && lines.isNotEmpty()) {
            follow = false
            val i = Transcripts.indexAt(models, startAtMs).coerceAtLeast(0)
            listState.scrollToItem((i - 2).coerceAtLeast(0))
        }
    }
    LaunchedEffect(matchIdx, matches) {
        matches.getOrNull(matchIdx)?.let { follow = false; listState.animateScrollToItem((it - 2).coerceAtLeast(0)) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (findField != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    findField(Modifier.weight(1f))
                    Text(if (matches.isEmpty()) "0" else "${matchIdx + 1}/${matches.size}", modifier = Modifier.padding(horizontal = 6.dp))
                    IconButton(onClick = { if (matches.isNotEmpty()) matchIdx = (matchIdx - 1 + matches.size) % matches.size }) { Icon(Icons.Filled.KeyboardArrowUp, "Previous match") }
                    IconButton(onClick = { if (matches.isNotEmpty()) matchIdx = (matchIdx + 1) % matches.size }) { Icon(Icons.Filled.KeyboardArrowDown, "Next match") }
                }
            }
            Text(
                when (transcript.source) {
                    TranscriptSource.FEED -> "From the publisher"
                    TranscriptSource.ON_DEVICE -> "Transcribed on this phone (${transcript.detail ?: "Whisper"}), may contain mistakes"
                    TranscriptSource.PC -> "Transcribed on your PC (${transcript.detail ?: "Whisper"}), may contain mistakes"
                    TranscriptSource.PC_TEXT -> "Transcribed on your PC from another copy of the episode: times may be a little off"
                    TranscriptSource.OTHER_COPY -> "Made from an earlier download of the episode: times may be a little off"
                    else -> ""
                } + if (!transcript.timed) " · no timings, so tap-to-play is off" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
            ) {
                itemsIndexed(lines, key = { _, l -> l.id }) { i, line ->
                    val inAd = ads.any { line.startMs >= it.startMs && line.startMs < it.endMs }
                    val selected = selecting && i in minOf(selStart, selEnd)..maxOf(selStart, selEnd)
                    val showSpeaker = line.speaker != null && line.speaker != lines.getOrNull(i - 1)?.speaker
                    val bg = when {
                        selected -> MaterialTheme.colorScheme.tertiaryContainer
                        i == current -> MaterialTheme.colorScheme.primaryContainer
                        inAd -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.surface
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .background(bg, RoundedCornerShape(8.dp))
                            .combinedClickable(
                                onClick = {
                                    when {
                                        selecting -> selEnd = i
                                        line.startMs >= 0 -> { follow = true; onPlayFrom(line.startMs) }
                                    }
                                },
                                onLongClick = { if (transcript.timed) { selStart = i; selEnd = i } },
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (line.startMs >= 0) {
                                Text(
                                    Durations.clock(line.startMs / 1000),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            if (showSpeaker) Text(line.speaker!!, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            if (inAd) {
                                Spacer(Modifier.width(8.dp))
                                Text("Ad", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                        Text(highlighted(line.text, find), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            if (selecting) {
                val a = lines[minOf(selStart, selEnd)]
                val b = lines[maxOf(selStart, selEnd)]
                BottomAppBar {
                    IconButton(onClick = { selStart = -1; selEnd = -1 }) { Icon(Icons.Filled.Close, "Cancel selection") }
                    Text(
                        "${Durations.clock(a.startMs / 1000)}–${Durations.clock(b.endMs / 1000)} · tap lines to extend",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        val text = lines.subList(minOf(selStart, selEnd), maxOf(selStart, selEnd) + 1).joinToString(" ") { it.text }
                        onSaveClip(a.startMs, b.endMs, text)
                        selStart = -1; selEnd = -1
                    }) {
                        Icon(Icons.Filled.ContentCut, null)
                        Text(" Save clip")
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        if (!follow && current >= 0 && !selecting) {
            ExtendedFloatingActionButton(
                onClick = { follow = true },
                icon = { Icon(Icons.Filled.MyLocation, null) },
                text = { Text("Follow") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }
}

@Composable
fun highlighted(text: String, query: String): AnnotatedString {
    val ranges = remember(text, query) { TranscriptSearch.highlights(text, query) }
    if (ranges.isEmpty()) return AnnotatedString(text)
    val hl = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer, fontWeight = FontWeight.Bold)
    return buildAnnotatedString {
        var at = 0
        for (r in ranges) {
            append(text.substring(at, r.first))
            withStyle(hl) { append(text.substring(r.first, r.last + 1)) }
            at = r.last + 1
        }
        append(text.substring(at))
    }
}
