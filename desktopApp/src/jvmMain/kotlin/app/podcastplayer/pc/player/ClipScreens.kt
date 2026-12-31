package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.sync.SharedClip
import app.podcastplayer.core.sync.SyncEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Gold = Color(0xFFE0A21B)
private val Border = Color(0xFFE6E3F5)
private val Bar = Color(0xFFCBC6EC)

/** Five stars to click: the third gives three, and the one it has now takes them all off. */
@Composable
internal fun Stars(given: Int, size: Int = 15, modifier: Modifier = Modifier, onGive: (Int) -> Unit) {
    var over by remember { mutableStateOf(0) }
    Row(modifier) {
        (1..5).forEach { n ->
            val hover = remember { MutableInteractionSource() }
            val here by hover.collectIsHoveredAsState()
            LaunchedEffect(here) { if (here) over = n else if (over == n) over = 0 }
            Box(
                Modifier.size((size + 2).dp, (size + 10).dp).hoverable(hover)
                    .clickable(hover, null, onClickLabel = if (n == given) "Take the stars off" else "Give $n of 5 stars") { onGive(if (n == given) 0 else n) },
                contentAlignment = Alignment.Center,
            ) { Text(if (n <= given) "★" else "☆", color = if (n <= given) Gold else if (n <= over) Color(0xFFD9B565) else Color(0xFFB9B4D6), fontSize = size.sp, lineHeight = size.sp) }
        }
    }
}

/** In the menu of a right click: each number of stars, and none. */
internal fun starItems(given: Int?, onGive: (Int) -> Unit): List<ContextMenuItem> =
    (5 downTo 1).filter { it != given }.map { n -> ContextMenuItem("★".repeat(n) + "☆".repeat(5 - n)) { onGive(n) } } + listOfNotNull(ContextMenuItem("No stars") { onGive(0) }.takeIf { given != 0 })

/** At the right: the clip that's being made. */
@Composable
internal fun ClipPane(clipper: Clipper, d: ClipDraft, now: NowPlaying) {
    val profiles by Sound.profiles.collectAsState()
    LaunchedEffect(d.episode.key) { withContext(Dispatchers.IO) { Sound.load(d.episode.key) } }
    fun change(to: ClipDraft) { clipper.draft = to }
    Column(Modifier.width(400.dp).fillMaxHeight().background(Color.White).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Clip", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { clipper.draft = null }) { Text("Close") }
        }
        Text(d.episode.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(d.episode.podcastTitle, color = Quiet, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.height(14.dp))
        Range(d, profiles[d.episode.key], now.positionMs.takeIf { now.episode?.key == d.episode.key }, ::change)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Nudge(clock(d.from), { change(d.start(d.from - 1000)) }) { change(d.start(d.from + 1000)) }
            Text(if (d.seconds < 120) "${d.seconds} seconds" else hm(d.to - d.from), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, softWrap = false)
            Nudge(clock(d.to), { change(d.end(d.to - 1000)) }) { change(d.end(d.to + 1000)) }
        }
        Spacer(Modifier.height(12.dp))
        val text = d.text
        SelectionContainer(Modifier.weight(1f, fill = false)) {
            Text(
                if (text.isBlank()) "No transcript of this part yet. The clip keeps its times." else "“$text”", color = if (text.isBlank()) Quiet else Color.Unspecified, fontSize = 14.sp, lineHeight = 21.sp,
                modifier = Modifier.fillMaxWidth().background(Soft, RoundedCornerShape(10.dp)).verticalScroll(rememberScrollState()).padding(14.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(d.note, { change(d.copy(note = it)) }, placeholder = { Text("A note, if you like") }, modifier = Modifier.fillMaxWidth().typing(), maxLines = 3)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { clipper.save() }) { Text("Save clip") }
            OutlinedButton(enabled = d.episode.audioUrl.isNotBlank(), onClick = { clipper.player.playPart(d.episode, d.from, d.to) }) { Text("Play it") }
        }
        Text("Goes to your clips on the phone too.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

/** A time with a second less and a second more. */
@Composable
private fun Nudge(time: String, less: () -> Unit, more: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    @Composable
    fun step(sign: String, act: () -> Unit) = Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = act), contentAlignment = Alignment.Center) { Text(sign, color = Accent, fontSize = 16.sp) }
    step("−", less)
    Text(time, fontSize = 13.sp, color = Quiet, maxLines = 1, softWrap = false)
    step("+", more)
}

/** How loud it is around the clip, with the clip's part marked. Its two ends can be dragged. */
@Composable
private fun Range(d: ClipDraft, sound: SoundProfile?, positionMs: Long?, onChange: (ClipDraft) -> Unit) {
    val draft by rememberUpdatedState(d)
    val changed by rememberUpdatedState(onChange)
    val loud = remember(sound, d.shown) {
        val from = (d.shown.first / 1000).toInt(); val to = (d.shown.last / 1000).toInt().coerceAtLeast(from + 1)
        (from until to).map { s -> sound?.loudDb?.getOrNull(s)?.takeIf { !it.isNaN() }?.let { ((it + 50f) / 40f).coerceIn(0.06f, 1f) } }
    }
    Canvas(
        Modifier.fillMaxWidth().height(76.dp).background(Color(0xFFFAF9FF), RoundedCornerShape(10.dp)).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val shown = draft.shown
                fun at(x: Float) = shown.first + ((x / size.width).coerceIn(0f, 1f) * (shown.last - shown.first)).toLong()
                val first = at(down.position.x)
                // Whichever end is nearer goes along.
                val start = kotlin.math.abs(first - draft.from) <= kotlin.math.abs(first - draft.to)
                fun move(ms: Long) { val x = draft; changed((if (start) x.start(ms) else x.end(ms)).copy(shown = shown)) }
                move(first)
                drag(down.id) { it.consume(); move(at(it.position.x)) }
                // Let go near an edge: then there's more to see on that side.
                changed(if (start) draft.start(draft.from) else draft.end(draft.to))
            }
        },
    ) {
        val span = (d.shown.last - d.shown.first).coerceAtLeast(1).toFloat()
        fun x(ms: Long) = size.width * ((ms - d.shown.first) / span).coerceIn(0f, 1f)
        val a = x(d.from); val b = x(d.to)
        drawRect(Color(0x335B52D6), Offset(a, 0f), Size(b - a, size.height))
        val step = size.width / loud.size
        loud.forEachIndexed { i, v ->
            val h = size.height * 0.8f * (v ?: 0.12f)
            val mid = i * step + step / 2
            drawRoundRect(if (mid in a..b) Accent else Bar, Offset(mid - step * 0.32f, (size.height - h) / 2), Size(step * 0.64f, h), CornerRadius(step * 0.32f))
        }
        for (e in listOf(a, b)) {
            drawRect(Accent, Offset(e - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
            drawCircle(Accent, 6.dp.toPx(), Offset(e, size.height / 2))
        }
        if (positionMs != null && positionMs in d.shown) drawRect(Color(0xFFE06A7E), Offset(x(positionMs) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}

/** A saved clip in the list. */
@Composable
internal fun ClipRow(c: SharedClip, words: List<String>, episode: SyncEpisode?, clipper: Clipper, onPlay: () -> Unit, onDeleted: () -> Unit) {
    var note by remember(c.id) { mutableStateOf<String?>(null) }
    var copied by remember(c.id) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2_000); copied = false } }
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkBox(episode?.artworkUrl ?: c.artworkUrl, 40.dp, tile(c.clip.feedUrl))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.clip.episodeTitle, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(c.clip.podcastTitle.ifBlank { null }, ClipExport.range(c.clip.startMs, c.clip.endMs), "saved ${date(c.clip.createdAtMillis)}").joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (c.clip.text.isNotBlank()) SelectionContainer { Text(marked("“${c.clip.text}”", words), fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 8.dp)) }
        val n = note
        if (n == null) c.clip.note?.let { Text(marked(it, words), color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        else Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(n, { note = it }, modifier = Modifier.weight(1f).typing(), maxLines = 3)
            Button(onClick = { clipper.note(c.id, n); note = null }) { Text("Save") }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            if (episode != null) Act("Play from here", onPlay)
            Act(if (copied) "Copied" else "Copy") { copied = copyText(ClipExport.shareText(c.clip)) }
            if (n == null) Act(if (c.clip.note == null) "Add a note" else "Change the note") { note = c.clip.note.orEmpty() } else Act("Leave the note") { note = null }
            Act("Delete", Quiet) { clipper.delete(c.id); onDeleted() }
        }
    }
}

@Composable
private fun Act(label: String, color: Color = Accent, onClick: () -> Unit) =
    Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.clickable(onClick = onClick).padding(vertical = 2.dp))

@Composable
private fun Act(label: String, onClick: () -> Unit) = Act(label, Accent, onClick)
