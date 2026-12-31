package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.flow.debounce
import java.awt.GraphicsEnvironment

/** What plays, for the keys on the keyboard: the same one as in the player bar. */
fun onNow(player: Player, desk: BookDesk, songs: MusicDesk): OnNow? {
    songs.player.now.value.let { n -> n.song?.takeIf { songs.inFront }?.let { return OnNow(Turn.Who.MUSIC, it.title, it.artist, n.playing) } }
    desk.player.now.value.let { n -> n.book?.takeIf { desk.inFront }?.let { return OnNow(Turn.Who.BOOK, it.title, it.author, n.playing) } }
    return player.now.value.let { n -> n.episode?.let { OnNow(Turn.Who.PODCAST, it.title, it.podcastTitle, n.playing) } }
}

/** A key on the keyboard was pressed. Next and previous are other songs, and for speech they skip, as on the phone. */
fun pressed(key: MediaKeys.Press, player: Player, desk: BookDesk, songs: MusicDesk) {
    val n = onNow(player, desk, songs) ?: return
    val by = when (key) {
        MediaKeys.Press.PLAY, MediaKeys.Press.PAUSE -> {
            if (n.playing != (key == MediaKeys.Press.PLAY)) when (n.who) { Turn.Who.MUSIC -> songs.player.toggle(); Turn.Who.BOOK -> desk.player.toggle(); else -> player.toggle() }
            return
        }
        MediaKeys.Press.NEXT -> Prefs.value.skipForwardSec * 1000L
        MediaKeys.Press.PREVIOUS -> -Prefs.value.skipBackSec * 1000L
    }
    when (n.who) {
        Turn.Who.MUSIC -> if (by > 0) songs.player.next() else songs.player.previous()
        Turn.Who.BOOK -> desk.player.skip(by)
        else -> player.skip(by)
    }
}

private val Size = DpSize(700.dp, 84.dp)

/** A small player that stays in front of other programs. It's dragged by any part without a button. */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
fun MiniPlayer(player: Player, desk: BookDesk, songs: MusicDesk, clipper: Clipper, icon: Painter, onKey: (KeyEvent) -> Boolean, onOpen: () -> Unit) {
    val spot = remember { place() }
    val state = rememberWindowState(position = spot, size = Size)
    Window(onCloseRequest = onOpen, state = state, title = "PodcastPlayer mini", icon = icon, undecorated = true, resizable = false, alwaysOnTop = true, onKeyEvent = onKey) {
        LaunchedEffect(Unit) {
            snapshotFlow { state.position }.debounce(500).collect { p -> if (p is WindowPosition.Absolute) Prefs.change { it.copy(miniX = p.x.value.toInt(), miniY = p.y.value.toInt()) } }
        }
        WindowDraggableArea { MiniContent(player, desk, songs, clipper, onOpen) }
    }
}

/** Where it was put, if there's still a screen there; else at the bottom right. */
private fun place(): WindowPosition {
    val screens = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds } }.getOrDefault(emptyList())
    val x = Prefs.value.miniX; val y = Prefs.value.miniY
    // All of it on that screen: it may have been put there when it was smaller.
    if (x != null && y != null) screens.firstOrNull { it.contains(x + 60, y + 30) }?.let { s ->
        return WindowPosition(x.coerceAtMost(s.x + s.width - Size.width.value.toInt()).coerceAtLeast(s.x).dp, y.coerceAtMost(s.y + s.height - Size.height.value.toInt()).coerceAtLeast(s.y).dp)
    }
    val main = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull() ?: return WindowPosition(Alignment.BottomEnd)
    return WindowPosition((main.x + main.width - Size.width.value - 24).dp, (main.y + main.height - Size.height.value - 24).dp)
}

@Composable
private fun MiniContent(player: Player, desk: BookDesk, songs: MusicDesk, clipper: Clipper, onOpen: () -> Unit) {
    val pod by player.now.collectAsState()
    val book by desk.player.now.collectAsState()
    val music by songs.player.now.collectAsState()
    val marks by clipper.marks.data.collectAsState()
    val musicData by songs.music.data.collectAsState()
    val bookData by desk.books.data.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    Column(Modifier.fillMaxSize().background(Color.White).border(1.dp, Color(0xFFD9D4FA))) {
        Row(Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val s = music.song; val b = book.book; val e = pod.episode
            when {
                s != null && songs.inFront -> {
                    SongCover(songs.music, s, musicData.coversMade, Modifier.size(56.dp))
                    Titles(s.title, s.artist, Modifier.weight(1f))
                    Key("|◀") { songs.player.previous() }
                    PlayKey(music.playing) { songs.player.toggle() }
                    Key("▶|") { songs.player.next() }
                    Stars(musicData.given[s.id] ?: 0) { songs.star(listOf(s.id), it) }
                }
                b != null && desk.inFront -> {
                    Cover(desk.books, b, bookData.coversMade, Modifier.size(56.dp))
                    Titles(b.title, listOfNotNull(b.author.ifBlank { null }, left(b.durationMs - book.positionMs, book.speed)).joinToString(" · "), Modifier.weight(1f))
                    Key("⟲ ${prefs.skipBackSec}") { desk.player.skip(-prefs.skipBackSec * 1000L) }
                    PlayKey(book.playing) { desk.player.toggle() }
                    Key("${prefs.skipForwardSec} ⟳") { desk.player.skip(prefs.skipForwardSec * 1000L) }
                    BookStars(desk, b.id)
                }
                e != null -> {
                    ArtworkBox(e.artworkUrl, 56.dp, tile(e.feedUrl))
                    Titles(e.title, listOfNotNull(e.podcastTitle.ifBlank { null }, if (pod.durationMs > 0) left(pod.durationMs - pod.positionMs, pod.speed) else null).joinToString(" · "), Modifier.weight(1f))
                    Key("⟲ ${prefs.skipBackSec}") { player.skip(-prefs.skipBackSec * 1000L) }
                    PlayKey(pod.playing) { player.toggle() }
                    Key("${prefs.skipForwardSec} ⟳") { player.skip(prefs.skipForwardSec * 1000L) }
                    Stars(marks.of(e)) { clipper.star(e, it) }
                    // The clip is made in the big window, where there's room for its words.
                    Key("Clip") { clipper.clip(); onOpen() }
                }
                else -> Titles("Nothing is playing", "Start something in the big window", Modifier.weight(1f))
            }
            VolumeControl()
            Key("⤢", 18, onOpen)
        }
        val part = when {
            music.song != null && songs.inFront -> music.positionMs.toFloat() / music.song!!.durationMs.coerceAtLeast(1)
            book.book != null && desk.inFront -> book.positionMs.toFloat() / book.book!!.durationMs.coerceAtLeast(1)
            else -> pod.positionMs.toFloat() / pod.durationMs.coerceAtLeast(1)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).background(Soft)) { Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(Accent)) }
    }
}

private fun left(ms: Long, speed: Float) = "${hm((ms.coerceAtLeast(0) / speed.coerceAtLeast(0.5f)).toLong())} left"

@Composable
private fun Titles(title: String, line: String, modifier: Modifier) = Column(modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.Center) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (line.isNotBlank()) Text(line, color = Quiet, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Key(label: String, size: Int = 13, onClick: () -> Unit) = Box(
    Modifier.height(36.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 7.dp), contentAlignment = Alignment.Center,
) { Text(label, color = Accent, fontSize = size.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false) }

@Composable
private fun PlayKey(playing: Boolean, onClick: () -> Unit) {
    Spacer(Modifier.width(2.dp))
    Box(Modifier.size(38.dp).clip(CircleShape).background(Indigo).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Text(if (playing) "❚❚" else "▶", color = Color.White, fontSize = 13.sp) }
    Spacer(Modifier.width(2.dp))
}
