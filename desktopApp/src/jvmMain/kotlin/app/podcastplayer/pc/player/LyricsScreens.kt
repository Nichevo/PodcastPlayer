package app.podcastplayer.pc.player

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.music.Lrc
import app.podcastplayer.core.music.LrcLib
import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.LyricsFrom
import app.podcastplayer.core.music.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Border = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)

/** The words of the song that's on: the line that's sung stands out, and the list moves along. */
@Composable
internal fun LyricsPane(desk: MusicDesk, song: Song, now: MusicNow) = Pane(scroll = false) {
    val state by desk.words.state.collectAsState()
    val known = state.known[song.id]
    val prefs by Prefs.flow.collectAsState()
    val scope = rememberCoroutineScope()
    val words = remember(song.id, known?.hash) { desk.words.of(song.id) }
    var searching by remember(song.id) { mutableStateOf(false) }
    var pasting by remember(song.id) { mutableStateOf(false) }
    // The song that's on goes before the others.
    LaunchedEffect(song.id) { desk.words.wake() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Lyrics", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { desk.lyricsShown = false }) { Text("Close") }
    }
    if (words != null) {
        Lines(words, now.positionMs, Modifier.weight(1f)) { desk.player.seekTo(it) }
        Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(Border))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (words.from) { LyricsFrom.FILE -> "From the song's file."; LyricsFrom.LRCLIB -> "From LRCLIB."; LyricsFrom.PASTED -> "Put in by you." } + if (words.timed) "" else " No times.",
                color = Quiet, fontSize = 13.sp, maxLines = 1, softWrap = false,
            )
            Act("Wrong song?") { searching = true }
        }
    } else Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp)).background(Soft).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val looking = state.asking == song.id || known == null || !known.byHand && !known.instrumental && known.askedAt == 0L && prefs.lyrics && song.artist.isNotBlank()
        Text(
            when {
                looking && state.problem != null -> "${state.problem}. It's tried again later."
                looking -> "Looking for the lyrics"
                known?.instrumental == true -> "Nobody sings in this one, says LRCLIB."
                else -> "No lyrics found for this song."
            },
            textAlign = TextAlign.Center, fontSize = 14.sp,
        )
        if (state.asking != song.id) OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { desk.words.again(song); desk.syncSoon() } }, modifier = Modifier.padding(top = 12.dp)) { Text("Look again") }
        TextButton(onClick = { searching = true }) { Text("Search by another name") }
        TextButton(onClick = { pasting = true }) { Text("Paste them in") }
    }
    fun choose(l: Lyrics?) { searching = false; pasting = false; scope.launch(Dispatchers.IO) { desk.words.choose(song.id, l); desk.syncSoon() } }
    if (searching) FindLyrics(desk.words, song, has = words != null, onPaste = { searching = false; pasting = true }, onClose = { searching = false }, onPick = ::choose)
    if (pasting) PasteLyrics(song, { pasting = false }, ::choose)
}

@Composable
private fun Act(label: String, onClick: () -> Unit) =
    Text(label, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp))

@Composable
private fun Lines(words: Lyrics, positionMs: Long, modifier: Modifier, onJump: (Long) -> Unit) {
    val lines = words.lines
    val list = rememberLazyListState()
    // The player's place is up to a third of a second old.
    val at = Lrc.at(lines, positionMs + 150)
    var touched by remember(words) { mutableLongStateOf(0L) }
    LaunchedEffect(words) { list.scrollToItem(0) }
    LaunchedEffect(words, at) {
        // Reading on ahead isn't disturbed.
        if (at < 0 || System.currentTimeMillis() - touched < 5_000) return@LaunchedEffect
        val third = -list.layoutInfo.viewportSize.height / 3
        if (list.layoutInfo.visibleItemsInfo.any { it.index == at }) list.animateScrollToItem(at, third) else list.scrollToItem(at, third)
    }
    LazyColumn(
        modifier.fillMaxWidth().pointerInput(words) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) touched = System.currentTimeMillis() }
        },
        state = list, contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        itemsIndexed(lines) { i, l ->
            Text(
                l.text, fontSize = if (i == at) 18.sp else 15.sp, lineHeight = if (i == at) 24.sp else 21.sp, fontWeight = if (i == at) FontWeight.Bold else FontWeight.Normal,
                color = when { i == at -> Indigo; i < at -> Color(0xFFA9A5C4); words.timed -> Quiet; else -> Color.Unspecified },
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).then(l.atMs?.let { ms -> Modifier.clickable { touched = 0; onJump(ms) } } ?: Modifier).padding(vertical = if (words.timed) 6.dp else 2.dp),
            )
        }
    }
}

/** Picks the right song at LRCLIB. */
@Composable
private fun FindLyrics(words: SongWords, song: Song, has: Boolean, onPaste: () -> Unit, onClose: () -> Unit, onPick: (Lyrics?) -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(LrcLib.bare(song.title)) }
    var artist by remember { mutableStateOf(song.artist) }
    var hits by remember { mutableStateOf<List<LrcLib.Hit>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun search() {
        if (busy || title.isBlank()) return
        busy = true
        problem = null
        scope.launch {
            try { hits = withContext(Dispatchers.IO) { words.search(title, artist) } } catch (e: java.io.IOException) { problem = e.message } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { search() }
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose, title = { Text("Lyrics for \"${song.title}\"", fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title") }, modifier = Modifier.weight(1f).typing())
                    OutlinedTextField(artist, { artist = it }, singleLine = true, label = { Text("Artist") }, modifier = Modifier.weight(1f).typing())
                    Button(onClick = ::search, enabled = !busy && title.isNotBlank()) { Text("Search") }
                }
                LazyColumn(Modifier.padding(top = 10.dp).height(260.dp)) {
                    val none = problem ?: if (busy) "Searching" else if (hits?.isEmpty() == true) "LRCLIB has nothing by that name. Try it without the artist." else null
                    if (none != null) item { Text(none, color = if (problem != null) Red else Quiet, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                    if (!busy) items(hits.orEmpty(), key = { it.id }) { h ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(h.lyrics) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(h.trackName.orEmpty(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(h.artistName, h.albumName).filter { it.isNotBlank() }.joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (h.lyrics?.timed == true) Text("follows the music", color = Accent, fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp))
                            Text(clock(((h.duration ?: 0.0) * 1000).toLong()), color = Quiet, fontSize = 12.sp)
                        }
                    }
                }
                Text("This song is ${clock(song.durationMs)} long.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
        dismissButton = {
            Row {
                if (has) TextButton(onClick = { onPick(null) }) { Text("No lyrics for this song") }
                TextButton(onClick = onPaste) { Text("Paste them in") }
            }
        },
    )
}

@Composable
private fun PasteLyrics(song: Song, onClose: () -> Unit, onDone: (Lyrics?) -> Unit) {
    var text by remember { mutableStateOf("") }
    val made = remember(text) { Lyrics.of(text, LyricsFrom.PASTED) }
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose, title = { Text("Paste the lyrics of \"${song.title}\"", fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, placeholder = { Text("Lines with times in front, such as [00:12.30], follow the music.") }, modifier = Modifier.fillMaxWidth().height(300.dp).typing())
                if (made?.timed == true) Text("These follow the music.", color = Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { Button(onClick = { onDone(made) }, enabled = made != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** The switch in Settings, and how far it is. */
@Composable
internal fun LyricsSettings(desk: MusicDesk) {
    val prefs by Prefs.flow.collectAsState()
    val d by desk.music.data.collectAsState()
    val state by desk.words.state.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Find lyrics for my music", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(if (prefs.lyrics) "Looks in your files first, then asks LRCLIB" else "Off: only lyrics that are in your files", color = Quiet, fontSize = 13.sp)
        }
        Switch(prefs.lyrics, onCheckedChange = { on -> Prefs.change { it.copy(lyrics = on) }; desk.words.wake() })
    }
    if (d.songs.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Soft).padding(14.dp)) {
        val have = remember(state.known, d.byId) { state.known.filter { (id, w) -> w.from != null && id in d.byId }.values }
        Text("%,d of %,d songs have lyrics".format(have.size, d.songs.size), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        LinearProgressIndicator(progress = { have.size.toFloat() / d.songs.size }, color = Accent, trackColor = Color(0xFFDAD6F0), gapSize = 0.dp, drawStopIndicator = {}, modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth())
        Text(
            "%,d of them follow the music".format(have.count { it.timed }) + (state.problem?.let { " · $it" } ?: if (state.busy) " · still looking" else ""),
            color = Quiet, fontSize = 13.sp,
        )
    }
    Text("To look one up, the song's title, artist, album and length go to LRCLIB, a free lyrics database. Your files stay on the PC.", color = Quiet, fontSize = 13.sp)
}
