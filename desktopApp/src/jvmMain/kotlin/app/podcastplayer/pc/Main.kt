package app.podcastplayer.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import app.podcastplayer.core.export.DropboxAuth
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcJob
import app.podcastplayer.core.pc.PcReason
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.pc.player.BookDesk
import app.podcastplayer.pc.player.BookMaker
import app.podcastplayer.pc.player.BookPlayer
import app.podcastplayer.pc.player.BookServer
import app.podcastplayer.pc.player.Books
import app.podcastplayer.pc.player.Reader
import app.podcastplayer.pc.player.ReaderWindow
import app.podcastplayer.pc.player.ReadingRoom
import app.podcastplayer.pc.player.Reciter
import app.podcastplayer.pc.player.Shelves
import app.podcastplayer.pc.player.Clipper
import app.podcastplayer.pc.player.Discover
import app.podcastplayer.pc.player.MarkStore
import app.podcastplayer.pc.player.MediaKeys
import app.podcastplayer.pc.player.MiniPlayer
import app.podcastplayer.pc.player.onNow
import app.podcastplayer.pc.player.pressed
import app.podcastplayer.pc.player.FileWindows
import app.podcastplayer.pc.player.Library
import app.podcastplayer.pc.player.Picker
import app.podcastplayer.pc.player.Prefs
import app.podcastplayer.pc.player.YouTube
import app.podcastplayer.pc.player.YouTubeAccount
import app.podcastplayer.pc.player.AutoPause
import app.podcastplayer.pc.player.AutoPauseSettings
import app.podcastplayer.pc.player.LyricsSettings
import app.podcastplayer.pc.player.PartsSettings
import app.podcastplayer.pc.player.SongParts
import app.podcastplayer.pc.player.SplitApart
import app.podcastplayer.pc.player.SongFame
import app.podcastplayer.pc.player.SongSample
import app.podcastplayer.pc.player.SongWords
import app.podcastplayer.pc.player.FameSettings
import app.podcastplayer.pc.player.BetweenPodcasts
import app.podcastplayer.pc.player.Music
import app.podcastplayer.pc.player.MusicDesk
import app.podcastplayer.pc.player.MusicPlayer
import app.podcastplayer.pc.player.MusicSender
import app.podcastplayer.pc.player.NewEpisodes
import app.podcastplayer.pc.player.Offline
import app.podcastplayer.pc.player.PlayOn
import app.podcastplayer.pc.player.Player
import app.podcastplayer.pc.player.PlayerApp
import app.podcastplayer.pc.player.PlayerPrefs
import app.podcastplayer.pc.player.Sound
import app.podcastplayer.pc.player.StatsData
import app.podcastplayer.pc.player.SyncLoop
import app.podcastplayer.pc.player.Turn
import app.podcastplayer.pc.player.Typing
import app.podcastplayer.pc.player.typing
import app.podcastplayer.pc.player.VideoServer
import app.podcastplayer.pc.player.Videos
import app.podcastplayer.pc.player.ago
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private val Indigo = Color(0xFF2E2A6B)
private val Lavender = Color(0xFF8F86FF)
private val Accent = Color(0xFF5B52D6)
private val Soft = Color(0xFFF1EFFD)
private val Quiet = Color(0xFF6B6790)
private val Warn = Color(0xFFFFF1DE)

private val colors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Lavender,
    background = Color(0xFFFCFCFF),
    surface = Color.White,
    surfaceVariant = Soft,
    onSurface = Color(0xFF1C1A33),
    onSurfaceVariant = Quiet,
)

fun main(args: Array<String>) = when (args.firstOrNull()) {
    // A second copy that reads a book aloud into a file, for the first one.
    Reciter.WORD -> Reciter.run(File(args[1]))
    // And one that takes songs apart.
    SplitApart.WORD -> SplitApart.run(File(args[1]))
    BookMaker.TRIAL -> BookMaker.trial(File(args[1]), Reader.valueOf(args.getOrElse(2) { "EMMA" }))
    AutoPause.TRIAL -> AutoPause.trial(File(args[1]), args[2].toInt())
    MediaKeys.TRIAL -> MediaKeys.trial(File(args[1]))
    FileWindows.TRIAL -> FileWindows.trial(File(args[1]))
    else -> if (OnlyCopy.claim()) runApp() else Unit
}

private fun runApp() = application {
    val engine = remember { Engine().also { it.start() } }
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    val library = remember { Library() }
    val syncRef = remember { arrayOfNulls<SyncLoop>(1) }
    val turn = remember { Turn(scope) }
    val player = remember { Player(library, scope, turn) { syncRef[0]?.soon() } }
    val desk = remember {
        val books = Books()
        val server = BookServer(books)
        books.server = server::info
        val shelves = Shelves(books).also { it.start(scope); it.startLooking(scope); it.startWatching(scope); it.startPricing(scope) }
        books.alsoLook = shelves::rescan
        books.rescan { syncRef[0]?.soon() }
        books.watchSeries()
        books.watchFolders()
        BookDesk(books, shelves, ReadingRoom(shelves, server) { syncRef[0]?.soon() }.also { it.start(scope) }, BookMaker(books).also { it.start() }, BookPlayer(books, scope, turn, { library.data.value.phone?.defaultSpeed ?: 1f }) { syncRef[0]?.soon() }, server, turn) { syncRef[0]?.soon() }
    }
    val songs = remember {
        val music = Music()
        music.foldersChanged = { desk.books.rescan() }
        val parts = SongParts(music)
        val musicPlayer = MusicPlayer(music, scope, turn, parts = parts::file)
        val words = SongWords(music)
        val fame = SongFame(music) { syncRef[0]?.soon() }
        music.scanned = { words.looked(); parts.looked(); fame.wake() }
        music.renamed = { words.moved(it); parts.moved(it) }
        parts.playing = { musicPlayer.now.value.song?.id }
        parts.ready = { musicPlayer.mixChanged(it); syncRef[0]?.soon() }
        parts.start()
        fame.start()
        words.playing = { musicPlayer.now.value.song?.id }
        words.start()
        music.rescan { syncRef[0]?.soon() }
        music.watchFolders()
        val sender = MusicSender(music, words, parts, fame, desk.server::info) { syncRef[0]?.soon() }
        desk.server.songs = sender::file
        desk.server.pictures = sender::picture
        desk.server.lyrics = sender::lyrics
        desk.server.parts = sender::parts
        desk.server.songsWanted = { sender.wanted }
        MusicDesk(music, words, parts, fame, musicPlayer, BetweenPodcasts(music, musicPlayer, library, player, scope).also { it.start() }, turn, sender, SongSample(turn, scope)) { syncRef[0]?.soon() }
    }
    val auto = remember {
        AutoPause(
            listOf(
                AutoPause.Plays(Turn.Who.MUSIC, { songs.player.now.value.playing }, { songs.player.now.value.song?.id }, songs.player::toggle),
                AutoPause.Plays(Turn.Who.PODCAST, { player.now.value.playing }, { player.now.value.episode?.key }, player::toggle),
                AutoPause.Plays(Turn.Who.BOOK, { desk.player.now.value.playing }, { desk.player.now.value.book?.id }, desk.player::toggle),
            ),
            turn, { player.videoOn }, log = engine::log,
        ).also { it.start() }
    }
    val clipper = remember { Clipper(MarkStore(), player) { syncRef[0]?.soon() } }
    val keys = remember { MediaKeys({ onNow(player, desk, songs) }, { Prefs.value.mediaKeys }) { pressed(it, player, desk, songs) } }
    val statsData = remember { StatsData() }
    val sync = remember {
        SyncLoop(library, { engine.ui.value.config }, { player.playingKey }, statsData, books = { d -> SyncLoop.each(d, desk.books::sync, desk.shelves::sync, desk.room::sync, songs.sender::sync) }, marks = clipper.marks::sync).also { syncRef[0] = it; it.start(scope) }
    }
    val news = remember { NewEpisodes(library).also { it.start(scope) } }
    val videos = remember { Videos(library).also { it.start(scope) } }
    val discover = remember { Discover(library, statsData) }
    val youtube = remember { YouTube().also { videos.accountCookies = it::cookiesForSaving; it.start(scope, videos) } }
    val videoServer = remember {
        VideoServer(videos, library, youtube) { key, pos, playing, ended, rate ->
            val e = library.episode(key) ?: videos.data.value.episodes[key]
            val pause = player.videoTurn(key, playing)
            when {
                e == null || pause -> {}
                // YouTube videos that aren't episodes keep their place here only.
                YouTube.isYouTubeOnly(e) -> videos.saveYouTubePosition(key, pos, ended, playing)
                else -> player.videoState(e, pos, playing, ended, rate)
            }
            pause
        }
    }
    remember {
        engine.keepAudio = { key -> Offline.wanted(library, key) }
        fun job(e: SyncEpisode) = PcJob(
            key = e.key, feedUrl = e.feedUrl, guid = e.guid, podcastTitle = e.podcastTitle, title = e.title,
            publishedAt = e.publishedAt, durationMs = e.durationMs, audioUrl = e.audioUrl, reason = PcReason.UP_NEXT,
        )
        engine.nameJobs = { library.data.value.queue().take(25).map(::job) }
        engine.ownJobs = {
            val audio = library.data.value.queue().take(Offline.KEEP).mapNotNull { e ->
                val f = Offline.file(e.key) ?: return@mapNotNull null
                val out = File(AppFiles.results, "${e.key}.json")
                // Already transcribed from its saved video, at the same length: use that.
                if (TranscriptReuse.tryReuse(videos.transcriptFile(e.key), f, out, engine::log)) null
                else Engine.OwnJob(job(e), f, out)
            }
            audio + videos.transcribeJobs()
                // Already transcribed from its podcast audio, at the same length: use that.
                .filterNot { (e, f, out) -> TranscriptReuse.tryReuse(File(AppFiles.results, "${e.key}.json"), f, out, engine::log) }
                .map { (e, f, out) -> Engine.OwnJob(job(e), f, out) }
        }
        Offline.start(library, scope) { player.now.value.episode?.key }
        Sound.start(library, scope, player.now.map { it.episode?.key })
    }
    val updater = remember { Updater().also { if (it.possible) it.watch() } }
    val dock = remember {
        WindowDock {
            DockState(
                now = player.now.value, library = library.data.value, news = news.state.value, helper = engine.ui.value,
                sync = sync.status.value, stats = statsData.state.value, offline = Offline.have.value,
                failedDownloads = Offline.failed.value.keys, nowMs = System.currentTimeMillis(),
            )
        }.also { it.start(scope) }
    }
    var visible by remember { mutableStateOf(true) }
    val ui by engine.ui.collectAsState()
    val now by player.now.collectAsState()
    val bookNow by desk.player.now.collectAsState()
    val musicNow by songs.player.now.collectAsState()
    val icon = remember { AppIcon() }

    val windowState = rememberWindowState(size = DpSize(1360.dp, 860.dp))
    var raised by remember { mutableStateOf(0) }
    fun show() { visible = true; windowState.isMinimized = false; raised++ }
    var quitting by remember { mutableStateOf(false) }
    // Started again while it was running, maybe hidden in the tray: show this window.
    LaunchedEffect(Unit) {
        while (!quitting) {
            if (withContext(Dispatchers.IO) { OnlyCopy.askedToShow() }) show()
            delay(1_000)
        }
    }
    var updating by remember { mutableStateOf(false) }
    fun update() = updater.update(
        save = {
            // Where you are in the episode or book is kept when it's paused.
            if (player.now.value.playing) player.toggle()
            if (desk.player.now.value.playing) desk.player.toggle()
            if (songs.player.now.value.playing) songs.player.toggle()
        },
        close = { updating = true; quitting = true },
    )
    LaunchedEffect(quitting) {
        if (!quitting) return@LaunchedEffect
        visible = false
        // The new version can't take this one's place until it has really ended.
        if (updating) thread(isDaemon = true) { Thread.sleep(45_000); Runtime.getRuntime().halt(0) }
        withContext(Dispatchers.IO) {
            dock.stop()
            keys.stop()
            player.close()
            desk.player.close()
            songs.player.close()
            // HomePods get their own loudness back.
            PlayOn.app.close()
            desk.server.stop()
            desk.room.close()
            desk.maker.close()
            launch { engine.stopAll() }
            // Where you got to, for the phone.
            sync.last(5_000)
            Thread.sleep(updater.slowClose)
        }
        if (updating) exitProcess(0)
        exitApplication()
    }

    val tray = rememberTrayState()
    // A new book in a series you're waiting for.
    LaunchedEffect(Unit) { desk.shelves.watcher.news.collect { tray.sendNotification(Notification(it.series, it.text)); delay(1_000) } }
    Tray(
        icon = icon,
        state = tray,
        tooltip = "PodcastPlayer",
        onAction = { show() },
        menu = {
            Item("Open", onClick = { show() })
            Item("Hide to tray", onClick = { visible = false })
            Item("Mini player", onClick = { Prefs.change { it.copy(miniPlayer = !it.miniPlayer) } })
            if (musicNow.song != null && songs.inFront) {
                Item(if (musicNow.playing) "Pause" else "Play", onClick = { songs.player.toggle() })
                Item("Next song", onClick = { songs.player.next() })
            } else if (bookNow.book != null && desk.inFront) Item(if (bookNow.playing) "Pause" else "Play", onClick = { desk.player.toggle() })
            else if (now.episode != null) Item(if (now.playing) "Pause" else "Play", onClick = { player.toggle() })
            Item(if (ui.config.paused) "Resume processing" else "Pause processing", onClick = { engine.setConfig { it.copy(paused = !it.paused) } })
            Item("Quit", onClick = { quitting = true })
        },
    )
    ReaderWindow(desk.room, icon)
    val prefs by Prefs.flow.collectAsState()
    if (prefs.miniPlayer && !quitting) MiniPlayer(
        player, desk, songs, clipper, icon, onKey = { ev -> ev.type == KeyEventType.KeyDown && shortcut(ev, player, desk, songs) },
    ) { Prefs.change { it.copy(miniPlayer = false) }; show() }
    // The small player takes the big window's place.
    LaunchedEffect(prefs.miniPlayer) { if (prefs.miniPlayer) windowState.isMinimized = true }
    // Closing the window keeps processing (and any playing episode) going: it minimises to the
    // taskbar, or hides to the tray if that's chosen. Quit from the tray menu ends the app.
    Window(
        onCloseRequest = { if (ui.config.closeToTray) visible = false else windowState.isMinimized = true },
        visible = visible,
        title = "PodcastPlayer",
        icon = icon,
        state = windowState,
        onKeyEvent = { ev -> ev.type == KeyEventType.KeyDown && shortcut(ev, player, desk, songs) },
    ) {
        // Open from the tray, and a second start, also bring it out from behind other windows.
        LaunchedEffect(Unit) { updater.started() }
        LaunchedEffect(Unit) { keys.start(window.windowHandle) }
        if (updater.pressesItself) LaunchedEffect(Unit) {
            // What was found before doesn't count: after an update that would press it again.
            while (!withContext(Dispatchers.IO) { updater.look(asked = false) } || updater.ui.value.next == null) delay(2_000)
            update()
        }
        LaunchedEffect(raised) { if (raised > 0) { window.toFront(); window.requestFocus() } }
        MaterialTheme(colorScheme = colors) {
            val label = when {
                ui.workingTitle != null -> "working"
                ui.queue.isNotEmpty() -> "${ui.queue.size} waiting"
                else -> null
            }
            PlayerApp(
                library, player, sync, news, statsData, videos, videoServer, discover, youtube, desk, songs, auto, updater, clipper, ui.config.dropboxConnected, label,
                processing = { HelperScreen(engine, ui) },
                settings = { SettingsScreen(engine, ui, youtube, updater, auto, songs, ::update) },
            )
        }
    }
}

/**
 * Player keys (when no text box has them): Space play/pause, ← / → back 15 s / on 30 s,
 * Shift+← / Shift+→ slower / faster, or for music the song before and the next one.
 */
private fun shortcut(ev: KeyEvent, player: Player, desk: BookDesk, songs: MusicDesk): Boolean {
    if (ev.isCtrlPressed || ev.isAltPressed || ev.isMetaPressed || Typing.active) return false
    if (songs.inFront) {
        val music = songs.player
        when (ev.key) {
            Key.Spacebar -> music.toggle()
            Key.DirectionLeft -> if (ev.isShiftPressed) music.previous() else music.skip(-Prefs.value.skipBackSec * 1000L)
            Key.DirectionRight -> if (ev.isShiftPressed) music.next() else music.skip(Prefs.value.skipForwardSec * 1000L)
            else -> return false
        }
        return true
    }
    if (desk.inFront) {
        val book = desk.player
        when (ev.key) {
            Key.Spacebar -> book.toggle()
            Key.DirectionLeft -> if (ev.isShiftPressed) book.nudgeSpeed(up = false) else book.skip(-Prefs.value.skipBackSec * 1000L)
            Key.DirectionRight -> if (ev.isShiftPressed) book.nudgeSpeed(up = true) else book.skip(Prefs.value.skipForwardSec * 1000L)
            else -> return false
        }
        return true
    }
    if (player.now.value.episode == null) return false
    when (ev.key) {
        Key.Spacebar -> player.toggle()
        Key.DirectionLeft -> if (ev.isShiftPressed) player.nudgeSpeed(up = false) else player.skip(-Prefs.value.skipBackSec * 1000L)
        Key.DirectionRight -> if (ev.isShiftPressed) player.nudgeSpeed(up = true) else player.skip(Prefs.value.skipForwardSec * 1000L)
        else -> return false
    }
    return true
}

@Composable
private fun HelperScreen(engine: Engine, ui: HelperUi) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Processing", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Working ahead of your Up Next. Transcripts go to the phone through Dropbox.", color = Quiet)

        ui.forgePause?.takeIf { it.active(System.currentTimeMillis()) }?.let { p ->
            Banner(
                "GPU in use by ${p.by} · waiting",
                listOfNotNull(p.reason, "since ${time(p.sinceMs)}", p.untilMs?.let { "until ${time(it)}" }).joinToString(" · "),
            )
        }
        if (ui.config.paused) Banner("Paused", "Nothing runs on the graphics card until you resume.")
        ui.problem?.let { Banner("Problem", it) }

        if (!ui.config.dropboxConnected) DropboxCard(engine, ui.config) else StatusCard(engine, ui)
        if (ui.config.dropboxConnected) QueueCard(ui)
        Text("Whisper and Ollama models are chosen in Settings.", color = Quiet, fontSize = 12.sp)
    }
}

@Composable
private fun SettingsScreen(engine: Engine, ui: HelperUi, youtube: YouTube, updater: Updater, auto: AutoPause, songs: MusicDesk, onUpdate: () -> Unit) {
    val prefs by Prefs.flow.collectAsState()
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        VersionBox(updater, onUpdate)
        Section("Playback") {
            Choice("Skip back", prefs.skipBackSec, listOf(5, 10, 15, 30, 60), { "$it s" }) { v -> Prefs.change { it.copy(skipBackSec = v) } }
            Choice("Skip forward", prefs.skipForwardSec, listOf(10, 15, 30, 45, 60, 90), { "$it s" }) { v -> Prefs.change { it.copy(skipForwardSec = v) } }
            Choice("Keep on this PC", prefs.upNextKept, listOf(PlayerPrefs.ALL, 25, 10, 5, 3, 0), { if (it == 0) "none" else if (it >= PlayerPrefs.ALL) "all of Up Next" else "top $it of Up Next" }) { v -> Prefs.change { it.copy(keepUpNext = v) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(prefs.mediaKeys, onCheckedChange = { v -> Prefs.change { it.copy(mediaKeys = v) } })
                Text("The play, next and previous keys on the keyboard work in other programs too. For podcasts and books, next and previous skip.", fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
            }
            Text("Speed follows the phone: each show's own speed, else the phone's default. Shift+← / → changes it while playing.", color = Quiet, fontSize = 12.sp)
        }
        Section("Auto-pause") { AutoPauseSettings(auto) }
        Section("Vocals and drums") { PartsSettings(songs) }
        Section("Popularity and suggestions") { FameSettings(songs) }
        Section("Lyrics") { LyricsSettings(songs) }
        Section("Lists") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(prefs.showAbout, onCheckedChange = { v -> Prefs.change { it.copy(showAbout = v) } })
                Text("Say what each episode is about, in New and Up Next", fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
        Section("New page") {
            Choice("Look back", prefs.newDays, listOf(3, 7, 14, 30), { "$it days" }) { v -> Prefs.change { it.copy(newDays = v) } }
            Choice("\"My usual shows\" means heard in the last", prefs.usualDays, listOf(14, 30, 60, 90), { "$it days" }) { v -> Prefs.change { it.copy(usualDays = v) } }
        }
        Section("Videos") {
            Choice("Save ahead", prefs.videoSaveAhead, listOf(0, 1, 3, 5, 10), { if (it == 0) "only ones I add" else "top $it of Up Next" }) { v -> Prefs.change { it.copy(videoSaveAhead = v) } }
            Choice("Transcribe saved videos", prefs.videoTranscribe, listOf(true, false), { if (it) "yes (each video can be changed)" else "no, just save them" }) { v -> Prefs.change { it.copy(videoTranscribe = v) } }
            Choice("After watching a saved video", prefs.videoDeleteWatched, listOf(true, false), { if (it) "delete the file, keep the transcript" else "keep the file" }) { v -> Prefs.change { it.copy(videoDeleteWatched = v) } }
            Choice("Quality", prefs.videoMaxHeight, listOf(720, 1080, 1440, 2160), { "${it}p" }) { v -> Prefs.change { it.copy(videoMaxHeight = v) } }
            YouTubeAccount(youtube, prefs)
        }
        Section("Window") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(ui.config.closeToTray, onCheckedChange = { v -> engine.setConfig { it.copy(closeToTray = v) } })
                Text("Close button hides to the tray (off: it minimises to the taskbar). Quit from the tray icon.", fontSize = 13.sp)
            }
        }
        Section("Window Dock") {
            Text("Views for this app's card on Window Dock. Pick one on the dock; ones switched off here aren't offered there.", color = Quiet, fontSize = 13.sp)
            WindowDock.VIEWS.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(v.id !in prefs.dockViewsOff, onCheckedChange = { on -> Prefs.change { it.copy(dockViewsOff = if (on) it.dockViewsOff - v.id else it.dockViewsOff + v.id) } })
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(v.name, fontSize = 14.sp)
                        Text(v.about, color = Quiet, fontSize = 12.sp)
                    }
                }
            }
        }
        if (!ui.config.dropboxConnected) DropboxCard(engine, ui.config)
        else Section("Phone sync (Dropbox)") {
            Text("Connected. Up Next, positions, transcripts and the listening history come through Dropbox.", color = Quiet, fontSize = 13.sp)
            OutlinedButton(onClick = { engine.setConfig { it.copy(dropboxRefreshToken = "") } }) { Text("Disconnect Dropbox") }
        }
        ModelCard(engine, ui)
        LlmCard(engine, ui)
        Section("Files") {
            Text("Settings, logs, saved audio and videos, and Forge's pause file live in ${AppFiles.dir}", color = Quiet, fontSize = 13.sp)
            OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(AppFiles.dir) } }) { Text("Open folder") }
        }
    }
}

/** Which version this is, what's new in a later one, and the button that puts it in. */
@Composable
private fun VersionBox(updater: Updater, onUpdate: () -> Unit) {
    val u by updater.ui.collectAsState()
    val scope = rememberCoroutineScope()
    Section("This version") {
        Text(
            "Version ${u.version}" + (if (u.since > 0) ", here since ${day(u.since)}" else "") + (u.previous?.let { ". Before it: $it" } ?: ""),
            fontSize = 14.sp,
        )
        val next = u.next
        val step = u.step
        when {
            !updater.possible -> Text("This copy can't update itself.", color = Quiet, fontSize = 13.sp)
            step != null -> {
                Text(step, fontSize = 14.sp)
                val percent = Regex("""(\d+)%""").find(step)?.groupValues?.get(1)?.toFloatOrNull()
                if (percent != null) LinearProgressIndicator(progress = { percent / 100 }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            next != null -> {
                Text("Version ${next.version} is out", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                WhatsNew(u.newer)
                Button(onClick = onUpdate) { Text("Update and restart") }
            }
            u.checkedAt > 0 -> {
                Text("This is the newest, checked ${ago(u.checkedAt)}.", color = Quiet, fontSize = 13.sp)
                if (u.previous != null && u.brought.isNotEmpty()) {
                    Text("What the last update brought", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    WhatsNew(u.brought)
                }
            }
        }
        u.problem?.let { problem ->
            Text(problem, color = Color(0xFFB3261E), fontSize = 13.sp)
            TextButton(onClick = { runCatching { Desktop.getDesktop().browse(URI(ReleaseSource.PAGE)) } }) { Text("Open the page with all versions") }
        }
        if (updater.possible) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !u.looking && step == null, onClick = { scope.launch(Dispatchers.IO) { updater.look() } }) { Text(if (u.looking) "Looking" else "Look now") }
            Checkbox(u.auto, onCheckedChange = updater::setAuto)
            Text("Look for new versions a few times a day", fontSize = 13.sp)
        }
    }
}

@Composable
private fun WhatsNew(releases: List<Release>) = releases.take(12).forEach { r ->
    Row {
        Text(r.version, color = Quiet, fontSize = 13.sp, modifier = Modifier.width(70.dp))
        Text(r.what, fontSize = 13.sp)
    }
}

private fun day(ms: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm").format(Date(ms))

@Composable
private fun <T> Choice(label: String, value: T, options: List<T>, show: (T) -> String, onPick: (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(260.dp), fontSize = 14.sp)
        Picker(show(value), options.map { it to show(it) }, onPick)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = Indigo)
            content()
        }
    }
}

@Composable
private fun Banner(title: String, detail: String) {
    Box(Modifier.fillMaxWidth().background(Warn, RoundedCornerShape(10.dp)).padding(12.dp)) {
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, color = Color(0xFF7A4A0A))
            Text(detail, fontSize = 13.sp, color = Color(0xFF7A4A0A))
        }
    }
}

@Composable
private fun DropboxCard(engine: Engine, config: HelperConfig) {
    var key by remember { mutableStateOf(config.dropboxAppKey) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    Section("Connect Dropbox") {
        Text("Use the same Dropbox app key as the phone (Settings › Export on the phone), so both see the same folder.", color = Quiet, fontSize = 13.sp)
        OutlinedTextField(key, { key = it.trim() }, label = { Text("App key") }, singleLine = true, modifier = Modifier.fillMaxWidth().typing())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = key.isNotBlank(), onClick = {
                val random = SecureRandom()
                val verifier = DropboxAuth.verifier { random.nextInt(it) }
                val challenge = DropboxAuth.challenge(verifier) { MessageDigest.getInstance("SHA-256").digest(it) }
                engine.setConfig { it.copy(dropboxAppKey = key, dropboxVerifier = verifier) }
                runCatching { Desktop.getDesktop().browse(URI(DropboxAuth.authorizeUrl(key, challenge))) }
                    .onFailure { message = "Couldn't open the browser: ${it.message}" }
            }) { Text("1. Open Dropbox") }
        }
        OutlinedTextField(code, { code = it.trim() }, label = { Text("2. Paste the code Dropbox shows") }, singleLine = true, modifier = Modifier.fillMaxWidth().typing())
        Button(enabled = code.isNotBlank() && config.dropboxVerifier.isNotBlank(), onClick = {
            GlobalScope.launch(Dispatchers.IO) {
                message = try {
                    val token = Dropbox.exchange(key, code, config.dropboxVerifier)
                    engine.setConfig { it.copy(dropboxRefreshToken = token, dropboxVerifier = "") }
                    engine.checkNow()
                    null
                } catch (e: Exception) {
                    e.message
                }
            }
        }) { Text("3. Connect") }
        message?.let { Text(it, color = Color(0xFFB3261E), fontSize = 13.sp) }
    }
}

@Composable
private fun StatusCard(engine: Engine, ui: HelperUi) {
    Section("Now") {
        val working = ui.workingTitle
        if (working != null) {
            Text(working, fontWeight = FontWeight.Medium)
            Text(ui.workingStep.orEmpty(), color = Quiet, fontSize = 13.sp)
            LinearProgressIndicator(progress = { ui.workingProgress }, modifier = Modifier.fillMaxWidth())
        } else {
            Text(
                when {
                    !ui.modelInstalled -> "Download a model to start."
                    ui.queue.isEmpty() -> "All caught up. Checked ${if (ui.lastCheck > 0) time(ui.lastCheck) else "not yet"}."
                    else -> "${ui.queue.size} waiting"
                },
                color = Quiet,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ui.timesRealTime?.let { Text("Speed: about ${it.toInt()}x real time", fontSize = 13.sp) }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { engine.checkNow() }) { Text("Check now") }
            Button(onClick = { engine.setConfig { it.copy(paused = !it.paused) } }) { Text(if (ui.config.paused) "Resume" else "Pause") }
        }
    }
}

@Composable
private fun ModelCard(engine: Engine, ui: HelperUi) {
    Section("Whisper model") {
        PcModels.all.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ui.config.model == m.id, onClick = { engine.setConfig { it.copy(model = m.id) } })
                Text("${m.label} · ${m.approxMb} MB")
            }
        }
        val d = ui.modelDownload
        when {
            d != null -> LinearProgressIndicator(progress = { d }, modifier = Modifier.fillMaxWidth())
            !ui.modelInstalled -> Button(onClick = { engine.downloadModel() }) { Text("Download model") }
            else -> Text("Installed", color = Quiet, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LlmCard(engine: Engine, ui: HelperUi) {
    Section("Ads, chapters and summaries (Ollama)") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ui.config.llmEnabled, onCheckedChange = { v -> engine.setConfig { it.copy(llmEnabled = v) } })
            Text("After transcribing, have a local model check for ads and write chapters and a summary")
        }
        val models = ui.ollamaModels
        val usable = models.orEmpty().filter(LlmPass::usable)
        Text(
            when {
                models == null -> "Ollama isn't answering at ${ui.config.ollamaUrl}. Transcripts still go to the phone, which finds ads with its own rules."
                usable.isEmpty() -> "Ollama is running but has no chat model. Pull one, for example: ollama pull qwen3:14b"
                ui.config.llmModel == null -> "Using ${ui.llmModel} (picked automatically). Forge can pause it like Whisper."
                else -> "Using ${ui.llmModel}. Forge can pause it like Whisper."
            },
            color = Quiet,
            fontSize = 13.sp,
        )
        if (usable.isNotEmpty() && ui.config.llmEnabled) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ui.config.llmModel == null, onClick = { engine.setConfig { it.copy(llmModel = null) } })
                Text("Automatic")
            }
            usable.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = ui.config.llmModel == m, onClick = { engine.setConfig { it.copy(llmModel = m) } })
                    Text(m)
                }
            }
        }
        OutlinedButton(onClick = { GlobalScope.launch(Dispatchers.IO) { engine.refreshOllama() } }) { Text("Look again") }
    }
}

@Composable
private fun QueueCard(ui: HelperUi) {
    Section("Up next for the PC") {
        if (ui.queue.isEmpty()) Text("Nothing waiting.", color = Quiet, fontSize = 13.sp)
        ui.queue.take(12).forEach { j ->
            Row {
                Column(Modifier.weight(1f)) {
                    Text(j.title.ifBlank { "Untitled episode" }, fontSize = 14.sp)
                    Text(j.podcastTitle, color = Quiet, fontSize = 12.sp)
                }
                Text(if (j.reason == "up-next") "Up Next" else "Usual show", color = Quiet, fontSize = 12.sp, modifier = Modifier.width(90.dp))
            }
        }
        if (ui.recent.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("Finished", fontWeight = FontWeight.Medium, fontSize = 13.sp)
            ui.recent.take(8).forEach { Text("✓ $it", fontSize = 13.sp, color = Quiet) }
        }
    }
}

private fun time(ms: Long): String = SimpleDateFormat("HH:mm").format(Date(ms))

/** The app icon: two play triangles on indigo. */
private class AppIcon : Painter() {
    override val intrinsicSize = Size(64f, 64f)
    override fun DrawScope.onDraw() {
        drawRoundRect(Indigo, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * 0.22f))
        fun tri(x: Float, c: Color) = drawPath(Path().apply {
            moveTo(size.width * x, size.height * 0.28f)
            lineTo(size.width * (x + 0.3f), size.height * 0.5f)
            lineTo(size.width * x, size.height * 0.72f)
            close()
        }, c)
        tri(0.22f, Color.White)
        tri(0.44f, Lavender)
    }
}
