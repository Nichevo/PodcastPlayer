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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncPodcast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date

val Indigo = Color(0xFF2E2A6B)
val Lavender = Color(0xFF8F86FF)
val Accent = Color(0xFF5B52D6)
val Soft = Color(0xFFF1EFFD)
val Quiet = Color(0xFF6B6790)
private val Line = Color(0xFFE6E3F5)
private val AdTint = Color(0xFFFFF4E2)
private val AdText = Color(0xFF8A5A12)
private val Good = Color(0xFF1E7A4F)
private val Tiles = listOf(Color(0xFF7A6FF0), Color(0xFFE98E5B), Color(0xFF4FAE8C), Color(0xFF5B8DEF), Color(0xFFB57AE0), Color(0xFFE06A7E))

private fun tile(key: String) = Tiles[(key.hashCode() and 0x7fffffff) % Tiles.size]

enum class Tab(val label: String) { UP_NEXT("Up Next"), PODCASTS("Podcasts"), PROCESSING("Processing") }

/** The whole player window: navigation, the page, the episode pane and the player bar. */
@Composable
fun PlayerApp(
    lib: Library,
    player: Player,
    sync: SyncLoop,
    processingLabel: String?,
    processing: @Composable () -> Unit,
) {
    val data by lib.data.collectAsState()
    val now by player.now.collectAsState()
    val syncStatus by sync.status.collectAsState()
    var tab by remember { mutableStateOf(Tab.UP_NEXT) }
    var podcast by remember { mutableStateOf<SyncPodcast?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val paneKey = selected ?: now.episode?.key ?: data.upNext.firstOrNull()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Nav(tab, data, processingLabel, syncStatus) { tab = it; if (it == Tab.PODCASTS) podcast = null }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (tab) {
                    Tab.UP_NEXT -> UpNextPage(data, now, onSelect = { selected = it.key }, onPlay = { player.play(it) }, lib = lib, sync = sync)
                    Tab.PODCASTS -> {
                        val p = podcast
                        if (p == null) PodcastsPage(data.podcasts) { podcast = it }
                        else PodcastPage(p, lib, now, onBack = { podcast = null }, onSelect = { selected = it.key }, onPlay = { player.play(it) }, sync = sync)
                    }
                    Tab.PROCESSING -> Column(Modifier.fillMaxSize()) { processing() }
                }
            }
            if (tab != Tab.PROCESSING && paneKey != null) {
                val ep = data.episodes[paneKey] ?: now.episode?.takeIf { it.key == paneKey }
                if (ep != null) EpisodePane(ep, now, player)
            }
        }
        PlayerBar(now, player)
    }
}

// ---------- Navigation ----------

@Composable
private fun Nav(tab: Tab, data: LibraryData, processingLabel: String?, sync: SyncStatus, onTab: (Tab) -> Unit) {
    Column(Modifier.width(220.dp).fillMaxHeight().background(Color(0xFFF7F6FD)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(Indigo, RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(10.dp))
            Text("PodcastPlayer", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Indigo)
        }
        Spacer(Modifier.height(20.dp))
        Tab.entries.forEach { t ->
            val count = when (t) {
                Tab.UP_NEXT -> data.upNext.size.takeIf { it > 0 }?.toString()
                Tab.PODCASTS -> data.podcasts.size.takeIf { it > 0 }?.toString()
                Tab.PROCESSING -> processingLabel
            }
            Row(
                Modifier.fillMaxWidth().background(if (t == tab) Soft else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onTab(t) }.padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(t.label, fontWeight = if (t == tab) FontWeight.SemiBold else FontWeight.Normal, color = if (t == tab) Indigo else Color(0xFF2B2840))
                Spacer(Modifier.weight(1f))
                count?.let { Text(it, color = Quiet, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp)).padding(12.dp)) {
            Text("Phone", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            val phoneAt = data.phone?.writtenAt ?: 0
            Text(
                when {
                    sync.error != null -> "Sync problem: ${sync.error}"
                    data.phone == null -> "Waiting for the phone. Turn on Settings › Export › Sync with the PC player."
                    else -> "Phone shared ${ago(phoneAt)}\nPC synced ${ago(sync.lastAt)}"
                },
                fontSize = 12.sp, color = if (sync.error != null) Color(0xFFB3261E) else Quiet,
            )
        }
    }
}

// ---------- Up Next ----------

@Composable
private fun UpNextPage(data: LibraryData, now: NowPlaying, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, lib: Library, sync: SyncLoop) {
    val queue = data.queue()
    val speed = data.phone?.defaultSpeed ?: 1f
    val leftMs = queue.sumOf { e -> ((e.durationMs ?: 0) - e.positionMs).coerceAtLeast(0) }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        Text("Up Next", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            if (queue.isEmpty()) "Nothing here yet. Up Next comes from the phone, or add episodes from Podcasts."
            else "${queue.size} episodes · ${hm((leftMs / speed).toLong())} at ${speedLabel(speed)}",
            color = Quiet, fontSize = 13.sp,
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(queue, key = { it.key }) { e ->
                EpisodeRow(
                    e, now, onClick = { onSelect(e) }, onPlay = { onPlay(e) },
                    actions = listOf(
                        "↑" to { lib.moveInUpNext(e.key, -1); sync.soon() },
                        "↓" to { lib.moveInUpNext(e.key, 1); sync.soon() },
                        "✕" to { lib.removeFromUpNext(e.key); sync.soon() },
                    ),
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(e: SyncEpisode, now: NowPlaying, onClick: () -> Unit, onPlay: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    val playing = now.episode?.key == e.key
    val result by produceState<PcResult?>(null, e.key) { value = withContext(Dispatchers.IO) { Net.result(e.key) } }
    Row(
        Modifier.fillMaxWidth().background(if (playing) Soft else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkBox(e.artworkUrl, 52.dp, tile(e.feedUrl))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(e.podcastTitle.ifBlank { null }, e.durationMs?.let { hm(it) }, date(e.publishedAt)).joinToString(" · "), color = Quiet, fontSize = 12.sp)
            val r = result
            if (r != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                Chip("Transcript", Color(0xFFE3F4EC), Good)
                r.ads?.let { if (it.isNotEmpty()) Chip("${it.size} ads", AdTint, AdText) }
                if (r.summary != null) Chip("Summary", Soft, Indigo)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                when {
                    playing && now.playing -> "playing"
                    e.played -> "played"
                    e.positionMs > 0 && (e.durationMs ?: 0) > 0 -> "${hm((e.durationMs ?: 0) - e.positionMs)} left"
                    else -> ""
                },
                color = Quiet, fontSize = 12.sp,
            )
            Row {
                TextButton(onClick = onPlay) { Text(if (playing && now.playing) "❚❚" else "▶") }
                actions.forEach { (label, act) -> TextButton(onClick = act) { Text(label, color = Quiet) } }
            }
        }
    }
}

@Composable
private fun Chip(text: String, bg: Color, fg: Color) {
    Text(text, fontSize = 11.sp, color = fg, modifier = Modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

// ---------- Podcasts ----------

@Composable
private fun PodcastsPage(podcasts: List<SyncPodcast>, onOpen: (SyncPodcast) -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        Text("Podcasts", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(if (podcasts.isEmpty()) "Your subscriptions appear once the phone has synced." else "${podcasts.size} shows, from the phone", color = Quiet, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(podcasts, key = { it.feedUrl }) { p ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(p) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtworkBox(p.artworkUrl, 44.dp, tile(p.feedUrl))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(p.title, fontWeight = FontWeight.Medium)
                        p.author?.let { Text(it, color = Quiet, fontSize = 12.sp, maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastPage(p: SyncPodcast, lib: Library, now: NowPlaying, onBack: () -> Unit, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, sync: SyncLoop) {
    val data by lib.data.collectAsState()
    val feed by produceState<Result<ParsedPodcast>?>(null, p.feedUrl) {
        value = withContext(Dispatchers.IO) { runCatching { Net.feed(p.feedUrl) } }
    }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
        TextButton(onClick = onBack) { Text("‹ Podcasts") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkBox(p.artworkUrl, 72.dp, tile(p.feedUrl))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(p.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                p.author?.let { Text(it, color = Quiet) }
            }
        }
        Spacer(Modifier.height(12.dp))
        val f = feed
        when {
            f == null -> Text("Loading episodes…", color = Quiet)
            f.isFailure -> Text("Couldn't load the feed: ${f.exceptionOrNull()?.message}", color = Color(0xFFB3261E))
            else -> {
                val eps = f.getOrThrow().episodes.sortedByDescending { it.publishedAtMillis ?: 0 }.take(150).map { lib.fromFeed(p, it) }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(eps, key = { it.key }) { e0 ->
                        val e = data.episodes[e0.key] ?: e0
                        val queued = e.key in data.upNext
                        EpisodeRow(
                            e, now, onClick = { onSelect(e) }, onPlay = { lib.addToUpNext(e, next = true); onPlay(e); sync.soon() },
                            actions = if (queued) listOf("In Up Next" to {}) else listOf(
                                "Play next" to { lib.addToUpNext(e, next = true); sync.soon() },
                                "+ Up Next" to { lib.addToUpNext(e, next = false); sync.soon() },
                            ),
                        )
                    }
                }
            }
        }
    }
}

// ---------- Episode pane ----------

private enum class PaneTab { TRANSCRIPT, SUMMARY, CHAPTERS }

@Composable
private fun EpisodePane(e: SyncEpisode, now: NowPlaying, player: Player) {
    val result by produceState<PcResult?>(null, e.key) { value = withContext(Dispatchers.IO) { Net.result(e.key) } }
    var tab by remember(e.key) { mutableStateOf(PaneTab.TRANSCRIPT) }
    val isCurrent = now.episode?.key == e.key
    val pos = if (isCurrent) now.positionMs else e.positionMs
    fun jump(ms: Long) { if (isCurrent) player.seekTo(ms) else { player.play(e); player.seekTo(ms) } }

    Column(Modifier.width(400.dp).fillMaxHeight().background(Color.White).padding(20.dp)) {
        Row {
            ArtworkBox(e.artworkUrl, 84.dp, tile(e.feedUrl))
            Spacer(Modifier.width(14.dp))
            Column {
                Text(e.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(e.podcastTitle.ifBlank { null }, date(e.publishedAt)).joinToString(" · "), color = Quiet, fontSize = 12.sp)
                result?.let { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Chip("Processed on PC", Soft, Indigo)
                        Chip(r.model, Soft, Indigo)
                        r.llmModel?.let { Chip(it, Soft, Indigo) }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row {
            PaneTab.entries.forEach { t ->
                val label = t.name.lowercase().replaceFirstChar { it.uppercase() }
                Text(
                    label,
                    color = if (t == tab) Indigo else Quiet,
                    fontWeight = if (t == tab) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.clickable { tab = t }.padding(end = 18.dp, bottom = 6.dp),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        val r = result
        if (r == null) {
            Text("No transcript on this PC for this episode yet. Episodes the helper processes from now on get one here.", color = Quiet, fontSize = 13.sp)
            return@Column
        }
        when (tab) {
            PaneTab.TRANSCRIPT -> Transcript(r, pos, isCurrent && now.playing, ::jump)
            PaneTab.SUMMARY -> Text(r.summary ?: "No summary for this episode (Ollama wasn't used when it was processed).", fontSize = 14.sp, color = if (r.summary == null) Quiet else Color.Unspecified)
            PaneTab.CHAPTERS -> Chapters(r.chapters.orEmpty(), pos, ::jump)
        }
    }
}

@Composable
private fun Transcript(r: PcResult, positionMs: Long, follow: Boolean, onJump: (Long) -> Unit) {
    val state = rememberLazyListState()
    val current = r.segments.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
    LaunchedEffect(current, follow) { if (follow && r.segments.isNotEmpty()) state.animateScrollToItem((current - 2).coerceAtLeast(0)) }
    val ads = r.ads.orEmpty()
    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        itemsIndexed(r.segments) { i, s ->
            val ad = ads.firstOrNull { s.startMs >= it.startMs && s.startMs < it.endMs }
            val bg = when {
                i == current -> Soft
                ad != null -> AdTint
                else -> Color.Transparent
            }
            Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(8.dp)).clickable { onJump(s.startMs) }.padding(8.dp)) {
                Text(clock(s.startMs), color = Quiet, fontSize = 12.sp, modifier = Modifier.width(52.dp))
                Column {
                    val firstOfAd = ad != null && (i == 0 || r.segments[i - 1].startMs < ad.startMs)
                    if (ad != null && firstOfAd) {
                        Text("AD · ${hm(ad.endMs - ad.startMs)} · ${adKind(ad.kind)}", color = AdText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(s.text, fontSize = 14.sp, color = if (ad != null) AdText else Color.Unspecified)
                }
            }
        }
    }
}

private fun adKind(kind: String) = when (kind) {
    LlmPass.KIND_PROMO -> "promo"
    LlmPass.KIND_SELF -> "the show's own plug"
    else -> "sponsor"
}

@Composable
private fun Chapters(chapters: List<AutoChapter>, positionMs: Long, onJump: (Long) -> Unit) {
    if (chapters.isEmpty()) { Text("No chapters for this episode.", color = Quiet, fontSize = 13.sp); return }
    val current = chapters.indexOfLast { it.startMs <= positionMs }
    LazyColumn {
        itemsIndexed(chapters) { i, c ->
            Row(Modifier.fillMaxWidth().background(if (i == current) Soft else Color.Transparent, RoundedCornerShape(8.dp)).clickable { onJump(c.startMs) }.padding(8.dp)) {
                Text(clock(c.startMs), color = Quiet, fontSize = 12.sp, modifier = Modifier.width(56.dp))
                Text(c.title, color = if (c.ad) AdText else Color.Unspecified)
            }
        }
    }
}

// ---------- Player bar ----------

private val speeds = listOf(0.8f, 1f, 1.2f, 1.5f, 1.7f, 1.8f, 1.9f, 2f, 2.1f, 2.2f, 2.3f, 2.5f, 2.75f, 3f)

@Composable
private fun PlayerBar(now: NowPlaying, player: Player) {
    val e = now.episode
    val result by produceState<PcResult?>(null, e?.key) { value = e?.key?.let { withContext(Dispatchers.IO) { Net.result(it) } } }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(enabled = e != null, onClick = { player.skip(-15_000) }) { Text("⟲ 15") }
        Box(
            Modifier.size(48.dp).background(if (e != null) Indigo else Quiet, CircleShape).clickable(enabled = e != null) { player.toggle() },
            contentAlignment = Alignment.Center,
        ) { Text(if (now.playing) "❚❚" else "▶", color = Color.White, fontSize = 18.sp) }
        TextButton(enabled = e != null, onClick = { player.skip(30_000) }) { Text("30 ⟳") }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (e == null) {
                Text("Pick an episode to play", color = Quiet)
            } else {
                Text(e.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dur = now.durationMs.coerceAtLeast(1)
                val pos = dragging?.let { (it * dur).toLong() } ?: now.positionMs
                Slider(
                    value = (pos.toFloat() / dur).coerceIn(0f, 1f),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { player.seekTo((it * dur).toLong()) }; dragging = null },
                    enabled = now.durationMs > 0,
                    modifier = Modifier.height(24.dp),
                )
                Row {
                    Text(clock(pos), color = Quiet, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    val ad = result?.ads?.firstOrNull { pos >= it.startMs && pos < it.endMs - 2_000 }
                    if (ad != null) Text(
                        "Skip ad (${hm(ad.endMs - pos)})", color = AdText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.background(AdTint, RoundedCornerShape(6.dp)).clickable { player.seekTo(ad.endMs) }.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    now.error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp) }
                    Spacer(Modifier.weight(1f))
                    if (now.durationMs > 0) Text("−${clock(((now.durationMs - pos) / now.speed).toLong())} at ${speedLabel(now.speed)}", color = Quiet, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Box {
            OutlinedButton(enabled = e != null, onClick = { speedMenu = true }) { Text(speedLabel(now.speed)) }
            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                speeds.forEach { s -> DropdownMenuItem(text = { Text(speedLabel(s)) }, onClick = { player.setSpeed(s); speedMenu = false }) }
            }
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(enabled = e != null, onClick = { player.markPlayedAndNext() }) { Text("Played ✓") }
    }
}

// ---------- Formatting ----------

fun clock(ms: Long): String = LlmPass.clock(ms.coerceAtLeast(0))

fun hm(ms: Long): String {
    val m = (ms.coerceAtLeast(0) + 30_000) / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} m" else "$m m"
}

fun speedLabel(s: Float): String = (if (s % 1f == 0f) "%.1f" else "%.2f").format(s).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it } + "x"

fun date(ms: Long): String? = if (ms <= 0) null else SimpleDateFormat("d MMM").format(Date(ms))

fun ago(ms: Long): String {
    if (ms <= 0) return "never"
    val m = (System.currentTimeMillis() - ms) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} days ago"
    }
}
