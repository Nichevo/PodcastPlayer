package app.podcastplayer.ui.screens

import app.podcastplayer.ui.components.StarRow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.EqPreset
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.music.GapEvery
import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.Repeat
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.music.MusicActions
import app.podcastplayer.music.PhoneMusic
import app.podcastplayer.music.songs
import app.podcastplayer.playback.Commands
import app.podcastplayer.playback.PlayerUiState
import app.podcastplayer.ui.components.ToggleRow
import kotlin.math.roundToInt

/** The player while a song is loaded: music by itself, or between podcasts. */
@Composable
fun SongPlayerScreen(
    d: PhoneMusic,
    state: PlayerUiState,
    cover: (String) -> String?,
    /** The episode that follows, between podcasts. */
    next: EpisodeWithPodcast?,
    onClose: (() -> Unit)?,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSleep: (Int) -> Unit,
    onGoToPodcast: () -> Unit,
    onPutAway: () -> Unit,
    onSongAt: (Int) -> Unit,
    onBetween: () -> Unit,
    act: MusicActions,
    /** The song's words, and whether they're still being read. */
    lyrics: Lyrics? = null,
    lyricsLoading: Boolean = false,
) {
    val s = d.byId[state.songId]
    var scrubbing by remember(state.songId) { mutableStateOf(false) }
    var scrub by remember(state.songId) { mutableFloatStateOf(0f) }
    var sleepOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(false) }
    var words by rememberSaveable { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val long = state.durationMs.coerceAtLeast(1)
    val pos = if (scrubbing) (scrub * long).toLong() else state.positionMs

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // The words fill what's left of the screen; on a very low one everything scrolls.
    val fill = words && maxHeight >= 520.dp
    Column(Modifier.fillMaxSize().then(if (fill) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Filled.ExpandMore, "Close player") }
            Text(
                if (state.music) "Song ${d.queue.index + 1} of ${d.queue.ids.size}" else "Between podcasts · song ${state.gapSong} of ${state.gapSongs}",
                style = MaterialTheme.typography.labelLarge, color = quiet, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (state.music) TextButton(onClick = onPutAway) { Text("Back to podcasts") }
            else Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Never in random mixes") }, onClick = { menu = false; state.songId?.let { act.setNever(listOf(it), true) } })
                    DropdownMenuItem(text = { Text("Music between podcasts") }, onClick = { menu = false; onBetween() })
                }
            }
        }
        if (!words) BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { MusicArt(s?.let { cover(it.albumId) }, (maxWidth * 0.78f).coerceAtMost(340.dp), 16.dp) }
        if (!words) Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (words) MusicArt(s?.let { cover(it.albumId) }, 52.dp, 8.dp)
            Column(Modifier.weight(1f).padding(start = if (words) 12.dp else 0.dp)) {
                Text(s?.title ?: state.title, style = if (words) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(s?.artist ?: state.podcastTitle, s?.album.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (s != null) StarRow(d.given[s.id] ?: 0, Modifier.align(Alignment.Start).offset(x = (-6).dp)) { act.star(listOf(s.id), it) }
        if (words) LyricsView(lyrics, lyricsLoading, pos, onSeek, if (fill) Modifier.weight(1f).padding(vertical = 8.dp).fillMaxWidth() else Modifier.height(240.dp).fillMaxWidth())
        else Spacer(Modifier.height(12.dp))
        Slider(
            value = if (scrubbing) scrub else (state.positionMs.toFloat() / long).coerceIn(0f, 1f),
            onValueChange = { scrubbing = true; scrub = it },
            onValueChangeFinished = { onSeek((scrub * (long - 1)).toLong()); scrubbing = false },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(Durations.clock(pos / 1000), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text("-" + Durations.clock((long - pos).coerceAtLeast(0) / 1000), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.SkipPrevious, "Previous song", Modifier.size(36.dp)) }
            FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(80.dp), shape = CircleShape) {
                Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play", Modifier.size(48.dp))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.SkipNext, "Next song", Modifier.size(36.dp)) }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            val part = Modifier.weight(1f)
            if (state.music) {
                val q = d.queue
                Tool(Icons.Filled.Shuffle, "Shuffle", part, on = q.shuffled) { act.shuffle(!q.shuffled) }
                Tool(
                    if (q.repeat == Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat", part, on = q.repeat != Repeat.OFF,
                    what = when (q.repeat) { Repeat.OFF -> null; Repeat.ALL -> "all"; Repeat.ONE -> "this song" },
                ) { act.repeat() }
                Tool(Icons.Filled.Tune, "Sound", part, on = d.eq.on) { sound = true }
            }
            Tool(Icons.Filled.Lyrics, "Lyrics", part, on = words) { words = !words }
            if (state.music) Tool(Icons.AutoMirrored.Filled.QueueMusic, "Queue", part) { queue = true }
            Box(part) {
                val label = when {
                    state.sleepEndOfEpisode -> "Song end"
                    state.sleepAtMillis > 0 -> "${((state.sleepAtMillis - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min"
                    else -> "Sleep"
                }
                Tool(Icons.Filled.Bedtime, label, Modifier.fillMaxWidth(), on = label != "Sleep") { sleepOpen = true }
                DropdownMenu(sleepOpen, { sleepOpen = false }) {
                    listOf(5, 15, 30, 45, 60).forEach { m -> DropdownMenuItem(text = { Text("$m minutes") }, onClick = { onSleep(m); sleepOpen = false }) }
                    DropdownMenuItem(text = { Text("End of this song") }, onClick = { onSleep(Commands.SLEEP_END_OF_EPISODE); sleepOpen = false })
                    DropdownMenuItem(text = { Text("Off") }, onClick = { onSleep(0); sleepOpen = false })
                }
            }
        }
        if (s != null && !words) FameCard(s) { act.moreLike(s) }
        if (next != null && !words) Card(Modifier.fillMaxWidth().padding(top = 14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f))) {
            Column(Modifier.padding(16.dp)) {
                Text("Next podcast", style = MaterialTheme.typography.labelMedium, color = quiet)
                Text(next.episode.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(next.podcastTitle, next.episode.durationSec?.let { Durations.short((it - next.episode.positionMs / 1000).coerceAtLeast(0)) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = quiet)
                Button(onClick = onGoToPodcast, modifier = Modifier.padding(top = 10.dp)) { Text("Go to the podcast") }
            }
        }
        Spacer(Modifier.height(if (words) 8.dp else 24.dp))
    }
    }
    if (sound) SoundSheet(d.eq, act::setEq, parts = s?.let { song -> { PartsTab(song, d, act) } }) { sound = false }
    if (queue) QueueSheet(d, state, onSongAt, act) { queue = false }
}

/** The EQ of all music on this phone, and beside it the [parts] of the song that plays. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SoundSheet(eq: MusicEq, onChange: ((MusicEq) -> MusicEq) -> Unit, parts: (@Composable () -> Unit)? = null, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // The sliders move at once; what's chosen is written down when a finger lets go.
        var moving by remember { mutableStateOf<MusicEq?>(null) }
        val now = moving ?: eq
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text("Sound", style = MaterialTheme.typography.titleLarge)
            var eqShown by rememberSaveable { mutableStateOf(parts == null) }
            if (parts != null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                SegmentedButton(!eqShown, { eqShown = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Parts") }
                SegmentedButton(eqShown, { eqShown = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("EQ") }
            }
            if (!eqShown) { parts?.invoke(); return@Column }
            ToggleRow("EQ for music", eq.on) { on -> onChange { it.copy(on = on) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EqPreset.entries.forEach { p -> FilterChip(eq.on && eq.preset == p, { onChange { it.copy(on = true, preset = p) } }, { Text(p.label) }) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                now.bands.forEachIndexed { i, db ->
                    EqBand(MusicEq.name(i), db, now.on, Modifier.weight(1f), onMove = { v -> moving = (moving ?: eq).with(i, v) }) { moving?.let { m -> onChange { m } }; moving = null }
                }
            }
            Text(
                "Low sounds are on the left, high ones on the right. For all music on this phone. Podcasts keep their own sound settings.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp),
            )
        }
    }

/** An upright slider for one band, in whole dB. */
@Composable
private fun EqBand(name: String, db: Float, on: Boolean, modifier: Modifier, onMove: (Float) -> Unit, onDone: () -> Unit) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    val v = db.roundToInt()
    val move by rememberUpdatedState(onMove)
    val done by rememberUpdatedState(onDone)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceVariant
    val knob = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Text(if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0", style = MaterialTheme.typography.labelMedium, color = quiet, maxLines = 1)
    Canvas(
        Modifier.padding(vertical = 6.dp).fillMaxWidth().height(180.dp)
            .semantics {
                contentDescription = "$name hertz"
                stateDescription = "$v decibels"
                progressBarRangeInfo = ProgressBarRangeInfo(db, -MusicEq.MOST..MusicEq.MOST, 23)
                setProgress { to -> move(to.roundToInt().toFloat()); done(); true }
            }
            .pointerInput(Unit) {
                val r = 12.dp.toPx()
                fun at(y: Float) = move((((1 - (y - r) / (size.height - 2 * r)) * 2 - 1) * MusicEq.MOST).coerceIn(-MusicEq.MOST, MusicEq.MOST).roundToInt().toFloat())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Taken at once, or the sheet would move along with the finger.
                    down.consume()
                    at(down.position.y)
                    drag(down.id) { it.consume(); at(it.position.y) }
                    done()
                }
            },
    ) {
        val r = 12.dp.toPx()
        val x = size.width / 2
        val y = r + (1 - (db / MusicEq.MOST + 1) / 2) * (size.height - 2 * r)
        drawLine(track, Offset(x, r), Offset(x, size.height - r), 5.dp.toPx(), StrokeCap.Round)
        drawCircle(knob, r, Offset(x, y))
    }
    Text(name, style = MaterialTheme.typography.labelMedium, color = quiet, maxLines = 1)
}

@Composable
private fun Tool(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, on: Boolean = false, /** Said to a screen reader: how it's set. */ what: String? = null, onClick: () -> Unit,
) {
    val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    TextButton(onClick = onClick, modifier = if (on) modifier.semantics { stateDescription = what ?: "on" } else modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = tint)
            Text(label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(d: PhoneMusic, state: PlayerUiState, onSongAt: (Int) -> Unit, act: MusicActions, onDismiss: () -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss) {
    val q = d.queue
    LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = (q.index - 1).coerceAtLeast(0))) {
        itemsIndexed(q.ids, key = { _, id -> id }) { i, id ->
            val s = d.byId[id]
            val now = id == state.songId
            Row(Modifier.fillMaxWidth().clickable { onSongAt(i) }.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(s?.title ?: "A song that's no longer here", color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, fontWeight = if (now) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s?.artist.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!now) IconButton(onClick = { act.drop(id) }) { Icon(Icons.Filled.Close, "Take out of the queue") }
            }
        }
    }
}

/** The setting: music between podcasts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BetweenScreen(d: PhoneMusic, act: MusicActions, onBack: () -> Unit) {
    val b = d.between
    var picking by remember { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    fun set(block: (Between) -> Between) = act.setBetween(block)
    @Composable
    fun Head(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
    @Composable
    fun Choice(on: Boolean, label: String, detail: String?, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().selectable(on, onClick = onClick).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(on, onClick)
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = quiet)
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Music between podcasts") }, navigationIcon = { BackButton(onBack) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Column(Modifier.padding(horizontal = 16.dp)) { ToggleRow("Play music between podcasts", b.on) { on -> set { it.copy(on = on) } } }
            if (d.here.isEmpty()) Text("There's no music on this phone yet. Until there is, the next podcast starts straight away.", style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = Modifier.padding(horizontal = 16.dp))
            Head("What")
            val from = d.playlists.filter { it.id in b.from }
            Choice(!b.inOrder, "Random mix", "From: " + if (from.isEmpty()) "all the music on this phone" else from.joinToString { it.name }) { if (b.inOrder) set { it.copy(inOrder = false) } else picking = true }
            val list = d.playlist(b.list)
            Choice(b.inOrder, "Set songs", list?.let { "${it.name}, in its order, going on where it stopped" } ?: "A playlist in its order, going on where it stopped") { if (!b.inOrder && list != null) set { it.copy(inOrder = true) } else { set { it.copy(inOrder = true) }; picking = true } }
            TextButton(onClick = { picking = true }, modifier = Modifier.padding(start = 44.dp)) { Text(if (b.inOrder) "Choose the playlist" else "Choose the playlists") }
            val lacking = (if (b.inOrder) listOfNotNull(list) else from).filter { d.played(it).isEmpty() }
            if (lacking.isNotEmpty()) Row(Modifier.padding(start = 56.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${lacking.joinToString { it.name }}: not on this phone yet", style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.weight(1f))
                if (lacking.any { !d.shared.keeps(it.id) }) TextButton(onClick = { lacking.forEach { act.keep(it.id, true) } }) { Text("Get from the PC") }
            }
            Head("How much")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                listOf("1 song", "2 songs", "3 songs", "By time").forEachIndexed { i, t ->
                    val on = if (i == 3) b.minutes != null else b.minutes == null && b.songs == i + 1
                    SegmentedButton(on, { set { if (i == 3) it.copy(minutes = it.minutes ?: 10) else it.copy(songs = i + 1, minutes = null) } }, SegmentedButtonDefaults.itemShape(i, 4), icon = {}) { Text(t, maxLines = 1) }
                }
            }
            if (b.minutes != null) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 20).forEach { m -> FilterChip(b.minutes == m, { set { it.copy(minutes = m) } }, { Text("$m min") }) }
            }
            Head("When")
            GapEvery.entries.forEach { e -> Choice(b.every == e, e.label, null) { set { it.copy(every = e) } } }
            Text(
                "Songs play at normal speed and about as loud as the podcasts, and come in and go out softly. Then the podcast goes on at its own speed. This is for the phone; the PC has its own setting.",
                style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(16.dp),
            )
        }
    }
    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text(if (b.inOrder) "Which playlist" else "Mix from") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!b.inOrder) Row(Modifier.fillMaxWidth().clickable { set { it.copy(from = emptySet()) } }, verticalAlignment = Alignment.CenterVertically) { Checkbox(b.from.isEmpty(), { set { it.copy(from = emptySet()) } }); Text("All the music on this phone") }
                d.playlists.forEach { p ->
                    val pick = { if (b.inOrder) { set { it.copy(list = p.id) }; picking = false } else set { it.copy(from = if (p.id in it.from) it.from - p.id else it.from + p.id) } }
                    Row(Modifier.fillMaxWidth().clickable(onClick = pick), verticalAlignment = Alignment.CenterVertically) {
                        if (b.inOrder) RadioButton(b.list == p.id, pick) else Checkbox(p.id in b.from, { pick() })
                        Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${d.played(p).size} here", style = MaterialTheme.typography.bodySmall, color = quiet)
                    }
                }
                if (d.playlists.isEmpty()) Text("No playlists yet.", color = quiet)
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Done") } },
    )
}

/** What plays after an episode, between two rows of Up Next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GapLine(key: String, gap: Gap?, d: PhoneMusic, act: MusicActions, onSettings: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val list = gap?.songs.orEmpty().mapNotNull { d.byId[it] }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        if (list.isEmpty()) {
            if (gap != null) Text("No music here · change", style = MaterialTheme.typography.labelMedium, color = quiet, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().clickable { menu = true }.padding(8.dp))
        } else Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), RoundedCornerShape(12.dp)).clickable { menu = true }.padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    if (list.size == 1) list[0].title else if (gap?.byHand == true) songs(list.size) + " you picked" else songs(list.size),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(if (list.size == 1) (if (gap?.byHand == true) "You picked this one" else list[0].artist) else list.joinToString { it.title }, Durations.short(list.sumOf { it.durationMs } / 1000)).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Filled.MoreVert, "Change the music here", tint = quiet, modifier = Modifier.padding(12.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            val b = act.between
            if (gap?.byHand != true && list.isNotEmpty() && !d.between.inOrder) DropdownMenuItem(text = { Text("Other songs") }, onClick = { menu = false; b.others(key) })
            DropdownMenuItem(text = { Text("Pick songs…") }, onClick = { menu = false; picking = true })
            if (list.isNotEmpty()) DropdownMenuItem(text = { Text("No music here") }, onClick = { menu = false; b.set(key, emptyList()) })
            if (gap?.byHand == true) DropdownMenuItem(text = { Text("As usual") }, onClick = { menu = false; b.asUsual(key) })
            DropdownMenuItem(text = { Text("Music between podcasts…") }, onClick = { menu = false; onSettings() })
        }
    }
    if (picking) PickSongs(list.map { it.id }, d, { picking = false }) { picking = false; act.between.set(key, it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickSongs(had: List<String>, d: PhoneMusic, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    var words by remember { mutableStateOf("") }
    var on by remember { mutableStateOf(had) }
    val found = remember(words, d.here) { app.podcastplayer.core.music.SongRule(words = words).apply(d.here, d.plays, 0).take(200) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (on.isEmpty()) "Pick songs" else songs(on.size)) },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(words, { words = it }, placeholder = { Text("Song, artist or album") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.height(320.dp)) {
                    itemsIndexed(found, key = { _, s -> s.id }) { _, s ->
                        val flip = { on = if (s.id in on) on - s.id else on + s.id }
                        Row(Modifier.fillMaxWidth().clickable(onClick = flip), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(s.id in on, { flip() })
                            Column {
                                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(s.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = on.isNotEmpty(), onClick = { onDone(on) }) { Text("Play these here") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
