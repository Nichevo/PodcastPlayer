package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import app.podcastplayer.pc.UpdateUi
import app.podcastplayer.pc.Updater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.BookHistory
import app.podcastplayer.core.audio.NamedVoices
import app.podcastplayer.core.audio.PeopleTranscript
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcAd
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncWords
import app.podcastplayer.core.insights.EpisodeAbout
import app.podcastplayer.core.sync.SyncPodcast
import app.podcastplayer.core.transcript.CopyLine
import app.podcastplayer.core.transcript.TranscriptCopy
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.text.SimpleDateFormat
import java.util.Date

val Indigo = Color(0xFF2E2A6B)
val Lavender = Color(0xFF8F86FF)
val Accent = Color(0xFF5B52D6)
val Soft = Color(0xFFF1EFFD)
val Quiet = Color(0xFF6B6790)
private val Line = Color(0xFFE6E3F5)
private val Picked = Color(0xFFD9D4FA)
private val AdTint = Color(0xFFFFF4E2)
private val AdText = Color(0xFF8A5A12)
private val Good = Color(0xFF1E7A4F)
private val Tiles = listOf(Color(0xFF7A6FF0), Color(0xFFE98E5B), Color(0xFF4FAE8C), Color(0xFF5B8DEF), Color(0xFFB57AE0), Color(0xFFE06A7E))

internal fun tile(key: String) = Tiles[(key.hashCode() and 0x7fffffff) % Tiles.size]

/** What a right-click on an episode can do; provided once by [PlayerApp] to every row. */
class EpisodeActions(
    val lib: Library,
    val player: Player,
    val videos: Videos,
    val videoServer: VideoServer,
    val sync: SyncLoop,
    val select: (SyncEpisode) -> Unit,
    val openShow: (String) -> Unit,
    /** Choose the songs that play after an episode. */
    val songsAfter: (SyncEpisode) -> Unit = {},
    val hasMusic: () -> Boolean = { false },
    val clipper: Clipper,
) {
    fun menu(e0: SyncEpisode): List<ContextMenuItem> {
        val e = lib.episode(e0.key) ?: e0
        val d = lib.data.value
        val queued = e.key in d.upNext
        val nowKey = player.now.value.episode?.key
        val isPlaying = nowKey == e.key && player.now.value.playing
        val video = videos.entry(e.key)?.source
        fun done() = sync.soon()
        return buildList {
            add(ContextMenuItem(if (isPlaying) "Pause" else "Play") { if (!queued) lib.addToUpNext(e, next = true); player.play(e); done() })
            add(ContextMenuItem("Show details") { select(e) })
            if (!queued) {
                add(ContextMenuItem("Play next") { lib.addToUpNext(e, next = true); done() })
                add(ContextMenuItem("Add to end of Up Next") { lib.addToUpNext(e, next = false); done() })
            } else {
                if (d.upNext.firstOrNull() != e.key) add(ContextMenuItem("Move to top of Up Next") { lib.moveInUpNext(e.key, -d.upNext.size); done() })
                if (d.upNext.lastOrNull() != e.key) add(ContextMenuItem("Move to bottom of Up Next") { lib.moveInUpNext(e.key, d.upNext.size); done() })
                add(ContextMenuItem("Remove from Up Next") { lib.removeFromUpNext(e.key); done() })
            }
            if (queued && hasMusic()) add(ContextMenuItem("Choose songs to play after it") { songsAfter(e) })
            if (e.played) add(ContextMenuItem("Mark unplayed") { lib.remember(e); lib.markPlayed(e.key, false); lib.log(e.key, "MARKED_UNPLAYED", 0); done() })
            else add(ContextMenuItem("Mark played") {
                if (nowKey == e.key) player.markPlayedAndNext()
                else { lib.remember(e); lib.log(e.key, "MARKED_PLAYED", e.positionMs); lib.markPlayed(e.key, true); done() }
            })
            addAll(starItems(clipper.marks.data.value.of(e)) { clipper.star(e, it) })
            if (video != null) add(ContextMenuItem("Watch video") { videoServer.open(e, if (e.played) 0 else e.positionMs) })
            if (videos.isListed(e.key)) add(ContextMenuItem("Remove from Videos") { videos.remove(e.key) })
            else add(ContextMenuItem(if (video != null) "Add to Videos (save it)" else "Find the video") { videos.add(e) })
            val show = e.podcastTitle.ifBlank { "this show" }
            if (d.podcasts.any { it.feedUrl == e.feedUrl }) {
                if (lib.autoAdd(e.feedUrl)) add(ContextMenuItem("Stop adding new $show episodes to Up Next") { lib.setAutoAdd(e.feedUrl, false); done() })
                else add(ContextMenuItem("Always add new $show episodes to Up Next") { lib.setAutoAdd(e.feedUrl, true); done() })
            }
            add(ContextMenuItem("Go to $show") { openShow(e.feedUrl) })
            if (e.audioUrl.isNotBlank()) add(ContextMenuItem("Copy audio link") {
                copyText(e.audioUrl)
            })
        }
    }
}

val LocalEpisodeActions = staticCompositionLocalOf<EpisodeActions?> { null }

/** Puts [text] on the clipboard; false when another program is holding it. */
internal fun copyText(text: String): Boolean =
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess

/** Which text box has the keyboard, if any: the player keys (Space, arrows) leave typing alone. */
object Typing {
    @Volatile private var owner: Any? = null
    val active: Boolean get() = owner != null
    fun focus(who: Any, focused: Boolean) { if (focused) owner = who else if (owner === who) owner = null }
}

/** Marks a text box, so a Space typed in it doesn't also play or pause. */
@Composable
fun Modifier.typing(): Modifier {
    val me = remember { Any() }
    DisposableEffect(me) { onDispose { Typing.focus(me, false) } }
    return onFocusChanged { Typing.focus(me, it.isFocused) }
}

/** Gives [content] the episode right-click menu. */
@Composable
fun EpisodeMenu(e: SyncEpisode, content: @Composable () -> Unit) {
    val actions = LocalEpisodeActions.current
    if (actions == null || YouTube.isYouTubeOnly(e)) content() else ContextMenuArea(items = { actions.menu(e) }, content = content)
}

enum class Tab(val label: String) {
    UP_NEXT("Up Next"), NEW("New"), VIDEOS("Videos"), PODCASTS("Podcasts"), SEARCH("Search"),
    LIBRARY("Library"), READ_NEXT("Read next"), AUDIOBOOKS("Audiobooks"), EBOOKS("Ebooks"), MUSIC("Music"), DISCOVER("Discover"),
    HISTORY("History"), STATS("Stats"), PROCESSING("Processing"), SETTINGS("Settings"),
}

/** Pages without the episode pane. */
private val BOOK_TABS = setOf(Tab.LIBRARY, Tab.READ_NEXT, Tab.AUDIOBOOKS, Tab.EBOOKS, Tab.MUSIC)

/** The whole player window: navigation, the page, the episode pane and the player bar. */
@Composable
fun PlayerApp(
    lib: Library,
    player: Player,
    sync: SyncLoop,
    news: NewEpisodes,
    statsData: StatsData,
    videos: Videos,
    videoServer: VideoServer,
    discover: Discover,
    youtube: YouTube,
    desk: BookDesk,
    songs: MusicDesk,
    auto: AutoPause,
    updater: Updater,
    clipper: Clipper,
    dropboxConnected: Boolean,
    processingLabel: String?,
    processing: @Composable () -> Unit,
    settings: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val data by lib.data.collectAsState()
    val now by player.now.collectAsState()
    val bookNow by desk.player.now.collectAsState()
    val musicNow by songs.player.now.collectAsState()
    val musicData by songs.music.data.collectAsState()
    val gaps by songs.between.gaps.collectAsState()
    // The episode that songs are being chosen for.
    var songsAfter by remember { mutableStateOf<SyncEpisode?>(null) }
    val bookData by desk.books.data.collectAsState()
    val shelfData by desk.shelves.data.collectAsState()
    val syncStatus by sync.status.collectAsState()
    val updateUi by updater.ui.collectAsState()
    val newState by news.state.collectAsState()
    var tab by remember { mutableStateOf(Tab.UP_NEXT) }
    var podcast by remember { mutableStateOf<SyncPodcast?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    // The episode picked for the pane, kept whole: New, show and video pages list episodes the
    // library doesn't hold until they're queued, so looking them up by key alone found nothing.
    var picked by remember { mutableStateOf<SyncEpisode?>(null) }
    fun select(e: SyncEpisode) { picked = e; selected = e.key }
    // An episode opened from the stats that the library doesn't know (heard long ago).
    var opened by remember { mutableStateOf<SyncEpisode?>(null) }
    var recapYear by remember { mutableStateOf<Int?>(null) }
    val statsState by statsData.state.collectAsState()
    val videoData by videos.data.collectAsState()
    val paneKey = selected ?: now.episode?.key ?: data.upNext.firstOrNull()
    fun fromStats(id: Long): SyncEpisode? {
        val info = statsState.infos[id] ?: return null
        if (info.feedUrl.isBlank()) return null
        val key = PcFiles.key(info.feedUrl, info.guid)
        return data.episodes[key] ?: SyncEpisode(
            key = key, feedUrl = info.feedUrl, guid = info.guid, title = info.title, podcastTitle = info.podcastTitle,
            publishedAt = info.publishedAt, durationMs = info.durationMs, played = info.played, favourite = info.favourite,
            artworkUrl = data.podcasts.firstOrNull { it.feedUrl == info.feedUrl }?.artworkUrl,
        )
    }
    fun openFromStats(id: Long) {
        val e = fromStats(id) ?: return
        if (data.episodes[e.key] == null) opened = e
        selected = e.key
    }
    // Play an episode from the history: resume it, or again from the start (now, next or last in Up Next).
    fun playFromStats(id: Long, how: Again) {
        val e0 = fromStats(id) ?: return
        scope.launch {
            val e = if (e0.audioUrl.isNotBlank()) e0 else {
                val fe = withContext(Dispatchers.IO) { runCatching { Net.feedEpisode(e0.feedUrl, e0.guid) }.getOrNull() } ?: return@launch
                e0.copy(audioUrl = fe.audioUrl, artworkUrl = e0.artworkUrl ?: fe.imageUrl)
            }
            lib.remember(e)
            if (how != Again.RESUME) lib.listenAgain(e.key)
            when (how) {
                Again.RESUME, Again.NOW -> { lib.addToUpNext(e, next = true); player.play(lib.episode(e.key) ?: e) }
                Again.NEXT -> lib.addToUpNext(e, next = true)
                Again.LAST -> lib.addToUpNext(e, next = false)
            }
            sync.soon()
        }
    }
    // Fill in the audio link for an episode opened from the stats, so it can be played.
    LaunchedEffect(opened?.key) {
        val o = opened ?: return@LaunchedEffect
        if (o.audioUrl.isNotBlank()) return@LaunchedEffect
        val fe = withContext(Dispatchers.IO) { runCatching { Net.feedEpisode(o.feedUrl, o.guid) }.getOrNull() } ?: return@LaunchedEffect
        if (opened?.key == o.key) opened = o.copy(audioUrl = fe.audioUrl, artworkUrl = o.artworkUrl ?: fe.imageUrl)
    }

    // Play an episode from a place in it (something found, a clip). One that isn't in the library needs its audio link first.
    fun playAt(e0: SyncEpisode, ms: Long) {
        if (now.episode?.key == e0.key) { player.seekTo(ms); if (!now.playing) player.toggle(); return }
        scope.launch {
            val known = lib.episode(e0.key) ?: e0
            val e = if (known.audioUrl.isNotBlank()) known else {
                val fe = withContext(Dispatchers.IO) { runCatching { Net.feedEpisode(known.feedUrl, known.guid) }.getOrNull() } ?: return@launch
                known.copy(audioUrl = fe.audioUrl, artworkUrl = known.artworkUrl ?: fe.imageUrl)
            }
            lib.addToUpNext(e, next = true)
            player.play(e)
            if (player.now.value.episode?.key == e.key) player.seekTo(ms)
            sync.soon()
        }
    }

    val podcastsDesk = remember { PodcastsDesk() }
    val spokenDesk = remember { SpokenDesk() }
    val shelfDesk = remember { ShelfDesk(desk.shelves, desk.room, desk.maker) }
    val actions = remember(lib, player, videos, videoServer, sync) {
        EpisodeActions(lib, player, videos, videoServer, sync, select = { select(it) },
            openShow = { feed -> lib.data.value.podcasts.firstOrNull { it.feedUrl == feed }?.let { podcast = it; tab = Tab.PODCASTS } },
            songsAfter = { songsAfter = it }, hasMusic = { songs.music.data.value.songs.isNotEmpty() }, clipper = clipper)
    }
    CompositionLocalProvider(LocalEpisodeActions provides actions) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Nav(tab, data, bookData.books.size, musicData.songs.size, shelfData, newState, processingLabel, syncStatus, dropboxConnected, updateUi, onSync = { sync.now() }) {
                tab = it
                if (it == Tab.PODCASTS || it == Tab.DISCOVER) podcast = null
                if (it == Tab.STATS) { recapYear = null; selected = null }
                if (it == Tab.DISCOVER) discover.load(scope)
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (tab) {
                    Tab.UP_NEXT -> UpNextPage(data, now, onSelect = { select(it) }, onPlay = { player.play(it) }, lib = lib, sync = sync, songs = songs, gaps = gaps) { songs.betweenShown = true; songs.foldersShown = false; tab = Tab.MUSIC }
                    Tab.MUSIC -> { songs.linked = dropboxConnected; MusicPage(songs) }
                    Tab.VIDEOS -> VideosPage(videos, youtube, now, onSelect = { select(it) }, onWatch = { e ->
                        val start = if (YouTube.isYouTubeOnly(e)) videos.positionOf(e.key) else (lib.episode(e.key) ?: e).let { if (it.played) 0 else it.positionMs }
                        videoServer.open(e, start)
                    })
                    Tab.NEW -> NewPage(newState, lib, now, statsState, videos, youtube, onSelect = { select(it) }, onPlay = { player.play(it) }, onRefresh = { news.refresh() }, sync = sync)
                    Tab.PODCASTS -> {
                        val p = podcast
                        if (p == null) PodcastsPage(podcastsDesk, lib, newState, statsState, now, onRefresh = { news.refresh() }, onSelect = { select(it) }, onPlay = { player.play(it) }, sync = sync) { podcast = it }
                        else key(p.feedUrl) { PodcastPage(p, lib, now, onBack = { podcast = null }, onSelect = { select(it) }, onPlay = { player.play(it) }, sync = sync) }
                    }
                    Tab.SEARCH -> SpokenPage(spokenDesk, clipper, lib, statsState, onSelect = { select(it) }, onPlay = ::playAt)
                    Tab.AUDIOBOOKS -> BooksPage(desk, dropboxConnected)
                    Tab.LIBRARY, Tab.EBOOKS -> key(tab) { LibraryPage(desk.books, shelfDesk, ebooks = tab == Tab.EBOOKS) { desk.picked = it; tab = Tab.AUDIOBOOKS } }
                    Tab.READ_NEXT -> ReadNextPage(shelfDesk, onListen = { desk.picked = it; tab = Tab.AUDIOBOOKS }) { b -> shelfDesk.picked = b.id; shelfDesk.query = ""; tab = Tab.LIBRARY }
                    Tab.STATS -> {
                        val y = recapYear
                        if (y != null) RecapScreen(statsState.stats, y, onBack = { recapYear = null }, onOpenEpisode = ::openFromStats)
                        else StatsScreen(
                            podcasts = statsState.stats,
                            error = statsState.error.takeIf { statsState.stats == null },
                            note = statsState.writtenAt.takeIf { it > 0 }?.let { "From the phone, ${ago(it)}" },
                            onRetry = { statsData.refreshSoon(); sync.soon() },
                            onOpenEpisode = ::openFromStats,
                            onOpenRecap = { recapYear = it },
                            books = remember(bookData.books, bookData.states, bookData.days, bookData.phoneDays) { BookHistory(bookData.books, bookData.states, bookData.days + bookData.phoneDays) },
                            onOpenBook = { desk.picked = it; tab = Tab.AUDIOBOOKS },
                            songs = musicData.byId, musicDays = musicData.days + musicData.phoneDays,
                        )
                    }
                    Tab.PROCESSING -> Column(Modifier.fillMaxSize()) { processing() }
                    Tab.SETTINGS -> Column(Modifier.fillMaxSize()) { settings() }
                    Tab.DISCOVER -> {
                        val p = podcast
                        if (p == null) DiscoverPage(discover, lib, scope) { podcast = it }
                        else key(p.feedUrl) { PodcastPage(p, lib, now, onBack = { podcast = null }, onSelect = { select(it) }, onPlay = { player.play(it) }, sync = sync, back = "‹ Discover") }
                    }
                    Tab.HISTORY -> HistoryScreen(
                        stats = statsState.stats,
                        error = statsState.error.takeIf { statsState.stats == null },
                        note = statsState.writtenAt.takeIf { it > 0 }?.let { "From the phone, ${ago(it)} (it includes what you played here once the phone has synced)" },
                        onRetry = { statsData.refreshSoon(); sync.soon() },
                        artwork = { feed -> data.podcasts.firstOrNull { it.feedUrl == feed }?.artworkUrl },
                        onOpenEpisode = ::openFromStats,
                        onPlay = ::playFromStats,
                        videoWatches = videoData.watchLog,
                        onWatchVideo = { key -> videoData.episodes[key]?.let { e -> videoServer.open(e, if (videos.isWatched(key)) 0 else videos.positionOf(key)) } },
                    )
                }
            }
            val draft = clipper.draft
            if (draft != null) ClipPane(clipper, draft, now)
            else if (tab != Tab.PROCESSING && tab != Tab.SETTINGS && tab !in BOOK_TABS && paneKey != null && ((tab != Tab.STATS && tab != Tab.HISTORY && tab != Tab.DISCOVER && tab != Tab.SEARCH) || selected != null)) {
                val ep = data.episodes[paneKey] ?: now.episode?.takeIf { it.key == paneKey } ?: opened?.takeIf { it.key == paneKey } ?: picked?.takeIf { it.key == paneKey }
                val prefs by Prefs.flow.collectAsState()
                if (ep != null && prefs.paneHidden) {
                    Column(
                        Modifier.width(36.dp).fillMaxHeight().background(Color.White).clickable { Prefs.change { it.copy(paneHidden = false) } }.padding(top = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Text("‹", fontSize = 20.sp, color = Accent); Text("Show", fontSize = 10.sp, color = Quiet) }
                } else if (ep != null) key(ep.key) {
                    // A pane of its own for each episode: reused, it showed the last one's notes and
                    // publisher transcript under the new title until the new ones had loaded.
                    EpisodePane(ep, now, player, videos, videoServer)
                }
            }
        }
        if (updateUi.justUpdated) {
            LaunchedEffect(Unit) { delay(20_000); updater.seen() }
            Text(
                "This is now version ${updateUi.version}.", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().background(Indigo).clickable { updater.seen(); tab = Tab.SETTINGS }.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        AutoPauseLine(auto)
        // Read again whenever either player changes.
        if (musicNow.song != null && songs.inFront) MusicBar(songs, musicNow, auto, onSound = { songs.soundShown = !(songs.soundShown && tab == Tab.MUSIC); songs.queueShown = false; songs.lyricsShown = false; tab = Tab.MUSIC }, onLyrics = {
            songs.lyricsShown = !(songs.lyricsShown && tab == Tab.MUSIC); songs.soundShown = false; songs.queueShown = false; tab = Tab.MUSIC
        }) {
            songs.queueShown = !(songs.queueShown && tab == Tab.MUSIC); songs.soundShown = false; songs.lyricsShown = false; tab = Tab.MUSIC
        }
        else if (bookNow.book != null && desk.inFront) BookBar(desk, bookNow) else PlayerBar(now, player, clipper)
    }
    songsAfter?.let { e -> PickSongs(songs, musicData, e, gaps[e.key]?.songs.orEmpty()) { songsAfter = null } }
    }
}

// ---------- Navigation ----------

@Composable
private fun Nav(tab: Tab, data: LibraryData, books: Int, songs: Int, shelf: ShelvesData, news: NewState, processingLabel: String?, sync: SyncStatus, connected: Boolean, update: UpdateUi, onSync: () -> Unit, onTab: (Tab) -> Unit) {
    Column(Modifier.width(220.dp).fillMaxHeight().background(Color(0xFFF7F6FD)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(Indigo, RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(10.dp))
            Text("PodcastPlayer", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Indigo)
        }
        Spacer(Modifier.height(20.dp))
        // In a low window the pages scroll, and the foot stays in sight.
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Tab.entries.filter { it != Tab.SETTINGS }.forEach { t ->
                val count = when (t) {
                    Tab.UP_NEXT -> data.upNext.size.takeIf { it > 0 }?.toString()
                    Tab.NEW -> news.episodes.count { e -> !(data.episodes[e.key]?.played ?: e.played) && e.key !in data.upNext }.takeIf { it > 0 }?.toString()
                    Tab.PODCASTS -> data.podcasts.size.takeIf { it > 0 }?.toString()
                    Tab.AUDIOBOOKS -> books.takeIf { it > 0 }?.toString()
                    Tab.MUSIC -> songs.takeIf { it > 0 }?.let { "%,d".format(it) }
                    Tab.LIBRARY -> shelf.have.takeIf { it > 0 }?.toString()
                    Tab.READ_NEXT -> shelf.next.size.takeIf { it > 0 }?.toString()
                    Tab.EBOOKS -> shelf.books.count { isEbook(it) }.takeIf { it > 0 }?.toString()
                    Tab.STATS, Tab.VIDEOS, Tab.SEARCH, Tab.DISCOVER, Tab.HISTORY, Tab.SETTINGS -> null
                    Tab.PROCESSING -> processingLabel
                }
                Row(
                    Modifier.fillMaxWidth().background(if (t == tab) Soft else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { onTab(t) }.padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(t.label, fontWeight = if (t == tab) FontWeight.SemiBold else FontWeight.Normal, color = if (t == tab) Indigo else NavText)
                    Spacer(Modifier.weight(1f))
                    count?.let { Text(it, color = Quiet, fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        update.next?.let { next ->
            Text(
                if (update.step != null) "Updating" else "New version ${next.version}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                modifier = Modifier.fillMaxWidth().background(Accent, RoundedCornerShape(8.dp)).clickable { onTab(Tab.SETTINGS) }.padding(horizontal = 12.dp, vertical = 9.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFE3E0F2)))
        Spacer(Modifier.height(8.dp))
        NavFoot("Settings", null, tab == Tab.SETTINGS, NavText, { GearIcon(it) }) { onTab(Tab.SETTINGS) }
        val space by PhoneSpace.state.collectAsState()
        var spaceShown by remember { mutableStateOf(false) }
        space?.let { s ->
            NavFoot("Phone space", "${PhoneSpace.size(s.used)} used", false, NavText, { PhoneIcon(it) }) { spaceShown = true }
            if (spaceShown) PhoneSpaceDialog(s) { spaceShown = false }
        }
        // How the sync with the phone is doing. A click syncs now, or opens the place to set it up.
        val bad = sync.error != null
        val waiting = SyncWords.waiting(data.upNext, data.upNextUpdatedAt, data.phone)
        NavFoot(
            when {
                !connected -> "Not synced"
                // The sync of every minute goes by unseen.
                sync.asked || (sync.busy && sync.lastAt == 0L) -> "Syncing"
                bad -> "Sync problem"
                data.phone == null || sync.lastAt == 0L -> "Not synced yet"
                waiting != null -> "Not on phone"
                else -> "Phone in step"
            },
            when {
                !connected -> "Connect Dropbox in Settings"
                bad -> sync.error
                data.phone == null -> "Waiting for the phone. Turn on Settings › Export › Sync with the PC player."
                waiting != null -> SyncWords.waitingWords(waiting)
                System.currentTimeMillis() - data.phone.writtenAt > SyncWords.PHONE_QUIET_MS -> "Last news from it ${ago(data.phone.writtenAt)}"
                else -> "It has your latest changes"
            },
            false, if (bad && connected) Color(0xFFB3261E) else if (waiting != null && connected) Color(0xFF8A5A00) else NavText, { SyncIcon(it) },
        ) { if (connected) onSync() else onTab(Tab.SETTINGS) }
    }
}

private val NavText = Color(0xFF2B2840)

/** A line at the foot of the menu: a small icon, its name, and what there is to say about it. */
@Composable
private fun NavFoot(label: String, detail: String?, on: Boolean, color: Color, icon: @Composable (Color) -> Unit, onClick: () -> Unit) {
    val tint = if (on) Indigo else color
    Row(
        Modifier.fillMaxWidth().background(if (on) Soft else Color.Transparent, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Box(Modifier.padding(top = 2.dp)) { icon(tint) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = tint, maxLines = 1)
            detail?.let { Text(it, color = Quiet, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp) }
        }
    }
}

@Composable
private fun GearIcon(color: Color) = Canvas(Modifier.size(17.dp)) {
    val c = center
    val r = size.minDimension / 2
    val line = r * 0.2f
    drawCircle(color, r * 0.62f, c, style = Stroke(line))
    drawCircle(color, r * 0.25f, c, style = Stroke(line))
    for (i in 0 until 8) {
        val a = i * PI / 4
        fun at(d: Float) = Offset(c.x + (cos(a) * d).toFloat(), c.y + (sin(a) * d).toFloat())
        drawLine(color, at(r * 0.68f), at(r * 0.98f), line * 1.7f)
    }
}

/** Two arrows chasing each other. */
@Composable
private fun SyncIcon(color: Color) = Canvas(Modifier.size(17.dp)) {
    val r = size.minDimension / 2 * 0.8f
    val line = size.minDimension * 0.1f
    val box = Size(r * 2, r * 2)
    for (from in listOf(200f, 20f)) {
        val sweep = 125f
        drawArc(color, from, sweep, false, Offset(center.x - r, center.y - r), box, style = Stroke(line, cap = StrokeCap.Round))
        val a = Math.toRadians((from + sweep).toDouble())
        val tip = Offset(center.x + (cos(a) * r).toFloat(), center.y + (sin(a) * r).toFloat())
        // Its two barbs point back along the arc, a little to each side.
        for (side in listOf(-0.75, 0.75)) {
            val b = a - PI / 2 + side
            drawLine(color, tip, Offset(tip.x + (cos(b) * r * 0.55f).toFloat(), tip.y + (sin(b) * r * 0.55f).toFloat()), line, StrokeCap.Round)
        }
    }
}

// ---------- Up Next ----------

@Composable
private fun UpNextPage(data: LibraryData, now: NowPlaying, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, lib: Library, sync: SyncLoop, songs: MusicDesk, gaps: Map<String, Gap>, onBetween: () -> Unit) {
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
        BetweenLine(songs, onBetween)
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(queue, key = { it.key }) { e ->
                Column {
                EpisodeRow(
                    e, now, onClick = { onSelect(e) }, onPlay = { onPlay(e) },
                    actions = listOf(
                        "↑" to { lib.moveInUpNext(e.key, -1); sync.soon() },
                        "↓" to { lib.moveInUpNext(e.key, 1); sync.soon() },
                        "✕" to { lib.removeFromUpNext(e.key); sync.soon() },
                    ),
                    about = true,
                )
                gaps[e.key]?.let { GapRow(songs, e, it) }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(e: SyncEpisode, now: NowPlaying, onClick: () -> Unit, onPlay: () -> Unit, actions: List<Pair<String, () -> Unit>>, about: Boolean = false) {
    val playing = now.episode?.key == e.key
    val changed by Net.resultsChanged.collectAsState()
    val result by produceState<PcResult?>(null, e.key, changed) { value = withContext(Dispatchers.IO) { Net.result(e.key) } }
    val offline by Offline.have.collectAsState()
    val downloading by Offline.downloading.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val abouts by Abouts.known.collectAsState()
    val text = if (!about || !prefs.showAbout) null else remember(result?.summary, abouts[e.key]) { EpisodeAbout.of(result?.summary, null) ?: abouts[e.key] }
    EpisodeMenu(e) {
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
            text?.let { Text(it, color = Quiet, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)) }
            val r = result
            val saved = e.key in offline
            val getting = downloading == e.key
            if (r != null || saved || getting) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                if (r != null) {
                    Chip("Transcript", Color(0xFFE3F4EC), Good)
                    r.ads?.let { if (it.isNotEmpty()) Chip("${it.size} ads", AdTint, AdText) }
                    if (r.summary != null) Chip("Summary", Soft, Indigo)
                }
                if (saved) Chip("On this PC", Soft, Quiet)
                if (getting) Chip("Downloading…", Soft, Quiet)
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
                color = Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                LocalEpisodeActions.current?.clipper?.takeIf { !YouTube.isYouTubeOnly(e) }?.let { c ->
                    val marks by c.marks.data.collectAsState()
                    Stars(marks.of(e), modifier = Modifier.padding(start = 10.dp)) { c.star(e, it) }
                }
                TextButton(onClick = onPlay) { Text(if (playing && now.playing) "❚❚" else "▶") }
                actions.forEach { (label, act) -> TextButton(onClick = act) { Text(label, color = Quiet, maxLines = 1, softWrap = false) } }
            }
        }
    }
    }
}

@Composable
private fun Chip(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Text(text, fontSize = 11.sp, maxLines = 1, softWrap = false, color = fg, modifier = modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

// ---------- New ----------

private enum class When(val label: String, val days: Int?) { ALL("Any time", null), TODAY("Today", 1), THREE("3 days", 3), WEEK("This week", 7) }
private enum class Length(val label: String, val range: LongRange?) {
    ANY("Any length", null), SHORT("Under 30 min", 0L until 30 * 60_000L), MID("30–60 min", 30 * 60_000L until 60 * 60_000L), LONG("Over an hour", 60 * 60_000L..Long.MAX_VALUE)
}
private enum class Sort(val label: String) { NEWEST("Newest"), OLDEST("Oldest"), SHORTEST("Shortest"), LONGEST("Longest") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewPage(state: NewState, lib: Library, now: NowPlaying, stats: StatsState, videos: Videos, youtube: YouTube, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, onRefresh: () -> Unit, sync: SyncLoop) {
    val data by lib.data.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val videoData by videos.data.collectAsState()
    var hidePlayed by remember { mutableStateOf(true) }
    var hideQueued by remember { mutableStateOf(false) }
    var usualOnly by remember { mutableStateOf(false) }
    var videoOnly by remember { mutableStateOf(false) }
    var notWatchedYt by remember { mutableStateOf(false) }
    val yt by youtube.lists.collectAsState()
    val ytWatched = yt.watchedIds
    var show by remember { mutableStateOf<String?>(null) }
    var whenF by remember { mutableStateOf(When.ALL) }
    var length by remember { mutableStateOf(Length.ANY) }
    var sort by remember { mutableStateOf(Sort.NEWEST) }
    var query by remember { mutableStateOf("") }
    val usual = remember(stats, prefs.usualDays) { listenedByFeed(stats, prefs.usualDays).filterValues { it > 0 }.keys }
    val nowMs = System.currentTimeMillis()
    val all = state.episodes.map { data.episodes[it.key] ?: it }
    val list = all.filter { e ->
        (!hidePlayed || !e.played) && (!hideQueued || e.key !in data.upNext) &&
            (!usualOnly || e.feedUrl in usual) && (show == null || e.feedUrl == show) &&
            (!videoOnly || videoData.entries[e.key]?.source != null) &&
            (!notWatchedYt || videoData.entries[e.key]?.source?.youtubeId?.let { it !in ytWatched } ?: true) &&
            (whenF.days?.let { e.publishedAt >= nowMs - it * 24 * 60 * 60_000L } ?: true) &&
            (length.range?.let { r -> e.durationMs?.let { it in r } ?: false } ?: true) &&
            (query.isBlank() || e.title.contains(query.trim(), true) || e.podcastTitle.contains(query.trim(), true))
    }.let { l ->
        when (sort) {
            Sort.NEWEST -> l.sortedByDescending { it.publishedAt }
            Sort.OLDEST -> l.sortedBy { it.publishedAt }
            Sort.SHORTEST -> l.sortedBy { it.durationMs ?: Long.MAX_VALUE }
            Sort.LONGEST -> l.sortedByDescending { it.durationMs ?: 0 }
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        PageTop("New", query, { query = it }, "Search titles and shows") {
            TextButton(enabled = !state.checking, onClick = onRefresh) { Text(if (state.checking) "Checking…" else "Check now") }
        }
        Text(
            when {
                data.podcasts.isEmpty() -> "New episodes from your shows appear once the phone has synced."
                state.checkedAt == 0L -> "Checking your shows' feeds…"
                else -> "${list.size} of ${all.size} · last ${prefs.newDays} days from ${data.podcasts.size} shows · checked ${ago(state.checkedAt)}" +
                    (if (state.failed > 0) " · ${state.failed} feeds didn't load" else "")
            },
            color = Quiet, fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        // The filters wrap onto another line when the page is narrow (the episode pane is open).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("Hide played", hidePlayed) { hidePlayed = !hidePlayed }
            Toggle("Not in Up Next", hideQueued) { hideQueued = !hideQueued }
            Toggle("My usual shows", usualOnly) { usualOnly = !usualOnly }
            Toggle("Has video", videoOnly) { videoOnly = !videoOnly }
            if (yt.history.isNotEmpty()) Toggle("Not watched on YouTube", notWatchedYt) { notWatchedYt = !notWatchedYt }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val shows = all.map { it.feedUrl to it.podcastTitle }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
            Picker(shows.firstOrNull { it.first == show }?.second ?: "All shows", listOf<Pair<String?, String>>(null to "All shows") + shows) { show = it }
            Picker(whenF.label, When.entries.map { it to it.label }) { whenF = it }
            Picker(length.label, Length.entries.map { it to it.label }) { length = it }
            Picker("Sort: ${sort.label}", Sort.entries.map { it to it.label }) { sort = it }
            if (!hidePlayed || hideQueued || usualOnly || videoOnly || notWatchedYt || show != null || whenF != When.ALL || length != Length.ANY || query.isNotBlank()) {
                TextButton(onClick = {
                    hidePlayed = true; hideQueued = false; usualOnly = false; videoOnly = false; notWatchedYt = false; show = null
                    whenF = When.ALL; length = Length.ANY; sort = Sort.NEWEST; query = ""
                }) { Text("Clear filters", color = Quiet) }
            }
        }
        if (usualOnly && usual.isEmpty()) Text("No listening history from the phone yet, so no usual shows.", color = Quiet, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.key }) { e ->
                val queued = e.key in data.upNext
                EpisodeRow(
                    e, now, onClick = { onSelect(e) }, onPlay = { lib.addToUpNext(e, next = true); onPlay(e); sync.soon() },
                    actions = if (queued) listOf("In Up Next" to {}) else listOf(
                        "Play next" to { lib.addToUpNext(e, next = true); sync.soon() },
                        "+ Up Next" to { lib.addToUpNext(e, next = false); sync.soon() },
                    ),
                    about = true,
                )
            }
        }
    }
}

/** A dropdown button: shows [label], offers [options]. */
@Composable
fun <T> Picker(label: String, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label ▾", fontSize = 13.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (v, l) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; onPick(v) }) }
        }
    }
}

// ---------- Videos ----------

/** The video line in the episode pane: watch it, or ask the PC to find and save it. */
@Composable
private fun VideoRow(e: SyncEpisode, positionMs: Long, videos: Videos, server: VideoServer) {
    val data by videos.data.collectAsState()
    val working by videos.working.collectAsState()
    val en = data.entries[e.key]
    val listed = e.key in data.list
    var pasting by remember(e.key) { mutableStateOf(false) }
    var link by remember(e.key) { mutableStateOf("") }
    // The status gets the pane's full width above the buttons: beside them, a long message
    // (a failed save) was squeezed into a column one word wide.
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        val soon = remember(data, working) { e.key in videos.toSave() }
        Text(listOfNotNull(videoStatus(en, working?.takeIf { it.first == e.key }?.second, videos.saved(e.key) != null, listed, soon), videos.transcriptState(e.key)).joinToString(" · "), color = Quiet, fontSize = 12.sp)
        val p = remember(working) { videos.saving() }?.takeIf { it.first == e.key }?.second
        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(5.dp), color = Accent, trackColor = Soft)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (en?.source != null) TextButton(onClick = { server.open(e, positionMs) }) { Text("▶ Watch video") }
        else if (!listed) TextButton(onClick = { videos.add(e) }) { Text("Find video") }
        if (en?.source != null && !listed) TextButton(onClick = { videos.add(e) }) { Text("+ Videos") }
        TextButton(onClick = { pasting = !pasting }) { Text(if (en?.source == null) "Paste link" else "Change", color = Quiet) }
    }
    if (pasting) Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(link, { link = it }, singleLine = true, placeholder = { Text("YouTube link or video file address") }, modifier = Modifier.weight(1f).typing())
        TextButton(enabled = link.isNotBlank(), onClick = { videos.setLink(e, link); pasting = false; link = "" }) { Text("Use") }
    }
}

/** [soon]: it's one of the videos the PC will save by itself. */
private fun videoStatus(en: VideoEntry?, working: String?, saved: Boolean, listed: Boolean, soon: Boolean): String = when {
    working != null -> "$working…"
    saved -> "Video saved on this PC"
    en == null -> if (listed) "Looking for a video soon" else "Video: not looked for yet"
    en.source == null -> "No video found" + (en.error?.let { " ($it)" } ?: "") + ". Paste a link to set it."
    // Errors saved by older versions hold yt-dlp's raw message.
    en.error != null -> "Video found; saving failed: " + en.error.let { if (it.startsWith("[")) VideoTools.friendly(it) else it }
    else -> "Video found (" + when (en.source.foundBy) {
        "feed" -> "in the feed"; "notes" -> "linked in the notes"; "channel" -> "on the show's YouTube channel"
        "search" -> "by a YouTube search"; else -> "set by you"
    } + ")" + (if (soon) "; saving soon" else "")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideosPage(videos: Videos, youtube: YouTube, now: NowPlaying, onSelect: (SyncEpisode) -> Unit, onWatch: (SyncEpisode) -> Unit) {
    val data by videos.data.collectAsState()
    val working by videos.working.collectAsState()
    val list = remember(data, working) { videos.page() }
    val yt by youtube.lists.collectAsState()
    var section by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Videos", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            VideoLayoutSwitch()
        }
        // The sections on a line of their own, wrapping when narrow: beside the title and the
        // layout switch they ran out of room.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)) {
            Toggle("My videos", section == 0) { section = 0 }
            Toggle("YouTube Watch Later" + (yt.watchLater.size.takeIf { it > 0 }?.let { " $it" } ?: ""), section == 1) { section = 1 }
            Toggle("YouTube subscriptions", section == 2) { section = 2 }
            Toggle("YouTube history", section == 3) { section = 3 }
        }
        if (section != 0) {
            YouTubeList(youtube, videos, when (section) { 1 -> yt.watchLater; 2 -> yt.subscriptions; else -> yt.history }, onWatch, isHistory = section == 3)
            return@Column
        }
        val used = remember(data, working) { videos.storageBytes() }
        var freed by remember { mutableStateOf<Int?>(null) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Saved videos use ${"%.1f".format(used / 1e9)} GB. Watched ones are deleted after transcribing unless you Keep them; transcripts always stay." +
                    (freed?.let { " Deleted $it." } ?: ""),
                color = Quiet, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            OutlinedButton(enabled = used > 0, onClick = { freed = videos.freeUpSpace() }) { Text("Free up space") }
        }
        Spacer(Modifier.height(12.dp))
        if (list.isEmpty()) Text("No videos yet. Open an episode and press Find video, or wait while the PC checks the top of Up Next.", color = Quiet, fontSize = 13.sp)
        val saving = remember(working) { videos.saving() }
        val toSave = remember(data, working) { videos.toSave() }
        val cards = list.map { e ->
            val en = data.entries[e.key]
            val listed = e.key in data.list
            val ytOnly = YouTube.isYouTubeOnly(e)
            val pos = if (ytOnly) videos.positionOf(e.key) else e.positionMs
            VideoCard(
                key = e.key,
                thumb = en?.source?.youtubeId?.let(::ytThumb) ?: e.artworkUrl,
                title = e.title,
                line = listOfNotNull(e.podcastTitle.ifBlank { null }, date(e.publishedAt)).joinToString(" · "),
                status = listOfNotNull(
                    if (ytOnly) "From YouTube" + (if (videos.isWatched(e.key)) " · watched" else "")
                    else videoStatus(en, working?.takeIf { it.first == e.key }?.second, videos.saved(e.key) != null, listed, soon = e.key in toSave),
                    videos.transcriptState(e.key),
                    if (videos.isKept(e.key)) "Kept" else null,
                    if (videos.isNoSave(e.key) && videos.saved(e.key) == null) "Not saved (streams)" else null,
                ).joinToString(" · "),
                durationMs = e.durationMs,
                progress = e.durationMs?.takeIf { it > 0 }?.let { d -> if (!ytOnly && e.played) 1f else pos.toFloat() / d },
                highlighted = now.episode?.key == e.key,
                saving = saving?.takeIf { it.first == e.key }?.second,
                onClick = { if (en?.source != null) onWatch(e) else onSelect(e) },
                actions = buildList<Pair<String, () -> Unit>> {
                    if (en?.source != null) add("▶ Watch" to { onWatch(e) })
                    if (!ytOnly) add("Details" to { onSelect(e) })
                    if (en?.error != null || (en != null && en.source == null)) add("Try again" to { videos.retry(e.key) })
                    if (en?.source != null) {
                        if (videos.wantsTranscript(e.key)) add("Don't transcribe" to { videos.setTranscribe(e.key, false) })
                        else add("Transcribe" to { videos.setTranscribe(e.key, true) })
                    }
                    val savedFile = videos.saved(e.key) != null
                    if (savedFile) {
                        if (videos.isKept(e.key)) add("Don't keep" to { videos.keep(e.key, false) })
                        else add("Keep" to { videos.keep(e.key, true) })
                        add("Delete video (keep transcript)" to { videos.deleteFile(e.key) })
                    } else if (en?.source != null && videos.isNoSave(e.key)) add("Save again" to { videos.saveAgain(e.key) })
                    if (listed) add("Remove" to { videos.remove(e.key) })
                },
            )
        }
        VideoCards(cards)
    }
}

// ---------- Podcasts ----------

@Composable
private fun PodcastPage(p: SyncPodcast, lib: Library, now: NowPlaying, onBack: () -> Unit, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, sync: SyncLoop, back: String = "‹ Podcasts") {
    val data by lib.data.collectAsState()
    val feed by produceState<Result<ParsedPodcast>?>(null, p.feedUrl) {
        value = withContext(Dispatchers.IO) { runCatching { Net.feed(p.feedUrl) } }
    }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
        TextButton(onClick = onBack) { Text(back) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkBox(p.artworkUrl, 72.dp, tile(p.feedUrl))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(p.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                p.author?.let { Text(it, color = Quiet) }
                val mine = data.podcasts.firstOrNull { it.feedUrl == p.feedUrl }
                if (mine == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { lib.subscribe(p.feedUrl, p.title, p.artworkUrl); sync.soon() }) { Text("Subscribe") }
                    Spacer(Modifier.width(8.dp))
                    Text("The phone subscribes too, next time it syncs.", color = Quiet, fontSize = 12.sp)
                } else {
                    val auto = mine.autoAdd
                    TextButton(onClick = { lib.setAutoAdd(p.feedUrl, !auto); sync.soon() }) {
                        Text(if (auto) "✓ New episodes go to Up Next (turn off)" else "Always add new episodes to Up Next")
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val f = feed
        when {
            f == null -> Text("Loading episodes…", color = Quiet)
            f.isFailure -> Text("Couldn't load the feed: ${f.exceptionOrNull()?.message}", color = Color(0xFFB3261E))
            else -> {
                val eps = f.getOrThrow().episodes.sortedByDescending { it.publishedAtMillis ?: 0 }.take(150).map { lib.fromFeed(p, it) }
                    .distinctBy { it.key } // some feeds repeat an id, and list keys must be unique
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

private enum class PaneTab(val label: String) { TRANSCRIPT("Transcript"), SUMMARY("Summary"), CHAPTERS("Chapters"), SOUND("Sound"), NOTES("Notes") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodePane(e: SyncEpisode, now: NowPlaying, player: Player, videos: Videos, videoServer: VideoServer) {
    val changed by Net.resultsChanged.collectAsState()
    val result by produceState<PcResult?>(null, e.key, changed) { value = withContext(Dispatchers.IO) { Net.result(e.key) } }
    // The feed's entry (show notes) and the publisher's transcript, for when the PC has none.
    val feedEp by produceState<Result<ParsedEpisode?>?>(null, e.key) {
        value = withContext(Dispatchers.IO) { runCatching { Net.feedEpisode(e.feedUrl, e.guid) } }
    }
    val feedTx by produceState<List<TranscriptSegment>?>(null, e.key, result) {
        value = if (result != null) emptyList() else withContext(Dispatchers.IO) {
            runCatching { Net.feedTranscript(e.key, e.feedUrl, e.guid) }.getOrDefault(emptyList()).ifEmpty { Spoken.phoneLines(e.key) }
        }
    }
    var tab by remember(e.key) { mutableStateOf(PaneTab.TRANSCRIPT) }
    val isCurrent = now.episode?.key == e.key
    val pos = if (isCurrent) now.positionMs else e.positionMs
    // Only seek once this episode is the one loaded: one that can't play (no audio link) left the
    // other episode playing, and the seek landed in that one.
    fun jump(ms: Long) { if (isCurrent) player.seekTo(ms) else { player.play(e); if (player.now.value.episode?.key == e.key) player.seekTo(ms) } }

    val heard = rememberSound(e, result)
    var naming by remember(e.key) { mutableStateOf<Int?>(null) }
    val talk = rememberCoroutineScope()
    val named = heard.named
    val asked = naming
    if (named != null && asked != null && named.canName(asked)) VoiceNameDialog(
        named, asked, onHear = { naming = null; jump(it) },
        onName = { name, keep -> naming = null; talk.launch(Dispatchers.IO) { VoiceNames.choose(e, named, asked, name, keep) } },
        onDismiss = { naming = null },
    )

    Column(Modifier.width(400.dp).fillMaxHeight().background(Color.White).padding(start = 20.dp, end = 20.dp, bottom = 20.dp, top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { Prefs.change { it.copy(paneHidden = true) } }) { Text("Hide panel ›", color = Quiet, fontSize = 12.sp) }
        }
        Row {
            ArtworkBox(e.artworkUrl, 84.dp, tile(e.feedUrl))
            Spacer(Modifier.width(14.dp))
            Column {
                Text(e.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(e.podcastTitle.ifBlank { null }, date(e.publishedAt)).joinToString(" · "), color = Quiet, fontSize = 12.sp)
                // One badge, with the models named in a quiet line under it: as three badges they
                // wrapped and left one stranded on a line of its own.
                result?.let { r ->
                    Chip(if (r.model.startsWith("phone")) "From the phone" else "Processed on PC", Soft, Indigo, Modifier.padding(top = 6.dp))
                    val models = listOfNotNull(r.model.takeUnless { it.startsWith("phone") }, r.llmModel).joinToString(" · ")
                    if (models.isNotEmpty()) Text(models, color = Quiet, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        VideoRow(e, pos, videos, videoServer)
        Spacer(Modifier.height(14.dp))
        // One line of tabs that never wraps: with the old gaps "Notes" had no room left and was
        // broken into a column of letters. They fit now, and the row scrolls if it's ever too narrow.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PaneTab.entries.forEach { t ->
                Text(
                    t.label,
                    color = if (t == tab) Indigo else Quiet,
                    fontWeight = if (t == tab) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clickable { tab = t }.padding(bottom = 6.dp),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        val r = result
        when (tab) {
            PaneTab.TRANSCRIPT -> {
                val publisher = feedTx
                when {
                    r != null -> Transcript(e, remember(r) { r.segments.map { TranscriptSegment(it.startMs, it.endMs, it.text) } }, r.ads.orEmpty(), pos, isCurrent && now.playing, ::jump, named, remember(r) { VoiceNames.timesMatch(e.key, r) }) { naming = it }
                    publisher == null -> Text("Looking for a transcript…", color = Quiet, fontSize = 13.sp)
                    publisher.isNotEmpty() -> Column {
                        Text("The publisher's transcript. Ads are marked once the helper has processed the episode.", color = Quiet, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Transcript(e, publisher, emptyList(), pos, isCurrent && now.playing, ::jump)
                    }
                    else -> Text(
                        "No transcript for this episode yet. The PC makes one once it has the episode offline (Up Next, once downloaded), " +
                            "and the phone shares the ones it has.",
                        color = Quiet, fontSize = 13.sp,
                    )
                }
            }
            PaneTab.SUMMARY -> Text(
                r?.summary ?: if (r == null) "The summary is written when the helper processes the episode." else "No summary for this episode (Ollama wasn't used when it was processed).",
                fontSize = 14.sp, color = if (r?.summary == null) Quiet else Color.Unspecified,
            )
            PaneTab.CHAPTERS -> {
                val feedChapters = feedEp?.getOrNull()?.inlineChapters.orEmpty().map { AutoChapter((it.startSeconds * 1000).toLong(), it.title) }
                Chapters(r?.chapters?.takeIf { it.isNotEmpty() } ?: feedChapters, pos, ::jump)
            }
            PaneTab.SOUND -> EpisodeSound(e, heard, pos, (if (isCurrent) now.durationMs else e.durationMs ?: 0), ::jump) { naming = it }
            PaneTab.NOTES -> Notes(feedEp)
        }
    }
}

@Composable
private fun Notes(feedEp: Result<ParsedEpisode?>?) {
    val ep = feedEp?.getOrNull()
    val text = remember(ep) { ep?.showNotesHtml?.let { notesText(it) }.orEmpty() }
    when {
        feedEp == null -> Text("Loading the show notes…", color = Quiet, fontSize = 13.sp)
        feedEp.isFailure -> Text("Couldn't load the feed: ${feedEp.exceptionOrNull()?.message}", color = Color(0xFFB3261E), fontSize = 13.sp)
        text.isBlank() -> Text("No show notes for this episode.", color = Quiet, fontSize = 13.sp)
        else -> SelectionContainer {
            Text(text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.verticalScroll(rememberScrollState()))
        }
    }
}

/** Show notes as plain reading text: Markdown links become "text (link)", emphasis marks go. */
private fun notesText(html: String): String =
    HtmlText.toMarkdown(html)
        .replace(Regex("""\[([^\]]+)]\((\S+?)\)""")) { m -> if (m.groupValues[1] == m.groupValues[2]) m.groupValues[1] else "${m.groupValues[1]} (${m.groupValues[2]})" }
        .replace("**", "")
        .replace(Regex("""(?m)^- """), "• ")

@Composable
private fun Transcript(
    e: SyncEpisode, whole: List<TranscriptSegment>, ads: List<PcAd>, positionMs: Long, follow: Boolean, onJump: (Long) -> Unit,
    named: NamedVoices? = null, timesMatch: Boolean = false, onNameVoice: (Int) -> Unit = {},
) {
    // By person when it's known who speaks: a line with two people in it is two lines.
    val people = remember(whole, named, timesMatch) {
        PeopleTranscript.of(whole, named, timesMatch)
    }
    val segments = people?.lines ?: whole
    val state = rememberLazyListState()
    val timed = segments.any { it.startMs > 0 }
    val current = if (!timed) -1 else segments.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
    // Picking a part to copy: the first line clicked, then the line at its other end.
    var picking by remember(e.key) { mutableStateOf(false) }
    var from by remember(e.key, segments) { mutableStateOf<Int?>(null) }
    var to by remember(e.key, segments) { mutableStateOf<Int?>(null) }
    val picked = from?.let { a -> val b = to ?: a; minOf(a, b)..maxOf(a, b) }
    val clipper = LocalEpisodeActions.current?.clipper
    fun adAt(s: TranscriptSegment) = ads.firstOrNull { s.startMs >= it.startMs && s.startMs < it.endMs }
    fun copy(range: IntRange, heading: List<String>): Boolean = copyText(
        TranscriptCopy.text(
            range.map { i -> segments[i].let { s -> CopyLine(s.startMs, s.text, if (adAt(s) != null) "Ad" else people?.who?.getOrNull(i)?.label) } },
            heading, times = timed && Prefs.value.copyTimes,
        )
    )
    // The list stays put while picking, or the playing line would pull it away.
    LaunchedEffect(current, follow, picking) { if (follow && !picking && current >= 0) state.animateScrollToItem((current - 2).coerceAtLeast(0)) }
    Column {
        CopyBar(
            picking, picked?.count() ?: 0, timed,
            onCopyAll = { copy(segments.indices, listOf(e.title, listOfNotNull(e.podcastTitle.ifBlank { null }, longDate(e.publishedAt)).joinToString(" · "))) },
            onPick = { on -> picking = on; from = null; to = null },
            onCopyPicked = { picked?.let { copy(it, emptyList()) } == true },
            onClip = clipper?.takeIf { timed }?.let { c -> {
                picked?.let { r ->
                    val end = segments[r.last].endMs.takeIf { it > segments[r.last].startMs } ?: segments.getOrNull(r.last + 1)?.startMs ?: (segments[r.last].startMs + 10_000)
                    c.clip(e, segments[r.first].startMs, end, whole)
                }
                picking = false; from = null; to = null
            } },
        )
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(segments) { i, s ->
                val ad = adAt(s)
                val bg = when {
                    picked != null && i in picked -> Picked
                    i == current -> Soft
                    ad != null -> AdTint
                    else -> Color.Transparent
                }
                val person = people?.who?.getOrNull(i)
                if (person != null && (i == 0 || people.who[i - 1] != person)) {
                    Row(
                        Modifier.padding(top = 8.dp).clickable(enabled = person.fromVoice) { onNameVoice(person.index) }.padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PersonBadge(person.label, person.index)
                        Text("  ${person.label}", color = personColor(person.index), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(8.dp)).clickable(enabled = timed || picking) {
                    if (!picking) onJump(s.startMs)
                    else if (from == null || to != null) { from = i; to = null } // a third click starts over
                    else to = i
                }.padding(8.dp)) {
                    if (timed) Text(clock(s.startMs), color = Quiet, fontSize = 12.sp, modifier = Modifier.width(52.dp))
                    Column {
                        val firstOfAd = ad != null && (i == 0 || segments[i - 1].startMs < ad.startMs)
                        if (ad != null && firstOfAd) {
                            Text("AD · ${hm(ad.endMs - ad.startMs)} · ${adKind(ad.kind)}", color = AdText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(s.text, fontSize = 14.sp, color = if (ad != null) AdText else Color.Unspecified)
                    }
                }
            }
        }
    }
}

/** Above the transcript: copy all of it, or pick a part. [lines] is how many are picked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CopyBar(picking: Boolean, lines: Int, timed: Boolean, onCopyAll: () -> Boolean, onPick: (Boolean) -> Unit, onCopyPicked: () -> Boolean, onClip: (() -> Unit)? = null) {
    val prefs by Prefs.flow.collectAsState()
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(said) { if (said != null) { delay(2_500); said = null } }
    fun tell(ok: Boolean) { said = if (ok) "Copied" else "Couldn't copy, try again" }
    @Composable
    fun action(label: String, color: Color = Accent, enabled: Boolean = true, onClick: () -> Unit) = Text(
        label, color = if (enabled) color else Quiet, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
    )
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (picking) {
                action(if (lines == 0) "Copy" else if (lines == 1) "Copy 1 line" else "Copy $lines lines", enabled = lines > 0) {
                    val ok = onCopyPicked()
                    tell(ok)
                    if (ok) onPick(false)
                }
                if (onClip != null) action("Make a clip", enabled = lines > 0) { onClip() }
                action("Cancel", Quiet) { onPick(false) }
            } else {
                action("Copy all") { tell(onCopyAll()) }
                action("Select part") { said = null; onPick(true) }
            }
            if (timed) action(if (prefs.copyTimes) "✓ With times" else "With times", if (prefs.copyTimes) Accent else Quiet) { Prefs.change { it.copy(copyTimes = !it.copyTimes) } }
            said?.let { Text(it, color = Good, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(vertical = 4.dp)) }
        }
        if (picking) Text(if (lines == 0) "Click the first line, then the last." else "Click the last line, or go on.", color = Quiet, fontSize = 12.sp)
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


@Composable
private fun PlayerBar(now: NowPlaying, player: Player, clipper: Clipper) {
    val e = now.episode
    val changed by Net.resultsChanged.collectAsState()
    val result by produceState<PcResult?>(null, e?.key, changed) { value = e?.key?.let { withContext(Dispatchers.IO) { Net.result(it) } } }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val prefs by Prefs.flow.collectAsState()
        TextButton(enabled = e != null, onClick = { player.skip(-prefs.skipBackSec * 1000L) }) { Text("⟲ ${prefs.skipBackSec}") }
        Box(
            Modifier.size(48.dp).background(if (e != null) Indigo else Quiet, CircleShape).clickable(enabled = e != null) { player.toggle() },
            contentAlignment = Alignment.Center,
        ) { Text(if (now.playing) "❚❚" else "▶", color = Color.White, fontSize = 18.sp) }
        TextButton(enabled = e != null, onClick = { player.skip(prefs.skipForwardSec * 1000L) }) { Text("${prefs.skipForwardSec} ⟳") }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (e == null) {
                Text("Pick an episode to play", color = Quiet)
            } else {
                Text(e.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dur = now.durationMs.coerceAtLeast(1)
                val pos = dragging?.let { (it * dur).toLong() } ?: now.positionMs
                val sound = rememberSound(e, result)
                sound.profile?.let { SoundStrip(it, sound.voices, sound.ads, now.durationMs, Modifier.padding(top = 4.dp)) }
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
                    // The whole break of back-to-back ads, so one click skips them all.
                    val ad = player.adBreakAt(pos)?.takeIf { pos < it.endMs - 2_000 }
                        ?: result?.ads?.firstOrNull { pos >= it.startMs && pos < it.endMs - 2_000 }?.let { app.podcastplayer.core.ads.AdSegment(it.startMs, it.endMs, "ai", it.confidence) }
                    val skipped by player.skipped.collectAsState()
                    val undoable = skipped?.takeIf { System.currentTimeMillis() - it.second < 15_000 && now.positionMs - it.first.endMs < 20_000 }
                    if (undoable != null) Text(
                        "Skipped ${hm(undoable.first.endMs - undoable.first.startMs)} · Undo", color = AdText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        modifier = Modifier.background(AdTint, RoundedCornerShape(6.dp)).clickable { player.undoAdSkip() }.padding(horizontal = 8.dp, vertical = 2.dp),
                    ) else if (ad != null) Text(
                        "Skip ad (${hm(ad.endMs - pos)})", color = AdText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        modifier = Modifier.background(AdTint, RoundedCornerShape(6.dp)).clickable { if (player.adBreakAt(pos) != null) player.skipAd() else player.seekTo(ad.endMs) }.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        (if (prefs.autoSkipAds) "✓ " else "") + "Auto-skip ads", fontSize = 12.sp, maxLines = 1, softWrap = false,
                        color = if (prefs.autoSkipAds) Indigo else Quiet,
                        modifier = Modifier.background(if (prefs.autoSkipAds) Soft else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { Prefs.change { it.copy(autoSkipAds = !it.autoSkipAds) } }.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    now.error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false)) }
                    Spacer(Modifier.weight(1f))
                    if (now.durationMs > 0) Text("−${clock(((now.durationMs - pos) / now.speed).toLong())} at ${speedLabel(now.speed)}", color = Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        if (e != null) {
            val marks by clipper.marks.data.collectAsState()
            Stars(marks.of(e), 19) { clipper.star(e, it) }
            TextButton(onClick = { if (clipper.draft == null) clipper.clip() else clipper.draft = null }) { Text("Clip") }
            Spacer(Modifier.width(4.dp))
        }
        Box {
            OutlinedButton(enabled = e != null, onClick = { speedMenu = true }) { Text(speedLabel(now.speed)) }
            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                SPEEDS.forEach { s -> DropdownMenuItem(text = { Text(speedLabel(s)) }, onClick = { player.setSpeed(s); speedMenu = false }) }
            }
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(enabled = e != null, onClick = { player.markPlayedAndNext() }) { Text("Played ✓") }
        PlayOnButton()
        VolumeControl()
        MiniButton()
    }
}

/** Shows the small player that stays on top. */
@Composable
internal fun MiniButton() = TextButton(onClick = { Prefs.change { it.copy(miniPlayer = true) } }) { Text("Mini player", maxLines = 1, softWrap = false) }

// ---------- Formatting ----------

fun clock(ms: Long): String = LlmPass.clock(ms.coerceAtLeast(0))

private fun longDate(ms: Long): String? = if (ms <= 0) null else SimpleDateFormat("d MMM yyyy").format(Date(ms))

fun date(ms: Long): String? = if (ms <= 0) null else SimpleDateFormat("d MMM").format(Date(ms))
