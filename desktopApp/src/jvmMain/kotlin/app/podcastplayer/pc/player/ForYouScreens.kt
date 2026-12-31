package app.podcastplayer.pc.player

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.music.Mix
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.NewSongs
import app.podcastplayer.core.music.Song
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

private val Border = Color(0xFFE6E3F5)
private val Track = Color(0xFFDAD6F0)

/** How well known a song is: a bar and its number. Nothing for a song without one. */
@Composable
internal fun FameBar(popularity: Int?) {
    if (popularity == null) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "Popularity $popularity of 100" }) {
        Box(Modifier.width(44.dp).height(5.dp).clip(CircleShape).background(Track)) { Box(Modifier.fillMaxHeight().fillMaxWidth(popularity / 100f).background(Accent)) }
        Text("$popularity", color = Quiet, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
    }
}

/** Today's mixes; null while they're being made. They stay as they are while you listen, and change with the day, the music or the stars. */
@Composable
internal fun mixesOf(desk: MusicDesk, d: MusicData): List<Mix>? {
    val of = listOf(d.songs.size, d.given, d.never, d.songs.count { it.listeners != null }, LocalDate.now())
    LaunchedEffect(of) { if (desk.mixes?.first != of) desk.mixes = of to withContext(Dispatchers.Default) { desk.forYou(d).mixes() } }
    return desk.mixes?.second?.mapNotNull { m -> m.songs.filter { it.id in d.byId }.takeIf { it.isNotEmpty() }?.let { Mix(m.kind, it) } }
}

@Composable
internal fun ForYouBody(desk: MusicDesk, d: MusicData, prefs: PlayerPrefs) {
    val mixes = mixesOf(desk, d)
    val news by desk.fame.news.collectAsState()
    val state by desk.fame.state.collectAsState()
    val sampled by desk.sample.key.collectAsState()
    val failed by desk.sample.failed.collectAsState()
    val wanted = remember(d.wants, d.songs) { NewSongs.wanted(d.wants, d.songs) }
    if (desk.codeShown) CodeDialog(desk) { desk.codeShown = false }
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "own") {
            Title("From your own music", if (mixes.isNullOrEmpty()) null else "Picked from your stars, what you play, genres and beat")
            when {
                mixes == null -> {}
                mixes.isEmpty() -> Text("Give a few songs stars, or play some: mixes are made from those.", color = Quiet, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
                else -> Row(Modifier.padding(top = 10.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    mixes.forEach { MixCard(desk, d, it, Modifier.weight(1f).fillMaxHeight()) }
                    // As wide as when there are three.
                    repeat(3 - mixes.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item(key = "new") {
            Spacer(Modifier.height(18.dp))
            Title("Songs you don't have", "▶ plays 30 seconds. \"I want it\" keeps it on a list for you.".takeIf { news.isNotEmpty() })
            if (news.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        !prefs.songFame -> "Switched off in Settings."
                        state.needsCode -> "These come from ListenBrainz, and so does how popular songs are. It wants to know who asks: that takes a free account."
                        state.problem != null -> "${state.problem}. It's tried again by itself."
                        state.busy || state.of > state.done -> "Being looked for, artist by artist. The ones you like most go first."
                        else -> "Nothing yet. Give songs by a few artists stars, or play some."
                    },
                    color = Quiet, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
                )
                if (!prefs.songFame) TextButton(onClick = { Prefs.change { it.copy(songFame = true) }; desk.fame.wake() }) { Text("Switch on") }
                else if (state.needsCode) TextButton(onClick = { desk.codeShown = true }) { Text("Set it up") }
            }
        }
        items(news.take(SongFame.SHOWN), key = { "n:" + it.key }) { NewSongRow(desk, it, playing = sampled == it.key, failed = failed == it.key) }
        if (news.any { it.preview != null }) item(key = "apple") { Text("30 seconds and covers provided courtesy of iTunes.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
        if (wanted.isNotEmpty()) {
            item(key = "wanted") {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Title("Songs you want", "A song leaves this list once it's in your music folders.") }
                    TextButton(onClick = {
                        desk.say(if (copyText(wanted.joinToString("\n") { it.second.said })) "${songs(wanted.size)} copied, one on each line" else "Couldn't copy: another program has the clipboard. Try again.")
                    }) { Text("Copy the list") }
                }
            }
            items(wanted, key = { "w:" + it.first }) { (_, w) ->
                Column {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(w.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(" · ${w.artist}", color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            val s = NewSong(w.title, w.artist)
                            desk.fame.want(s, null)
                            desk.say("\"${w.title}\" taken off your list") { desk.fame.want(s, true) }
                        }) { Text("Take off") }
                    }
                    Line()
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Title(text: String, about: String?) = Column {
    Text(text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
    if (about != null) Text(about, color = Quiet, fontSize = 13.sp)
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().height(1.dp).background(Border))

@Composable
private fun MixCard(desk: MusicDesk, d: MusicData, m: Mix, modifier: Modifier) {
    val open = desk.mix == m.kind
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(if (open) Track else Soft)
            .clickable(onClickLabel = "Show its songs") { desk.mix = if (open) null else m.kind; desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false }.padding(14.dp),
    ) {
        Mosaic(desk.music, m.songs, m.kind.title, d.coversMade, Modifier.size(96.dp))
        Text(m.kind.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
        Text(about(m), color = Quiet, fontSize = 13.sp, lineHeight = 17.sp)
        Spacer(Modifier.weight(1f))
        Text("▶ Play", color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { desk.player.play(m.songs.map(Song::id), shuffle = false) }.padding(vertical = 4.dp))
    }
}

private fun about(m: Mix) = if (m.kind == Mix.Kind.LIKE_STARS) "${songs(m.songs.size)}, ${m.kind.about}" else m.kind.about

@Composable
private fun NewSongRow(desk: MusicDesk, s: NewSong, playing: Boolean, failed: Boolean) = Column {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val can = s.preview != null
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(if (can) Indigo else Track).clickable(enabled = can, onClickLabel = if (playing) "Stop" else "Play 30 seconds") { desk.sample.toggle(s) },
            contentAlignment = Alignment.Center,
        ) { Text(if (playing) "■" else "▶", color = Color.White, fontSize = 13.sp) }
        ArtworkBox(s.cover, 40.dp, tile(s.artist))
        Column(Modifier.weight(1f)) {
            Row {
                Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(" · ${s.artist}", color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(if (failed) "The 30 seconds couldn't be played" else s.why, color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        s.link?.let { l -> Text("Apple Music ↗", color = Accent, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.clickable { runCatching { Desktop.getDesktop().browse(URI(l)) } }) }
        Box(Modifier.width(76.dp)) { FameBar(s.popularity) }
        OutlinedButton(onClick = { desk.want(s, true) }) { Text("I want it", maxLines = 1, softWrap = false) }
        Text("Not for me", color = Quiet, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.clickable { desk.want(s, false) }.padding(vertical = 6.dp))
    }
    Line()
}

/** How to get the code of a ListenBrainz account, and where to paste it. */
@Composable
private fun CodeDialog(desk: MusicDesk, onClose: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    var trying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose,
        title = { Text("Connect ListenBrainz") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. Open ListenBrainz and make a free account, or sign in.")
                OutlinedButton(onClick = { runCatching { Desktop.getDesktop().browse(URI(SongFame.CODE_PAGE)) } }) { Text("Open ListenBrainz ↗") }
                Text("2. On its settings page, copy the \"User token\".")
                Text("3. Paste it here.")
                OutlinedTextField(code, { code = it; wrong = null }, singleLine = true, placeholder = { Text("User token") }, isError = wrong != null, modifier = Modifier.fillMaxWidth().typing())
                wrong?.let { Text(it, color = Color(0xFFB3261E), fontSize = 13.sp) }
                Text("PodcastPlayer only asks it things. What you play isn't sent.", color = Quiet, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(enabled = code.isNotBlank() && !trying, onClick = {
                trying = true
                scope.launch {
                    val said = withContext(Dispatchers.IO) { desk.fame.useCode(code) }
                    trying = false
                    if (said == null) onClose() else wrong = said
                }
            }) { Text(if (trying) "Trying it" else "Connect") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** The switch in Settings, and how far it is. */
@Composable
internal fun FameSettings(desk: MusicDesk) {
    val prefs by Prefs.flow.collectAsState()
    val d by desk.music.data.collectAsState()
    val state by desk.fame.state.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Look up how popular songs are, and find new ones", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(if (prefs.songFame) "Asks ListenBrainz, where people keep what they play" else "Off: \"For you\" only has mixes from your own music", color = Quiet, fontSize = 13.sp)
        }
        Switch(prefs.songFame, onCheckedChange = { on -> Prefs.change { it.copy(songFame = on) }; desk.fame.wake() })
    }
    if (prefs.songFame) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (prefs.listenBrainz.isBlank()) "Needs a free ListenBrainz account" else state.problem?.takeIf { state.needsCode } ?: "Connected to ListenBrainz", fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (prefs.listenBrainz.isNotBlank()) TextButton(onClick = { desk.fame.useCode("") }) { Text("Disconnect") }
        if (state.needsCode || prefs.listenBrainz.isBlank()) OutlinedButton(onClick = { desk.codeShown = true }) { Text("Set it up") }
    }
    if (desk.codeShown) CodeDialog(desk) { desk.codeShown = false }
    if (d.songs.isNotEmpty() && state.of > 0) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Soft).padding(14.dp)) {
        Text("%,d of %,d artists looked up".format(state.done, state.of), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        LinearProgressIndicator(progress = { state.done.toFloat() / state.of }, color = Accent, trackColor = Track, gapSize = 0.dp, drawStopIndicator = {}, modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth())
        Text("%s have a number".format(songs(remember(d.songs) { d.songs.count { it.popularity != null } })) + (state.problem?.let { " · $it" } ?: if (state.busy) " · still looking" else ""), color = Quiet, fontSize = 13.sp)
    }
    Text("The names of your artists go to MusicBrainz and ListenBrainz, and the songs that are suggested to Apple for 30 seconds to hear. Which files you have and what you play stays here.", color = Quiet, fontSize = 13.sp)
}
