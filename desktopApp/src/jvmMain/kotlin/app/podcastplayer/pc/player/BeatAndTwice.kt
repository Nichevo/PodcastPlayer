package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.music.Beat
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.music.SongTwice
import kotlin.math.roundToInt

private enum class Pace(val label: String, val from: Int, val to: Int) { STROLL("Stroll", 90, 110), WALK("Walk", 110, 130), RUN("Run", 150, 180) }

private const val SLOWEST = 60
private const val FASTEST = 200
private const val STEP = 5
private val Pale = Color(0xFFDAD6F0)

/** A playlist that fills itself with songs to walk or run to. */
@Composable
internal fun BeatPanel(desk: MusicDesk, d: MusicData, onClose: () -> Unit) = PanelBox {
    var pace by remember { mutableStateOf<Pace?>(Pace.WALK) }
    var from by remember { mutableStateOf(Pace.WALK.from) }
    var to by remember { mutableStateOf(Pace.WALK.to) }
    var doubles by remember { mutableStateOf(true) }
    var starred by remember { mutableStateOf(false) }
    var even by remember { mutableStateOf(true) }
    val rule = SongRule(
        picked = mapOf(SongFacet.SPEED to setOf(Beat(from, to, doubles).key)) + if (starred) mapOf(SongFacet.STARRED to setOf(SongRule.STARRED)) else emptyMap(),
        sort = if (even) SongSort.BPM else SongSort.ARTIST,
    )
    val fits = remember(d.songs, d.plays, rule) { rule.apply(d.songs, d.plays, System.currentTimeMillis()) }
    val bars = remember(d.songs) {
        IntArray((FASTEST - SLOWEST) / STEP).also { n -> d.songs.forEach { s -> s.bpm?.let { b -> n[((b - SLOWEST) / STEP).toInt().coerceIn(0, n.size - 1)]++ } } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("New playlist by beat", fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("Close") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pace.entries.forEach { p -> Pill("${p.label} ${p.from}–${p.to}", pace == p) { pace = p; from = p.from; to = p.to } }
        Pill("My own", pace == null) { pace = null }
    }
    Column(Modifier.widthIn(max = 620.dp).padding(top = 4.dp)) {
        val most = bars.max().coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            bars.forEachIndexed { i, n ->
                val at = SLOWEST + i * STEP
                Box(Modifier.weight(1f).fillMaxHeight((n.toFloat() / most).coerceAtLeast(0.03f)).background(if (at >= from && at < to) Accent else Pale, RoundedCornerShape(2.dp)))
            }
        }
        if (pace == null) RangeSlider(
            from.toFloat()..to.toFloat(), { r -> from = r.start.roundToInt(); to = r.endInclusive.roundToInt().coerceAtLeast(from + 1) }, valueRange = SLOWEST.toFloat()..FASTEST.toFloat(), modifier = Modifier.fillMaxWidth().height(32.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$SLOWEST beats a minute", color = Quiet, fontSize = 12.sp)
            Text("$from to $to", color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("$FASTEST", color = Quiet, fontSize = 12.sp)
        }
    }
    Column(Modifier.widthIn(max = 620.dp)) {
        Choice("Count half and double speed too", "A song at ${(from + to) / 4} also fits ${(from + to) / 2}", doubles) { doubles = it }
        Choice("Only starred songs", null, starred) { starred = it }
        Choice("Keep the beat even", "Each song is close to the one before", even) { even = it }
    }
    val unknown = d.songs.count { it.bpm == null }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Button(enabled = fits.isNotEmpty(), onClick = {
            desk.naming = Triple("Save as a playlist", (pace?.label ?: "By beat") + " $from–$to") { name ->
                desk.playlist = desk.music.newPlaylist(name, rule = rule)
                onClose(); desk.query = ""; desk.tab(MusicTab.PLAYLISTS)
            }
        }) { Text("Save as a playlist") }
        Column {
            Text(if (fits.isEmpty()) "No songs fit" else "${songs(fits.size)}, ${hm(fits.sumOf { it.durationMs })}", fontWeight = FontWeight.SemiBold)
            Text(
                "It fills itself as you add music, and can go to the phone." + if (unknown > 0) " ${songs(unknown)} ${if (unknown == 1) "has" else "have"} no beat counted${if (d.counting != null) " yet" else ""}." else "",
                color = Quiet, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Choice(title: String, about: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = 14.sp)
        about?.let { Text(it, color = Quiet, fontSize = 12.sp) }
    }
    Switch(on, onChange)
}

/** Songs that are there more than once: which copy stays, and the ones that are hidden. */
@Composable
internal fun TwicePage(desk: MusicDesk, d: MusicData, modifier: Modifier, onClose: () -> Unit) {
    /** By group: the copy that's kept, when it isn't the best one. */
    val kept = remember { mutableStateMapOf<Set<String>, String>() }
    fun keep(t: SongTwice) = kept[t.ids]?.takeIf { it in t.ids } ?: t.copies[0].song.id
    fun hide(some: List<SongTwice>) {
        val copies = some.flatMap { t -> val k = keep(t); (t.ids - k).map { it to k } }.toMap()
        val undo = desk.music.hide(copies)
        desk.chosen = emptySet(); desk.syncSoon()
        desk.say(if (copies.size == 1) "1 copy hidden" else "${"%,d".format(copies.size)} copies hidden") { undo(); desk.syncSoon() }
    }
    val hidden = remember(d.files, d.hidden) { d.files.filter { it.song.id in d.hidden && it.song.id !in d.byId }.sortedBy { it.song.title.lowercase() } }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Songs you have twice", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Indigo, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            Text(
                if (d.twice.isEmpty()) "No songs that are there more than once."
                else "${songs(d.twice.size)}, ${"%,d".format(d.twice.sumOf { it.copies.size })} copies. The best sounding copy is kept. The others are only hidden: your files are never changed.",
                color = Quiet, fontSize = 13.sp,
            )
            if (d.twice.isNotEmpty()) {
                Button(onClick = { hide(d.twice) }, modifier = Modifier.padding(top = 10.dp)) { Text("Hide the extra copies") }
                Text("Plays, stars and playlists go to the copy that stays. Live versions and remixes are left alone.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        items(d.twice, key = { it.ids.min() }) { t ->
            val best = t.copies.first { it.song.id == keep(t) }.song
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SongCover(desk.music, best, d.coversMade, Modifier.size(40.dp), round = 6)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(best.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${best.artist} · ${clock(best.durationMs)}", color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { hide(listOf(t)) }) { Text("Hide the other" + if (t.copies.size > 2) "s" else "") }
                    TextButton(onClick = { desk.music.setApart(t.ids, true); desk.say("Not taken for the same song any more") { desk.music.setApart(t.ids, false) } }) { Text("Not the same song", color = Quiet) }
                }
                t.copies.forEach { c ->
                    val stays = c.song.id == best.id
                    Row(Modifier.fillMaxWidth().clickable { kept[t.ids] = c.song.id }.padding(start = 52.dp, top = 5.dp, bottom = 5.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("▶", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { desk.player.play(listOf(c.song.id)) }.padding(end = 10.dp))
                        Text(c.label + if (c.song.album.isBlank()) "" else ", from ${c.song.album}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(if (stays) "Keep" else "Hide", color = if (stays) Accent else Quiet, fontWeight = if (stays) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.sp)
                    }
                }
            }
        }
        if (hidden.isNotEmpty()) {
            item(key = "hidden") {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Hidden copies ${"%,d".format(hidden.size)}", fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.weight(1f))
                    TextButton(onClick = { desk.music.unhide(hidden.map { it.song.id }); desk.syncSoon() }) { Text("Show them all again") }
                }
            }
            items(hidden, key = { "h" + it.song.id }) { c ->
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${c.song.title} · ${c.song.artist}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(c.label + if (c.song.album.isBlank()) "" else ", from ${c.song.album}", color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("Show again", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { desk.music.unhide(listOf(c.song.id)); desk.syncSoon() })
                }
            }
        }
    }
}

/** Songs that were taken off the list, to put back. */
@Composable
internal fun RemovedPage(desk: MusicDesk, d: MusicData, modifier: Modifier, onClose: () -> Unit) {
    val list = remember(d.files, d.removed) { d.files.map { it.song }.filter { it.id in d.removed }.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.disc }, { it.track }, { it.title.lowercase() })) }
    LazyColumn(modifier) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Removed from your music", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Indigo, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            Text("They stay off the list when the folders are looked through again. Your files are never changed.", color = Quiet, fontSize = 13.sp)
            val gone = d.removed.size - list.size
            if (gone > 0) Text("${songs(gone)} of them ${if (gone == 1) "has" else "have"} no file in your folders now.", color = Quiet, fontSize = 13.sp)
            if (list.size > 1) TextButton(onClick = { desk.putBack(list.map { it.id }) }) { Text("Put them all back") }
        }
        items(list, key = { it.id }) { s ->
            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 10.dp))
                Text(listOf(s.artist, s.album).filter { it.isNotBlank() }.joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 10.dp))
                Text("Put back", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { desk.putBack(listOf(s.id)) })
            }
        }
    }
}
