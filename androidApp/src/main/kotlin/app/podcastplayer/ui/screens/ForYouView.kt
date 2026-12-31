package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.music.Mix
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.NewSongs
import app.podcastplayer.core.music.Popularity
import app.podcastplayer.core.music.Song
import app.podcastplayer.music.MusicActions
import app.podcastplayer.music.PhoneMusic
import app.podcastplayer.music.songs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** "For you": mixes of the songs that are on the phone, and songs that aren't in the music at all, which the PC finds. */
@Composable
internal fun ForYouView(d: PhoneMusic, cover: (String) -> String?, act: MusicActions) {
    val day = LocalDate.now().toEpochDay()
    var mixes by remember { mutableStateOf<List<Mix>?>(null) }
    // Not with every song that's heard: the mixes stay as they are while you listen.
    LaunchedEffect(d.songs, d.files.size, d.given, d.never, day) { mixes = withContext(Dispatchers.Default) { d.forYou(System.currentTimeMillis(), day).mixes(d.here) } }
    val sampled by act.sample.key.collectAsState()
    DisposableEffect(Unit) { onDispose { act.sample.stop() } }
    val wanted = remember(d.shared.wants, d.songs) { NewSongs.wanted(d.shared.wants, d.songs) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "own") { Head("From your own music") }
        val m = mixes
        if (m != null && m.isEmpty()) item(key = "none") {
            Text("Give a few songs stars, or play some: mixes are made from those, with the songs on this phone.", color = quiet, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        items(m.orEmpty(), key = { it.kind.name }) { mix ->
            fun play() = act.play(mix.songs.map { it.id })
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Play") { play() }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Four(mix.songs, cover)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(mix.kind.title, style = MaterialTheme.typography.bodyLarge)
                    Text(if (mix.kind == Mix.Kind.LIKE_STARS) "${songs(mix.songs.size)}, ${mix.kind.about}" else mix.kind.about, style = MaterialTheme.typography.bodySmall, color = quiet)
                }
                IconButton(onClick = { play() }) { Icon(Icons.Filled.PlayArrow, "Play ${mix.kind.title}", tint = MaterialTheme.colorScheme.primary) }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
        item(key = "new") {
            Head("Songs you don't have")
            Text(
                if (d.suggested.isEmpty()) "Your PC finds these, from the artists you like. If there are none yet, open Music, For you on the PC and connect ListenBrainz." else "▶ plays 30 seconds. \"Want\" keeps it on a list, here and on the PC.",
                style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        items(d.suggested.take(12), key = { "n:" + it.key }) { NewRow(it, sampled == it.key, act) }
        if (d.suggested.any { it.preview != null }) item(key = "apple") { Text("30 seconds and covers provided courtesy of iTunes.", style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        if (wanted.isNotEmpty()) {
            item(key = "wanted") { Head("Songs you want") }
            items(wanted, key = { "w:" + it.first }) { (_, w) ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(w.artist, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { act.want(NewSong(w.title, w.artist), null) }) { Text("Take off") }
                }
            }
            item(key = "leaves") { Text("A song leaves this list once your PC has it.", style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        }
    }
}

@Composable
private fun Head(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp))

/** Four of its albums, or one when there aren't four. */
@Composable
private fun Four(list: List<Song>, cover: (String) -> String?) {
    val four = remember(list) { list.distinctBy { it.albumId }.mapNotNull { cover(it.albumId) }.take(4) }
    if (four.size < 4) MusicArt(four.firstOrNull(), 56.dp)
    else Column(Modifier.clip(RoundedCornerShape(8.dp))) { four.chunked(2).forEach { two -> Row { two.forEach { MusicArt(it, 28.dp, 0.dp) } } } }
}

@Composable
private fun NewRow(s: NewSong, playing: Boolean, act: MusicActions) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val open = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledIconButton(onClick = { act.sample.toggle(s) }, enabled = s.preview != null, modifier = Modifier.size(44.dp)) {
            Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (playing) "Stop" else "Play 30 seconds of ${s.title}")
        }
        Box(Modifier.padding(start = 10.dp)) { MusicArt(s.cover, 44.dp) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(s.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(s.artist, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.why, style = MaterialTheme.typography.bodySmall, color = quiet)
        }
        TextButton(onClick = { act.want(s, true) }) { Text("Want") }
    }
    Row(Modifier.fillMaxWidth().padding(start = 114.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s.popularity?.let { "Popularity $it" }.orEmpty(), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.weight(1f))
        s.link?.let { l -> TextButton(onClick = { runCatching { open.openUri(l) } }) { Text("Apple Music", style = MaterialTheme.typography.bodySmall) } }
        TextButton(onClick = { act.want(s, false) }) { Text("Not for me", style = MaterialTheme.typography.bodySmall, color = quiet) }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

/** On a song's page: how well known it is and what that number stands for, and a mix that starts from it. */
@Composable
internal fun FameCard(s: Song, onMoreLike: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val n = s.popularity
    if (n != null) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Popularity $n", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text("of 100", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator(progress = { n / 100f }, drawStopIndicator = {}, gapSize = 0.dp, modifier = Modifier.fillMaxWidth())
            Text(Popularity.said(s).orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    OutlinedButton(onClick = onMoreLike, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Text("  Play more like this") }
}
