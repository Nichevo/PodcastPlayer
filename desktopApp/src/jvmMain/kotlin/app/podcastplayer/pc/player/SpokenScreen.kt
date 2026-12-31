package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.sync.SharedClip
import app.podcastplayer.core.sync.Star
import app.podcastplayer.core.sync.SyncEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private val Found = Color(0xFFFFE9A8)

/** What the Search page looks through. */
enum class SpokenView { ALL, STARRED, CLIPS }

/** The Search page as it was left, while the app is open. */
class SpokenDesk {
    var query by mutableStateOf("")
    var view by mutableStateOf(SpokenView.ALL)
    /** Under the starred ones: only those with 5 stars, or 4, and so on. Empty for all. */
    var numbers by mutableStateOf(emptySet<Int>())
    var found by mutableStateOf<SpokenFound?>(null)
    var looking by mutableStateOf(false)
    /** Episodes of which every place is shown. */
    var open by mutableStateOf(emptySet<String>())
    var deleted by mutableStateOf<SharedClip?>(null)
}

internal fun marked(text: String, words: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    if (words.isNotEmpty()) for (r in Spoken.marks(text, words)) addStyle(SpanStyle(background = Found), r.first, r.last + 1)
}

private fun Star.episode() = SyncEpisode(key, feedUrl, guid, title, podcastTitle, audioUrl.orEmpty(), artworkUrl, publishedAt, durationMs)

/** Search in what was said, the starred episodes and the clips. */
@Composable
internal fun SpokenPage(desk: SpokenDesk, clipper: Clipper, lib: Library, stats: StatsState, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode, Long) -> Unit) {
    val marks by clipper.marks.data.collectAsState()
    val data by lib.data.collectAsState()
    val changed by Net.resultsChanged.collectAsState()
    val known = remember(data.episodes, stats.infos, marks.stars, data.podcasts) {
        Known(data.episodes, stats.infos.values, marks.starred.map { it.episode() }) { feed -> data.podcasts.firstOrNull { it.feedUrl == feed }?.artworkUrl }
    }
    val allStars = remember(marks.stars, data.episodes) {
        (marks.starred.map { data.episodes[it.key] ?: it.episode() } + data.episodes.values.filter { marks.of(it) > 0 && it.key !in marks.stars }).sortedByDescending { it.publishedAt }
    }
    // Only the ones with one of the picked numbers of stars.
    val stars = remember(allStars, marks.stars, desk.numbers) { if (desk.numbers.isEmpty()) allStars else allStars.filter { marks.of(it) in desk.numbers } }
    val words = remember(desk.query) { Spoken.words(desk.query) }
    val only = if (desk.view == SpokenView.STARRED) stars.map { it.key }.toSet() else null
    LaunchedEffect(desk.query, desk.view, only, changed) {
        if (words.isEmpty() || desk.view == SpokenView.CLIPS) { desk.found = null; desk.looking = false; return@LaunchedEffect }
        desk.looking = true
        delay(350)
        val found = withContext(Dispatchers.IO) { Spoken.find(desk.query, known, only) { !isActive } }
        if (found != null) { desk.found = found; desk.looking = false; desk.open = emptySet() }
    }
    val clips = remember(marks.clips, words) {
        marks.kept.filter { c -> val t = Spoken.fold("${c.clip.text} ${c.clip.note.orEmpty()} ${c.clip.episodeTitle} ${c.clip.podcastTitle}"); words.all { Spoken.said(t, it) >= 0 } }
    }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        PageTop("Search what was said", desk.query, { desk.query = it }, "Words from an episode, or \"a few words\" together")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("All transcripts", desk.view == SpokenView.ALL) { desk.view = SpokenView.ALL }
            Toggle("Starred" + allStars.size.let { if (it > 0) " $it" else "" }, desk.view == SpokenView.STARRED) { desk.view = SpokenView.STARRED }
            Toggle("Clips" + marks.kept.size.let { if (it > 0) " $it" else "" }, desk.view == SpokenView.CLIPS) { desk.view = SpokenView.CLIPS }
            if (desk.view == SpokenView.STARRED) (5 downTo 1).forEach { n ->
                val count = allStars.count { marks.of(it) == n }
                if (count > 0 || n in desk.numbers) Toggle("★".repeat(n) + " $count", n in desk.numbers) { desk.numbers = if (n in desk.numbers) desk.numbers - n else desk.numbers + n }
            }
        }
        Spacer(Modifier.height(10.dp))
        val f = desk.found
        Text(
            when {
                desk.view == SpokenView.CLIPS -> when {
                    marks.kept.isEmpty() -> "No clips yet. Press Clip under a playing episode to keep what was just said, or pick lines in a transcript."
                    clips.isEmpty() -> "No clip has those words."
                    else -> "${clips.size} ${if (clips.size == 1) "clip" else "clips"}, the same here and on the phone."
                }
                words.isEmpty() -> if (desk.view == SpokenView.STARRED) (if (allStars.isEmpty()) "No starred episodes yet. The stars are next to each episode." else "${stars.size} starred, the same here and on the phone.")
                    else "Looks through every transcript this PC and the phone made or fetched."
                desk.looking || f == null -> "Looking…"
                f.places == 0 -> "Not said in the ${f.looked} transcripts there are" + (if (only != null) " of starred episodes." else ".")
                else -> "${f.places} ${if (f.places == 1) "place" else "places"} in ${f.episodes.size} ${if (f.episodes.size == 1) "episode" else "episodes"}. Click one to play from there."
            },
            color = Quiet, fontSize = 13.sp,
        )
        desk.deleted?.let { d ->
            LaunchedEffect(d) { delay(10_000); desk.deleted = null }
            Text("Clip deleted. Undo", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { clipper.bringBack(d.id); desk.deleted = null }.padding(vertical = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            when {
                desk.view == SpokenView.CLIPS -> items(clips, key = { it.id }) { c ->
                    val e = known.episode(c.key) ?: known.of(c.clip)
                    ClipRow(c, words, e, clipper, onPlay = { e?.let { onPlay(it, c.clip.startMs) } }) { desk.deleted = c }
                }
                words.isEmpty() -> if (desk.view == SpokenView.STARRED) items(stars, key = { it.key }) { e ->
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) { Heading(e, false, marks.of(e), clipper, onSelect) }
                }
                f != null -> items(f.episodes, key = { it.episode.key }) { s -> FoundIn(s, words, marks.of(s.episode), s.episode.key in desk.open, clipper, onSelect, onPlay) { desk.open += s.episode.key } }
            }
        }
    }
}

@Composable
private fun Heading(e: SyncEpisode, lost: Boolean, stars: Int, clipper: Clipper, onSelect: (SyncEpisode) -> Unit) = EpisodeMenu(e) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !lost) { onSelect(e) }, verticalAlignment = Alignment.CenterVertically) {
        ArtworkBox(e.artworkUrl, 40.dp, tile(e.feedUrl))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(e.podcastTitle.ifBlank { null }, date(e.publishedAt), if (lost) "not in your shows any more" else null).joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!lost) Stars(stars) { clipper.star(e, it) }
    }
}

@Composable
private fun FoundIn(s: SpokenIn, words: List<String>, stars: Int, open: Boolean, clipper: Clipper, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode, Long) -> Unit, onOpen: () -> Unit) =
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Heading(s.episode, s.lost, stars, clipper, onSelect)
        Spacer(Modifier.height(4.dp))
        val few = if (open || s.hits.size <= FEW + 1) s.hits else s.hits.take(FEW)
        for (h in few) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !s.lost && h.timed) { onSelect(s.episode); onPlay(s.episode, h.startMs) }.padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            Text(if (h.timed) clock(h.startMs) else "", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(64.dp))
            Text(marked(h.text, words), fontSize = 14.sp, lineHeight = 20.sp)
        }
        if (few.size < s.hits.size) Text("${s.hits.size - few.size} more", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onOpen).padding(start = 70.dp, top = 2.dp, bottom = 4.dp))
    }

private const val FEW = 5
