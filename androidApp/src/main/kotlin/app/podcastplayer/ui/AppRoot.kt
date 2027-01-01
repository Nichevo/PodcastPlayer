package app.podcastplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.podcastplayer.data.AppSettings
import app.podcastplayer.ui.components.CrashPrompt
import app.podcastplayer.ui.components.CrashReportDialog
import app.podcastplayer.ui.components.LocalEpisodeAbout
import app.podcastplayer.ui.components.LocalTranscriptStatus
import app.podcastplayer.ui.components.MiniPlayer
import app.podcastplayer.ui.components.PcSyncLine
import app.podcastplayer.core.library.RecentWindow
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.data.toModel
import app.podcastplayer.ui.screens.ClipsScreen
import app.podcastplayer.ui.screens.TranscriptScreen
import app.podcastplayer.ui.screens.ChaptersPage
import app.podcastplayer.ui.screens.NotesPage
import app.podcastplayer.ui.screens.PLAYER_PAGES
import app.podcastplayer.ui.screens.PlayerPages
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.podcastplayer.export.PhoneSync
import app.podcastplayer.update.UpdateCard
import app.podcastplayer.update.UpdateSection
import app.podcastplayer.ui.screens.BookPlayerScreen
import app.podcastplayer.ui.screens.BookScreen
import app.podcastplayer.ui.screens.BooksScreen
import app.podcastplayer.ui.screens.TranscriptSearchScreen
import androidx.compose.runtime.mutableIntStateOf
import app.podcastplayer.core.rules.SmartPlaylistQuery
import app.podcastplayer.ui.screens.AddScreen
import app.podcastplayer.ui.screens.AddToPlaylistDialog
import app.podcastplayer.ui.screens.BackButton
import app.podcastplayer.ui.screens.ManualPlaylistActions
import app.podcastplayer.ui.screens.PlaylistSettingsDialog
import app.podcastplayer.ui.screens.PlaylistsScreen
import app.podcastplayer.ui.screens.RuleEditorScreen
import app.podcastplayer.ui.screens.RulesScreen
import app.podcastplayer.ui.screens.SmartPlaylistEditorScreen
import app.podcastplayer.ui.screens.SmartPlaylistScreen
import app.podcastplayer.ui.screens.newRule
import app.podcastplayer.ui.screens.EpisodeScreen
import app.podcastplayer.ui.screens.GuestActions
import app.podcastplayer.ui.screens.GuestScreen
import app.podcastplayer.ui.screens.PlayerScreen
import app.podcastplayer.ui.screens.PodcastScreen
import app.podcastplayer.ui.screens.PodcastSettingsDialog
import app.podcastplayer.ui.screens.PodcastsScreen
import app.podcastplayer.ui.screens.DiscoverScreen
import app.podcastplayer.ui.screens.ShowPreviewDialog
import app.podcastplayer.ui.screens.TidyUpScreen
import app.podcastplayer.core.discovery.Suggestion
import app.podcastplayer.ui.screens.SettingsScreen
import app.podcastplayer.core.books.BookHistory
import app.podcastplayer.ui.screens.StatsScreen
import app.podcastplayer.ui.screens.HistoryScreen
import app.podcastplayer.ui.screens.RecapScreen
import app.podcastplayer.ui.screens.RestoreScreen
import app.podcastplayer.ui.screens.UpNextScreen
import app.podcastplayer.ui.screens.MusicPlaces
import app.podcastplayer.ui.screens.MusicScreen
import app.podcastplayer.ui.screens.SongListScreen
import app.podcastplayer.ui.screens.BetweenScreen
import app.podcastplayer.ui.screens.SongPlayerScreen
import app.podcastplayer.ui.screens.GapLine
import app.podcastplayer.ui.screens.PodcastsHome
import app.podcastplayer.ui.screens.PodcastsPage
import app.podcastplayer.ui.screens.recentFacts
import app.podcastplayer.core.library.RecentFeed
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.MusicNote
import app.podcastplayer.ui.screens.RecentScreen
import app.podcastplayer.data.SwipeAction
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.ui.components.SwipeSettingsDialog
import app.podcastplayer.ui.components.SwipeSetup

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("upnext", "Up Next", Icons.AutoMirrored.Filled.QueueMusic),
    Tab("podcasts", "Podcasts", Icons.Filled.Podcasts),
    Tab("audiobooks", "Audiobooks", Icons.Filled.Headphones),
    Tab("music", "Music", Icons.Filled.MusicNote),
)

@Composable
fun AppRoot(
    sharedText: String?,
    onSharedTextConsumed: () -> Unit,
    openRoute: String? = null,
    onOpenRouteConsumed: () -> Unit = {},
    vm: MainViewModel = viewModel(),
) {
    val nav = rememberNavController()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val queue by vm.upNext.collectAsStateWithLifecycle()
    val podcasts by vm.podcasts.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val downloadedBytes by vm.downloadedBytes.collectAsStateWithLifecycle()
    val eventCount by vm.eventCount.collectAsStateWithLifecycle()
    val deviceVolumes by vm.repo.deviceVolumes.flow.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val playlistCounts by vm.playlistCounts.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val podcastEntities = podcasts.map { it.podcast }
    val transcribedCount by vm.transcribedCount.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val transcriptStatus by vm.transcriptStatus.collectAsStateWithLifecycle()
    val modelDownload by vm.modelDownload.collectAsStateWithLifecycle()
    var modelsVersion by remember { mutableIntStateOf(0) }
    val clips by vm.clips.collectAsStateWithLifecycle()
    val hits by vm.hits.collectAsStateWithLifecycle()
    var addToPlaylist by remember { mutableStateOf<List<Long>?>(null) }
    val upIds by vm.upNextIds.collectAsStateWithLifecycle()
    val inPlaylists by vm.playlistEpisodeIds.collectAsStateWithLifecycle()
    var editSwipes by remember { mutableStateOf(false) }
    var crashReport by remember { mutableStateOf(false) }
    val swipePlaylist = playlists.firstOrNull { it.id == settings.swipePlaylistId && !it.smart }
    val swipe = SwipeSetup(settings.swipeRight, settings.swipeLeft, upIds, inPlaylists, swipePlaylist?.name) { id, action, remove ->
        when {
            remove -> vm.removeFromUpNextWithNote(id)
            action == SwipeAction.PLAY_NEXT -> vm.playNext(listOf(id))
            action == SwipeAction.PLAY_LAST -> vm.playLast(listOf(id))
            action == SwipeAction.PLAYLIST ->
                if (swipePlaylist != null) vm.addToPlaylist(swipePlaylist.id, listOf(id)) else addToPlaylist = listOf(id)
            else -> Unit
        }
    }
    val books by vm.books.data.collectAsStateWithLifecycle()
    val music by vm.music.music.data.collectAsStateWithLifecycle()
    val songCover: (String) -> String? = remember(music.pictures, music.loaded) { { vm.music.music.coverUrl(it) } }
    val songPlaces = remember {
        MusicPlaces(
            album = { nav.navigate("music/album/" + android.net.Uri.encode(it)) { launchSingleTop = true } },
            artist = { nav.navigate("music/artist?name=" + android.net.Uri.encode(it)) { launchSingleTop = true } },
            playlist = { nav.navigate("music/list/$it") { launchSingleTop = true } },
            between = { nav.navigate("music/between") { launchSingleTop = true } },
            stats = { nav.navigate("stats?music=true") { launchSingleTop = true } },
            space = { nav.navigate("settings?storage=true") { launchSingleTop = true } },
            settings = { nav.navigate("settings") { launchSingleTop = true } },
        )
    }
    val openSettings = { nav.navigate("settings") { launchSingleTop = true } }
    val snackbar = remember { SnackbarHostState() }

    // Unfolded inner screen: show Up Next and the player side by side.
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.clearMessage() }
    }
    var addText by remember { mutableStateOf("") }
    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            addText = sharedText
            onSharedTextConsumed()
            nav.navigate("add") { launchSingleTop = true }
            vm.submitAddInput(sharedText) { id -> nav.navigate("podcast/$id") }
        }
    }

    LaunchedEffect(openRoute) {
        if (openRoute != null) {
            onOpenRouteConsumed()
            runCatching { nav.navigate(openRoute) { launchSingleTop = true } }
        }
    }

    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    CompositionLocalProvider(LocalTranscriptStatus provides transcriptStatus) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (route != "player") {
                Column {
                    if (!(wide && route == "upnext")) {
                        MiniPlayer(
                            state = player,
                            skipBackSeconds = settings.skipBackSeconds,
                            onOpen = { nav.navigate("player") { launchSingleTop = true } },
                            onPlayPause = vm.player::togglePlayPause,
                            onSkipBack = vm.player::skipBack,
                            onNextSong = vm.player::nextSong,
                        )
                    }
                    NavigationBar {
                        tabs.forEach { t ->
                            NavigationBarItem(
                                selected = route == t.route,
                                onClick = {
                                    // Always to the tab's own page: what was opened on top of one is closed first, so that
                                    // it isn't kept either. The tab's page itself is, with where it was scrolled to.
                                    if (tabs.none { it.route == route }) tabs.sortedBy { it.route == "upnext" }.any { nav.popBackStack(it.route, inclusive = false) }
                                    if (nav.currentDestination?.route != t.route) nav.navigate(t.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(t.icon, null) },
                                label = { Text(t.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            NavHost(nav, startDestination = "upnext") {
                composable("upnext") {
                    val gaps by vm.music.between.gaps.collectAsStateWithLifecycle()
                    WithAbout(vm, settings, queue?.map { it.episode.id }) {
                    val upNext = @Composable {
                        UpNextScreen(
                            queue = queue,
                            // The time left is at the podcasts' speed, not an audiobook's or a song's.
                            player = if (player.bookId != null || player.songId != null) player.copy(speed = settings.defaultSpeed) else player,
                            onPlay = vm::play,
                            onOpenEpisode = { nav.navigate("episode/$it") },
                            onRemove = { vm.removeFromUpNext(it) },
                            onReorder = { vm.reorderUpNext(it) },
                            onGetNow = { vm.download(listOf(it), getNow = true) },
                            pinnedId = player.episodeId,
                            topLabel = "Play next",
                            under = if (gaps.isEmpty()) null else { id -> gaps[id.toString()]?.let { GapLine(id.toString(), it, music, vm.music) { songPlaces.between() } } },
                            above = {
                                if (PhoneSync.enabled(settings.export)) PcSyncLine()
                                UpdateCard(vm.updates, playing = player.isPlaying, after = "Your episode goes on where it was.")
                            },
                            actions = {
                                IconButton(onClick = { nav.navigate("history") }) { Icon(Icons.Filled.History, "Listening history") }
                                IconButton(onClick = openSettings) { Icon(Icons.Filled.Settings, "Settings") }
                            },
                        )
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { upNext() }
                            VerticalDivider()
                            Surface(Modifier.weight(1f).fillMaxHeight()) { Player(vm, player, settings, onClose = null, nav = { nav.navigate(it) }, onAddToPlaylist = { addToPlaylist = it }) }
                        }
                    } else {
                        upNext()
                    }
                    }
                }
                composable("podcasts") {
                    var page by rememberSaveable { mutableStateOf(PodcastsPage.NEW) }
                    val interests by vm.interests.collectAsStateWithLifecycle()
                    val choices by vm.discoverChoices.collectAsStateWithLifecycle()
                    // New always looks back one week; the old range chips are gone.
                    val opts = settings.recent.copy(window = RecentWindow.WEEK)
                    val recent by remember(opts.window) { vm.recent(opts.window) }.collectAsStateWithLifecycle(null)
                    val usualShows = remember(interests) { interests?.values?.filter { it.usual }?.map { it.podcastId }?.toSet() }
                    val newCount = remember(recent, opts, upIds, inPlaylists, usualShows) { recent?.let { RecentFeed.arrange(it, opts, System.currentTimeMillis(), recentFacts(swipe, usualShows)).size } }
                    val home = PodcastsHome(
                        page, newCount, { page = it },
                        onAdd = { nav.navigate("add") { launchSingleTop = true } },
                        onSearch = { nav.navigate("search") },
                        onDiscover = { nav.navigate("discover") { launchSingleTop = true } },
                        onRefresh = vm::refreshAll,
                        onStats = { nav.navigate("stats") },
                        onClips = { nav.navigate("clips") },
                        onTidy = { nav.navigate("tidy") { launchSingleTop = true } },
                        onSwipes = { editSwipes = true },
                        onSettings = openSettings,
                    )
                    when (page) {
                        PodcastsPage.NEW -> WithAbout(vm, settings, recent?.map { it.episode.id }) { RecentScreen(
                            home = home,
                            loaded = recent,
                            options = opts,
                            swipe = swipe,
                            onOptions = vm::updateRecent,
                            onOpenEpisode = { nav.navigate("episode/$it") },
                            onPlay = vm::play,
                            onPlayNext = { vm.playNext(it) },
                            onPlayLast = { vm.playLast(it) },
                            onAddToPlaylist = { addToPlaylist = it },
                            onSetPlayed = { ids, played -> vm.setPlayed(ids, played) },
                            onDownload = { vm.download(it, getNow = false) },
                            usualShows = usualShows,
                        ) }
                        PodcastsPage.SHOWS -> {
                            val tidy = remember(interests, podcasts) {
                                val ids = interests?.values?.filter { it.tidy != null }?.map { it.podcastId }?.toSet().orEmpty()
                                podcasts.filter { it.podcast.id in ids }
                            }
                            val cardHidden = choices.cardHiddenUntil > System.currentTimeMillis()
                            PodcastsScreen(
                                home,
                                podcasts,
                                sort = settings.podcastSort,
                                onSort = { sort -> vm.updateSettings { it.copy(podcastSort = sort) } },
                                onOpen = { nav.navigate("podcast/$it") },
                                tidyCount = if (cardHidden) 0 else tidy.size,
                                tidyBytes = tidy.sumOf { it.downloadedBytes },
                                onTidy = { nav.navigate("tidy") { launchSingleTop = true } },
                                onHideTidy = vm::hideTidyCard,
                            )
                        }
                        PodcastsPage.PLAYLISTS -> PlaylistsScreen(
                            home,
                            playlists = playlists,
                            counts = playlistCounts,
                            rules = rules,
                            onOpen = { nav.navigate("playlist/${it.id}") },
                            onOpenRules = { nav.navigate("rules") },
                            onNewPlaylist = { name -> vm.createPlaylist(name, null) { id -> nav.navigate("playlist/$id") } },
                            onNewSmartPlaylist = { nav.navigate("smart/0") },
                        )
                    }
                }
                composable("music") {
                    MusicFresh(vm)
                    MusicScreen(music, player, synced = settings.export.pcSync, cover = songCover, act = vm.music, go = songPlaces)
                }
                composable("music/list/{id}") { entry ->
                    MusicFresh(vm)
                    SongListScreen(music, player, songCover, vm.music, songPlaces, onBack = { nav.popBackStack() }, playlistId = entry.arguments?.getString("id"))
                }
                composable("music/album/{id}") { entry ->
                    MusicFresh(vm)
                    SongListScreen(music, player, songCover, vm.music, songPlaces, onBack = { nav.popBackStack() }, albumId = entry.arguments?.getString("id"))
                }
                composable("music/artist?name={name}", arguments = listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" })) { entry ->
                    MusicFresh(vm)
                    SongListScreen(music, player, songCover, vm.music, songPlaces, onBack = { nav.popBackStack() }, artist = entry.arguments?.getString("name"))
                }
                composable("music/between") { BetweenScreen(music, vm.music) { nav.popBackStack() } }
                composable("discover") {
                    val page by vm.discover.collectAsStateWithLifecycle()
                    val discoverBusy by vm.discoverBusy.collectAsStateWithLifecycle()
                    val preview by vm.preview.collectAsStateWithLifecycle()
                    var previewing by remember { mutableStateOf<Suggestion?>(null) }
                    DiscoverScreen(
                        page = page,
                        busy = discoverBusy,
                        onLoad = { vm.loadDiscover(it) },
                        onBack = { nav.popBackStack() },
                        onOpen = { previewing = it; vm.openPreview(it.show.feedUrl) },
                        onSubscribe = { url -> vm.subscribe(url) { vm.dismissSuggestion(url, forever = false) } },
                        onDismiss = { vm.dismissSuggestion(it) },
                        hasPodcastIndexKey = settings.podcastIndexKey.isNotBlank() && settings.podcastIndexSecret.isNotBlank(),
                    )
                    val p = preview
                    if (p != null) {
                        val close = { previewing = null; vm.closePreview() }
                        ShowPreviewDialog(
                            suggestion = previewing?.takeIf { it.show.feedUrl == p.first },
                            parsed = p.second,
                            onSubscribe = { val url = p.first; close(); vm.subscribe(url) { id -> vm.dismissSuggestion(url, forever = false); nav.navigate("podcast/$id") } },
                            onDismissShow = { vm.dismissSuggestion(p.first); close() },
                            onClose = close,
                        )
                    }
                }
                composable("tidy") {
                    val interests by vm.interests.collectAsStateWithLifecycle()
                    TidyUpScreen(
                        podcasts = podcasts,
                        interests = interests,
                        onBack = { nav.popBackStack() },
                        onOpen = { nav.navigate("podcast/$it") },
                        onUnsubscribe = vm::unsubscribeAll,
                        onStopDownloads = { vm.stopDownloads(it) },
                        onKeep = vm::keepShow,
                        onUnkeep = vm::unkeepShow,
                    )
                }
                composable("stats?music={music}", arguments = listOf(navArgument("music") { type = NavType.BoolType; defaultValue = false })) { entry ->
                    val stats by vm.stats.collectAsStateWithLifecycle()
                    val statsError by vm.statsError.collectAsStateWithLifecycle()
                    StatsScreen(
                        stats = stats,
                        error = statsError,
                        onRetry = vm::retryStats,
                        onBack = { nav.popBackStack() },
                        onOpenEpisode = { nav.navigate("episode/$it") },
                        onOpenRecap = { nav.navigate("recap/$it") },
                        onExportCsv = vm::exportStatsZip,
                        books = remember(books.books, books.states, books.days, books.pcDays) { BookHistory(books.books, books.states, books.days + books.pcDays) },
                        onOpenBook = { nav.navigate("book/$it") },
                        music = remember(music.days, music.pcDays) { music.days + music.pcDays },
                        songs = music.byId,
                        startOnMusic = entry.arguments?.getBoolean("music") == true,
                        onOpenHistory = { nav.navigate("history") },
                    )
                }
                composable("history") {
                    val stats by vm.stats.collectAsStateWithLifecycle()
                    val statsError by vm.statsError.collectAsStateWithLifecycle()
                    val artwork = remember(podcasts) { podcasts.associate { it.podcast.id to it.podcast.imageUrl } }
                    val finished = remember(stats) {
                        stats?.histories?.values?.filter { it.outcome == EpisodeOutcome.FINISHED }?.map { it.episodeId }?.toSet().orEmpty()
                    }
                    // Queuing a finished episode from here means hearing it again from the start.
                    val historySwipe = swipe.copy(onSwipe = { id, action, remove ->
                        when {
                            !remove && id in finished && action == SwipeAction.PLAY_NEXT -> vm.listenAgain(id, ListenAgain.NEXT)
                            !remove && id in finished && action == SwipeAction.PLAY_LAST -> vm.listenAgain(id, ListenAgain.LAST)
                            else -> swipe.onSwipe(id, action, remove)
                        }
                    })
                    HistoryScreen(
                        stats = stats,
                        error = statsError,
                        onRetry = vm::retryStats,
                        artwork = artwork,
                        swipe = historySwipe,
                        onBack = { nav.popBackStack() },
                        onOpenEpisode = { nav.navigate("episode/$it") },
                        onResume = vm::play,
                        onListenAgain = vm::listenAgain,
                        onAddToPlaylist = { addToPlaylist = listOf(it) },
                    )
                }
                composable("recap/{year}", arguments = listOf(navArgument("year") { type = NavType.IntType })) { entry ->
                    val stats by vm.stats.collectAsStateWithLifecycle()
                    RecapScreen(
                        stats = stats,
                        year = entry.arguments?.getInt("year") ?: 0,
                        onBack = { nav.popBackStack() },
                        onOpenEpisode = { nav.navigate("episode/$it") },
                    )
                }
                composable("playlist/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val playlist by remember(id) { vm.playlist(id) }.collectAsStateWithLifecycle(null)
                    val p = playlist
                    if (p?.smart == true) {
                        val episodes by remember(id) { vm.smartEpisodes(id) }.collectAsStateWithLifecycle(null)
                        SmartPlaylistScreen(
                            playlist = p,
                            episodes = episodes,
                            onBack = { nav.popBackStack() },
                            onEdit = { nav.navigate("smart/$id") },
                            onOpenEpisode = { nav.navigate("episode/$it") },
                            onPlay = vm::play,
                            onPlayNext = { vm.playNext(it) },
                            onPlayLast = { vm.playLast(it) },
                            onAddToPlaylist = { addToPlaylist = it },
                            swipe = swipe,
                        )
                    } else if (p != null) {
                        val entries by remember(id) { vm.playlistEntries(id) }.collectAsStateWithLifecycle(null)
                        var showSettings by remember { mutableStateOf(false) }
                        UpNextScreen(
                            queue = entries,
                            player = player,
                            onPlay = vm::play,
                            onOpenEpisode = { nav.navigate("episode/$it") },
                            onRemove = { vm.removeFromPlaylist(id, it) },
                            onReorder = { vm.reorderPlaylist(id, it) },
                            onGetNow = { vm.download(listOf(it), getNow = true) },
                            title = p.name,
                            emptyTitle = "This playlist is empty",
                            emptyBody = "Long-press episodes on a podcast page and tap the playlist button, or point an auto-add rule here.",
                            navigationIcon = { BackButton { nav.popBackStack() } },
                            actions = {
                                ManualPlaylistActions(
                                    onPlayAll = { vm.playLast(entries.orEmpty().map { it.episode.id }) },
                                    onSettings = { showSettings = true },
                                    canPlay = !entries.isNullOrEmpty(),
                                )
                            },
                        )
                        if (showSettings) {
                            PlaylistSettingsDialog(
                                playlist = p,
                                onSave = { vm.updatePlaylist(it); showSettings = false },
                                onDelete = { showSettings = false; vm.deletePlaylist(id); nav.popBackStack() },
                                onDismiss = { showSettings = false },
                            )
                        }
                    }
                }
                composable("smart/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    if (id == 0L) {
                        SmartPlaylistEditorScreen(
                            isNew = true,
                            initialName = "",
                            initialQuery = SmartPlaylistQuery(),
                            podcasts = podcastEntities,
                            preview = vm::previewSmart,
                            onSave = { name, q -> vm.createPlaylist(name, q) { newId -> nav.popBackStack(); nav.navigate("playlist/$newId") } },
                            onDelete = null,
                            onBack = { nav.popBackStack() },
                        )
                    } else {
                        val playlist by remember(id) { vm.playlist(id) }.collectAsStateWithLifecycle(null)
                        val p = playlist
                        if (p != null) {
                            key(p.id) {
                                SmartPlaylistEditorScreen(
                                    isNew = false,
                                    initialName = p.name,
                                    initialQuery = vm.queryOf(p),
                                    podcasts = podcastEntities,
                                    preview = vm::previewSmart,
                                    onSave = { name, q -> vm.saveSmartPlaylist(p, name, q); nav.popBackStack() },
                                    onDelete = { vm.deletePlaylist(id); nav.popBackStack("podcasts", inclusive = false) },
                                    onBack = { nav.popBackStack() },
                                )
                            }
                        }
                    }
                }
                composable("rules") {
                    RulesScreen(
                        rules = rules,
                        podcasts = podcastEntities,
                        playlists = playlists,
                        onBack = { nav.popBackStack() },
                        onOpen = { nav.navigate("rule/$it") },
                        onNew = { nav.navigate("rule/0") },
                        onToggle = { id, on -> vm.setRuleEnabled(id, on) },
                        onMove = { id, up -> vm.moveRule(id, up) },
                    )
                }
                composable("rule/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val initial = if (id == 0L) newRule() else rules.firstOrNull { it.id == id }
                    if (initial != null) {
                        key(id) {
                            RuleEditorScreen(
                                initial = initial,
                                podcasts = podcastEntities,
                                playlists = playlists,
                                preview = vm::previewRule,
                                onSave = { vm.saveRule(it); nav.popBackStack() },
                                onDelete = if (id == 0L) null else ({ vm.deleteRule(id); nav.popBackStack() }),
                                onBack = { nav.popBackStack() },
                            )
                        }
                    }
                }
                composable("add") {
                    AddScreen(
                        initialText = addText,
                        results = results,
                        subscribed = podcasts.associate { it.podcast.feedUrl to it.podcast.id },
                        onOpenPodcast = { id -> nav.navigate("podcast/$id") },
                        busy = busy,
                        onSubmit = { text -> vm.submitAddInput(text) { id -> nav.navigate("podcast/$id") } },
                        onSubscribe = { url -> vm.subscribe(url) { id -> nav.navigate("podcast/$id") } },
                        onImportOpml = vm::importOpml,
                        onFindGuest = { nav.navigate("guest") },
                        onRestore = { nav.navigate("restore") { launchSingleTop = true } }.takeIf { podcasts.isEmpty() },
                    )
                }
                composable("settings?storage={storage}", arguments = listOf(navArgument("storage") { type = NavType.BoolType; defaultValue = false })) { entry ->
                    val storage by androidx.compose.runtime.produceState<app.podcastplayer.core.sync.PhoneStorage?>(null, downloadedBytes, books.have, music.usedBytes) { value = vm.storage() }
                    // A new transcript for an episode that has one already doesn't show in the database.
                    val live by app.podcastplayer.transcribe.Transcription.live.collectAsStateWithLifecycle()
                    SettingsScreen(
                        settings = settings,
                        downloadedBytes = downloadedBytes,
                        eventCount = eventCount,
                        storage = storage,
                        toStorage = entry.arguments?.getBoolean("storage") == true,
                        onUpdate = { vm.updateSettings(it) },
                        onUpdateDownloads = { vm.updateDownloadRules(it) },
                        onUpdateTranscription = { vm.updateTranscription(it) },
                        onCleanUp = vm::cleanUpStorage,
                        onExportOpml = vm::exportOpml,
                        transcribedCount = transcribedCount,
                        transcribingNow = transcribing.isNotEmpty() || live != null,
                        installedModels = remember(modelDownload, modelsVersion) { vm.installedModels() },
                        modelDownload = modelDownload,
                        onDownloadModel = vm::downloadModel,
                        onCancelModelDownload = vm::cancelModelDownload,
                        onDeleteModel = { vm.deleteModel(it); modelsVersion++ },
                        onStopTranscription = { vm.stopTranscription() },
                        transcribeAhead = vm::transcribeAhead,
                        onTurnOnTranscription = { vm.turnOnTranscription(); modelsVersion++ },
                        onOpenClips = { nav.navigate("clips") },
                        onOpenStats = { nav.navigate("stats") },
                        onOpenHistory = { nav.navigate("history") },
                        onExportSettings = vm::updateExportSettings,
                        onPickExportFolder = vm::setExportFolder,
                        onConnectDropbox = vm::connectDropbox,
                        onFinishDropbox = vm::finishDropbox,
                        onExportNow = vm::exportNow,
                        onRestore = { nav.navigate("restore") { launchSingleTop = true } },
                        onPauseAutoDownloads = { vm.setAutoDownloadsPaused(it) },
                        onEditSwipes = { editSwipes = true },
                        rememberedVolumes = deviceVolumes.entries,
                        onForgetVolume = { vm.repo.deviceVolumes.forget(it) },
                        onForgetAllVolumes = { vm.repo.deviceVolumes.forgetAll() },
                        onShowCrashReport = { crashReport = true },
                        version = { UpdateSection(vm.updates, "PodcastPlayer ${app.podcastplayer.BuildConfig.VERSION_NAME}", playing = player.isPlaying) },
                        onBack = { nav.popBackStack() },
                    )
                }
                composable("restore") {
                    LaunchedEffect(Unit) { vm.restore.open() }
                    val restore by vm.restore.state.collectAsStateWithLifecycle()
                    RestoreScreen(
                        restore, vm.restore.phone, vm.restore::parts, vm.restore::pick, vm.restore::pick, vm.restore::restore,
                        onOpenBackupSettings = openSettings, onBack = { nav.popBackStack() },
                    )
                }
                composable("audiobooks") {
                    BooksFresh(vm)
                    BooksScreen(
                        d = books,
                        player = player,
                        synced = PhoneSync.enabled(settings.export),
                        cover = { id -> remember(id, books.covers) { vm.books.coverUrl(id) } },
                        onOpen = { nav.navigate("book/$it") },
                        onPlay = { vm.playBook(it) },
                        onPaper = vm::setBookPaper,
                        onOpenSettings = openSettings,
                    )
                }
                composable("book/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    val id = entry.arguments?.getString("id").orEmpty()
                    BooksFresh(vm)
                    BookScreen(
                        b = books.book(id),
                        d = books,
                        player = player,
                        cover = remember(id, books.covers) { vm.books.coverUrl(id) },
                        onBack = { nav.popBackStack() },
                        onPlay = { at -> vm.playBook(id, at) },
                        onWant = { vm.wantBook(id, it) },
                        onTryNow = vm::fetchBooksNow,
                        onStatus = { vm.setBookStatus(id, it) },
                        onOpen = { nav.navigate("book/$it") },
                        onPaper = vm::setBookPaper,
                        onDeleteMark = { vm.deleteBookmark(id, it) },
                        onRemoveFinished = { vm.books.setRemoveFinished(it) },
                    )
                }
                composable("player") {
                    Player(vm, player, settings, onClose = { nav.popBackStack() }, nav = { nav.navigate(it) }, onAddToPlaylist = { addToPlaylist = it })
                }
                composable("podcast/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val podcast by remember(id) { vm.podcast(id) }.collectAsStateWithLifecycle(null)
                    val episodes by remember(id) { vm.episodes(id) }.collectAsStateWithLifecycle(null)
                    var showSettings by remember { mutableStateOf(false) }
                    PodcastScreen(
                        podcast = podcast,
                        episodes = episodes,
                        onBack = { nav.popBackStack() },
                        onOpenEpisode = { nav.navigate("episode/$it") },
                        onPlay = vm::play,
                        onPlayNext = { vm.playNext(it) },
                        onPlayLast = { vm.playLast(it) },
                        onSetPlayed = { ids, played -> vm.setPlayed(ids, played) },
                        onDownload = { vm.download(it, getNow = false) },
                        onOpenSettings = { showSettings = true },
                        onAddToPlaylist = { addToPlaylist = it },
                        swipe = swipe,
                        onSubscribe = { podcast?.let { p -> vm.subscribe(p.feedUrl) {} } },
                    )
                    val p = podcast
                    if (showSettings && p != null) {
                        PodcastSettingsDialog(
                            podcast = p,
                            global = settings,
                            folders = remember(podcasts) { podcastEntities.mapNotNull { it.folder?.trim()?.takeIf(String::isNotEmpty) }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() } },
                            onSave = { vm.updatePodcast(it); showSettings = false },
                            upNextCount = episodes.orEmpty().count { it.id in upIds },
                            onUnsubscribe = { vm.unsubscribe(p.id); showSettings = false; nav.popBackStack() },
                            onDismiss = { showSettings = false },
                        )
                    }
                }
                composable(
                    "transcript/{id}?at={at}",
                    arguments = listOf(
                        navArgument("id") { type = NavType.LongType },
                        navArgument("at") { type = NavType.LongType; defaultValue = -1L },
                    ),
                ) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val at = entry.arguments?.getLong("at")?.takeIf { it >= 0 }
                    val item by remember(id) { vm.episode(id) }.collectAsStateWithLifecycle(null)
                    val transcript by remember(id) { vm.transcript(id) }.collectAsStateWithLifecycle(null)
                    val lines by remember(id) { vm.transcriptLines(id) }.collectAsStateWithLifecycle(emptyList())
                    val ads by remember(id) { vm.ads(id) }.collectAsStateWithLifecycle(emptyList())
                    val adModels = remember(ads) { ads.map { app.podcastplayer.core.ads.AdSegment(it.startMs, it.endMs, it.source, it.confidence) } }
                    val heard = androidx.compose.runtime.key(id) { rememberEpisodeVoices(vm, id, transcript, lines, adModels) }
                    var naming by remember(id) { mutableStateOf<Int?>(null) }
                    NameVoice(vm, id, heard.named, naming, item?.episode?.downloadState == app.podcastplayer.data.DownloadState.DONE) { naming = null }
                    TranscriptScreen(
                        item = item,
                        transcript = transcript,
                        lines = lines,
                        ads = ads,
                        positionMs = if (player.episodeId == id) player.positionMs else null,
                        hasFeedTranscript = item?.episode?.let { vm.hasFeedTranscript(it) } ?: false,
                        startAtMs = at,
                        onBack = { nav.popBackStack() },
                        onPlayFrom = { vm.playFrom(id, it) },
                        onGetTranscript = { vm.getTranscript(id) },
                        onTranscribeOnDevice = { vm.transcribeOnDevice(id) },
                        onDelete = { vm.deleteTranscript(id) },
                        onSaveClip = { start, end, text -> vm.saveClip(id, start, end, text) },
                        people = heard.people,
                        onNameVoice = { naming = it },
                        redoing = redoing(id),
                    )
                }
                composable(
                    "guest?name={name}",
                    arguments = listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    val guest by vm.guest.collectAsStateWithLifecycle()
                    val guestBusy by vm.guestBusy.collectAsStateWithLifecycle()
                    val openEpisode: (Long) -> Unit = { nav.navigate("episode/$it") }
                    GuestScreen(
                        initialName = entry.arguments?.getString("name").orEmpty(),
                        results = guest,
                        busy = guestBusy,
                        subscribedFeeds = podcasts.map { it.podcast.feedUrl }.toSet(),
                        onSearch = { vm.searchGuest(it) },
                        onBack = { nav.popBackStack() },
                        onOpenSettings = { nav.navigate("settings") { launchSingleTop = true } },
                        actions = GuestActions(
                            open = { g -> vm.withGuestEpisode(g) { openEpisode(it) } },
                            play = vm::guestPlay,
                            playNext = vm::guestPlayNext,
                            playLast = vm::guestPlayLast,
                            download = vm::guestDownload,
                            subscribe = { g -> vm.subscribe(g.feedUrl) { id -> nav.navigate("podcast/$id") } },
                        ),
                    )
                }
                composable("search") {
                    TranscriptSearchScreen(
                        hits = hits,
                        transcribedCount = transcribedCount,
                        onSearch = vm::search,
                        onBack = { nav.popBackStack() },
                        onPlayFrom = { id, pos -> vm.playFrom(id, pos) },
                        onOpenTranscript = { id, pos -> nav.navigate("transcript/$id?at=$pos") },
                    )
                }
                composable("clips") {
                    ClipsScreen(
                        clips = clips,
                        onBack = { nav.popBackStack() },
                        onPlay = { vm.playFrom(it.episodeId, it.startMs) },
                        onShare = vm::shareClip,
                        onNote = { c, note -> vm.updateClipNote(c, note) },
                        onDelete = vm::deleteClip,
                        onExport = vm::exportClips,
                    )
                }
                composable("episode/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val item by remember(id) { vm.episode(id) }.collectAsStateWithLifecycle(null)
                    val transcript by remember(id) { vm.transcript(id) }.collectAsStateWithLifecycle(null)
                    val episodeClips by remember(id) { vm.clipsFor(id) }.collectAsStateWithLifecycle(emptyList())
                    val e = item?.episode
                    val podcastOfEpisode by remember(e?.podcastId) { vm.podcast(e?.podcastId ?: 0) }.collectAsStateWithLifecycle(null)
                    val episodeInsight by remember(id) { vm.insight(id) }.collectAsStateWithLifecycle(null)
                    val episodeAds by remember(id) { vm.ads(id) }.collectAsStateWithLifecycle(null)
                    EpisodeScreen(
                        item = item,
                        insight = episodeInsight,
                        isCurrent = player.episodeId == id,
                        loadChapters = { e?.let { vm.chapters(it) } ?: emptyList() },
                        persons = e?.let { vm.persons(it) } ?: emptyList(),
                        onFindGuest = { name -> nav.navigate("guest?name=" + android.net.Uri.encode(name)) },
                        onPlayAt = { vm.playFrom(id, it, PlaybackEventType.SEEK) },
                        podcastLink = podcastOfEpisode?.link,
                        onBack = { nav.popBackStack() },
                        onOpenPodcast = { nav.navigate("podcast/$it") },
                        onPlay = { vm.play(id) },
                        onPlayNext = { vm.playNext(listOf(id)) },
                        onPlayLast = { vm.playLast(listOf(id)) },
                        onAddToPlaylist = { addToPlaylist = listOf(id) },
                        onDownload = { getNow -> vm.download(listOf(id), getNow) },
                        onDeleteDownload = { e?.let { vm.deleteDownload(it) } },
                        onStars = { vm.setStars(id, it) },
                        onSetPlayed = { vm.setPlayed(listOf(id), it) },
                        onSeek = vm.player::seekTo,
                        transcript = transcript,
                        hasFeedTranscript = e?.let { vm.hasFeedTranscript(it) } ?: false,
                        ads = episodeAds,
                        adsMarked = settings.detectAds,
                        clips = episodeClips,
                        onOpenTranscript = { nav.navigate("transcript/$id") },
                        onGetTranscript = { vm.getTranscript(id); nav.navigate("transcript/$id") },
                        onPlayClip = { vm.playFrom(it.episodeId, it.startMs) },
                        onShareClip = vm::shareClip,
                        onClipNote = { c, note -> vm.updateClipNote(c, note) },
                        onDeleteClip = vm::deleteClip,
                    )
                }
            }
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        CrashPrompt(onOpen = { crashReport = true })
        if (crashReport) CrashReportDialog(onDismiss = { crashReport = false })
        if (editSwipes) {
            SwipeSettingsDialog(
                right = settings.swipeRight,
                left = settings.swipeLeft,
                playlists = playlists.filter { !it.smart },
                playlistId = settings.swipePlaylistId,
                onSave = { r, l, pid -> vm.setSwipes(r, l, pid); editSwipes = false },
                onDismiss = { editSwipes = false },
            )
        }
        addToPlaylist?.let { ids ->
            AddToPlaylistDialog(
                playlists = playlists,
                count = ids.size,
                onPick = { pid -> vm.addToPlaylist(pid, ids); addToPlaylist = null },
                onNew = { name -> vm.newPlaylistWith(name, ids); addToPlaylist = null },
                onDismiss = { addToPlaylist = null },
            )
        }
    }
    }
}

/** While the audiobooks are on screen, the PC's news about them comes every 20 seconds. */
@Composable
private fun BooksFresh(vm: MainViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.refreshBooks()
                delay(20_000)
            }
        }
    }
}

/** The same for the music. */
@Composable
private fun MusicFresh(vm: MainViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.music.refresh()
                delay(20_000)
            }
        }
    }
}

@Composable
private fun Player(
    vm: MainViewModel,
    player: app.podcastplayer.playback.PlayerUiState,
    settings: app.podcastplayer.data.AppSettings,
    onClose: (() -> Unit)?,
    nav: (String) -> Unit,
    onAddToPlaylist: (List<Long>) -> Unit,
) {
    val bookId = player.bookId
    if (bookId != null) {
        val books by vm.books.data.collectAsStateWithLifecycle()
        BookPlayerScreen(
            b = books.book(bookId),
            state = player,
            cover = remember(bookId, books.covers) { vm.books.coverUrl(bookId) },
            skipBackSeconds = settings.skipBackSeconds,
            skipForwardSeconds = settings.skipForwardSeconds,
            onClose = onClose,
            onOpenBook = { nav("book/$bookId") },
            onPlayPause = vm.player::togglePlayPause,
            onSkipBack = vm.player::skipBack,
            onSkipForward = vm.player::skipForward,
            onSeek = vm.player::seekTo,
            onSpeed = vm.player::setSpeed,
            onSleep = vm.player::sleep,
            onBookmark = { vm.player.clipLast() },
            onPutAway = vm.player::closeBook,
        )
        return
    }
    if (player.songId != null) {
        val music by vm.music.music.data.collectAsStateWithLifecycle()
        val nextId = player.nextEpisodeId
        val next by remember(nextId) { vm.episode(nextId ?: -1L) }.collectAsStateWithLifecycle(null)
        val song = player.songId
        val words by androidx.compose.runtime.produceState<Pair<String?, app.podcastplayer.core.music.Lyrics?>?>(null, song, music.lyrics[song]) {
            value = song to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { song?.let(vm.music.music::lyrics) }
        }
        SongPlayerScreen(
            lyrics = words?.takeIf { it.first == song }?.second, lyricsLoading = words?.first != song, d = music, state = player, cover = remember(music.pictures) { { vm.music.music.coverUrl(it) } }, next = next.takeIf { nextId != null }, onClose = onClose,
            onPlayPause = vm.player::togglePlayPause, onNext = vm.player::nextSong, onPrevious = vm.player::previousSong, onSeek = vm.player::seekTo, onSleep = vm.player::sleep,
            onGoToPodcast = vm.player::nextEpisode, onPutAway = vm.player::closeMusic, onSongAt = vm.player::songAt, onBetween = { nav("music/between") }, act = vm.music,
        )
        return
    }
    val id = player.episodeId ?: -1L
    val ads by remember(id) { vm.ads(id) }.collectAsStateWithLifecycle(emptyList())
    val lines by remember(id) { vm.transcriptLines(id) }.collectAsStateWithLifecycle(emptyList())
    val transcript by remember(id) { vm.transcript(id) }.collectAsStateWithLifecycle(null)
    val item by remember(id) { vm.episode(id) }.collectAsStateWithLifecycle(null)
    val insight by remember(id) { vm.insight(id) }.collectAsStateWithLifecycle(null)
    val ai by vm.aiAvailability.collectAsStateWithLifecycle()
    val work by vm.insightWork.collectAsStateWithLifecycle()
    val clipStart by vm.clipStart.collectAsStateWithLifecycle()
    val models = remember(lines) { lines.map { it.toModel() } }
    val currentLine = Transcripts.indexAt(models, player.positionMs).takeIf { it >= 0 }?.let { models[it].text }
    val episode = item?.episode
    var feedChapters by remember(id) { mutableStateOf<List<app.podcastplayer.core.feed.Chapter>>(emptyList()) }
    LaunchedEffect(episode?.id) { feedChapters = episode?.let { vm.chapters(it) } ?: emptyList() }
    LaunchedEffect(Unit) { vm.checkAi() }
    val podcastOfEpisode by remember(episode?.podcastId) { vm.podcast(episode?.podcastId ?: 0) }.collectAsStateWithLifecycle(null)
    val soundWork by vm.soundWork.collectAsStateWithLifecycle()
    // A downloaded episode's sound is measured by itself when it's missing (streamed at first,
    // downloaded later, a measurement cut short when the app closed, or no voice model at the time).
    val downloadedNow = episode?.downloadState == app.podcastplayer.data.DownloadState.DONE
    LaunchedEffect(id, downloadedNow) {
        if (downloadedNow) vm.measureSound(id)
    }
    val adModels = remember(ads) { ads.map { app.podcastplayer.core.ads.AdSegment(it.startMs, it.endMs, it.source, it.confidence) } }
    val heard = androidx.compose.runtime.key(id) { rememberEpisodeVoices(vm, id, transcript, lines, adModels) }
    val sound = heard.sound
    val voices = heard.named?.summary
    val adReasons = remember(sound, adModels, voices) { app.podcastplayer.core.audio.Voices.adReasons(sound, adModels, voices) }
    var naming by remember(id) { mutableStateOf<Int?>(null) }
    val pager = rememberPagerState { PLAYER_PAGES.size }
    val scope = rememberCoroutineScope()
    val toPage: (Int) -> Unit = { p -> scope.launch { pager.animateScrollToPage(p) } }

    if (player.episodeId == null) {
        PlayerScreen(
            state = player, adSkipSeconds = 0, skipBackSeconds = 0, skipForwardSeconds = 0, onClose = onClose,
            onPlayPause = {}, onSkipBack = {}, onSkipForward = {}, onSkipAd = {}, onNextEpisode = {}, onSeek = {},
            onSpeed = {}, onSaveSpeedForPodcast = {}, onSleep = {}, onOpenEpisode = {},
        )
        return
    }
    PlayerPages(pager) { page ->
        when (page) {
            0 -> PlayerScreen(
                state = player,
                adSkipSeconds = settings.adSkipSeconds,
                skipBackSeconds = settings.skipBackSeconds,
                skipForwardSeconds = settings.skipForwardSeconds,
                onClose = onClose,
                onPlayPause = vm.player::togglePlayPause,
                onSkipBack = vm.player::skipBack,
                onSkipForward = vm.player::skipForward,
                onSkipAd = vm.player::skipAd,
                onNextEpisode = vm.player::nextEpisode,
                onSeek = vm.player::seekTo,
                onSpeed = vm.player::setSpeed,
                onSaveSpeedForPodcast = { s -> player.episodeId?.let { vm.savePodcastSpeed(it, s) } },
                onSleep = vm.player::sleep,
                onOpenEpisode = { nav("episode/$it") },
                ads = ads,
                currentLine = currentLine,
                clipStartMs = clipStart?.takeIf { it.first == id }?.second,
                onUndoAdSkip = vm.player::undoAdSkip,
                onOpenTranscript = { toPage(1) },
                onToggleClip = vm::toggleClip,
                onClipLast = vm::clipLast,
                onCancelClip = vm::cancelClip,
                effects = settings.effects,
                onEffects = { e -> vm.updateSettings { it.copy(effects = e) } },
                shelf = settings.playerShelf,
                onShelf = { b -> vm.updateSettings { it.copy(playerShelf = b) } },
                stars = episode?.stars ?: 0,
                onStars = { vm.setStars(id, it) },
                onMarkPlayed = { vm.markPlayedAndNext(id) },
                onAddToPlaylist = { onAddToPlaylist(listOf(id)) },
                onShare = { vm.shareEpisode(id) },
                autoSkipAds = settings.skipAdsEverywhere || podcastOfEpisode?.autoSkipAds == true,
                onAutoSkipAds = { on -> vm.setAutoSkipAds(on, episode?.podcastId) },
                sound = sound,
                voices = voices,
            )
            1 -> TranscriptScreen(
                item = item,
                transcript = transcript,
                lines = lines,
                ads = ads,
                positionMs = player.positionMs,
                hasFeedTranscript = episode?.let { vm.hasFeedTranscript(it) } ?: false,
                startAtMs = null,
                onBack = null,
                onPlayFrom = { vm.playFrom(id, it) },
                onGetTranscript = { vm.getTranscript(id) },
                onTranscribeOnDevice = { vm.transcribeOnDevice(id) },
                onDelete = { vm.deleteTranscript(id) },
                onSaveClip = { start, end, text -> vm.saveClip(id, start, end, text) },
                people = heard.people,
                onNameVoice = { naming = it },
                redoing = redoing(id),
            )
            2 -> ChaptersPage(
                feedChapters = feedChapters,
                insight = insight,
                transcript = transcript,
                positionMs = player.positionMs,
                ai = ai,
                work = work,
                episodeId = id,
                onPlayAt = { vm.playFrom(id, it, PlaybackEventType.SEEK) },
                onMake = { vm.makeInsights(id) },
                onDelete = { vm.deleteInsights(id) },
                onOpenTranscript = { toPage(1) },
            )
            3 -> app.podcastplayer.ui.components.SoundPage(
                profile = sound,
                named = heard.named,
                onNameVoice = { naming = it },
                reasons = adReasons,
                ads = adModels,
                positionMs = player.positionMs,
                durationMs = player.durationMs,
                downloaded = episode?.downloadState == app.podcastplayer.data.DownloadState.DONE,
                measuring = soundWork?.takeIf { it.episodeId == id }?.fraction,
                onSeek = vm.player::seekTo,
                onMeasure = { vm.measureSound(id) },
                voicesSorted = heard.sorted,
                onSortVoices = { vm.measureSound(id, anyNetwork = true) },
            )
            else -> NotesPage(episode, podcastOfEpisode?.link) { vm.playFrom(id, it, PlaybackEventType.SEEK) }
        }
    }
    NameVoice(vm, id, heard.named, naming, downloadedNow) { naming = null }
}

/** How far the phone is with a new transcript for an episode that has one already; null when it isn't making one. */
@Composable
private fun redoing(id: Long): Float? {
    val live by app.podcastplayer.transcribe.Transcription.live.collectAsStateWithLifecycle()
    return live?.takeIf { it.episodeId == id && it.redo }?.progress
}

/** An episode's sound, its voices with their names, and its transcript laid out by person. */
private class HeardEpisode(
    val sound: app.podcastplayer.core.audio.SoundProfile?,
    val named: app.podcastplayer.core.audio.NamedVoices?,
    /** The voices were told apart by the speaker recognition model, not guessed from their tone. */
    val sorted: Boolean,
    val people: app.podcastplayer.core.audio.PeopleTranscript?,
)

@Composable
private fun rememberEpisodeVoices(
    vm: MainViewModel,
    id: Long,
    transcript: app.podcastplayer.data.TranscriptEntity?,
    lines: List<app.podcastplayer.data.TranscriptSegmentEntity>,
    ads: List<app.podcastplayer.core.ads.AdSegment>,
): HeardEpisode {
    val sound by remember(id) { vm.sound(id) }.collectAsStateWithLifecycle(null)
    val prints by remember(id) { vm.voicePrints(id) }.collectAsStateWithLifecycle(null)
    val version by vm.voiceNamesVersion.collectAsStateWithLifecycle()
    val timesMatch = app.podcastplayer.core.transcript.TranscriptSource.matchesFile(transcript?.source)
    // Grouping voices takes a moment on a long episode: do it off the main thread.
    val summary by androidx.compose.runtime.produceState<app.podcastplayer.core.audio.VoiceSummary?>(null, id, sound, prints, ads, lines) {
        val p = sound
        val v = prints
        value = if (p == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.podcastplayer.core.audio.Voices.summarise(p, ads, lines.filter { it.startMs >= 0 }.map { it.startMs to it.endMs }, v)
        }
    }
    val named by androidx.compose.runtime.produceState<app.podcastplayer.core.audio.NamedVoices?>(null, id, summary, lines, timesMatch, version) {
        value = summary?.let { vm.nameVoices(id, it, if (timesMatch) lines else emptyList(), ads) }
    }
    val people by androidx.compose.runtime.produceState<app.podcastplayer.core.audio.PeopleTranscript?>(null, lines, named, timesMatch) {
        val n = named
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.podcastplayer.core.audio.PeopleTranscript.of(lines.map { it.toModel() }, n, timesMatch)
        }
    }
    return HeardEpisode(sound, named, prints != null, people)
}

/** The sheet for naming a voice, while [voice] is set. */
@Composable
private fun NameVoice(vm: MainViewModel, id: Long, named: app.podcastplayer.core.audio.NamedVoices?, voice: Int?, downloaded: Boolean, onDone: () -> Unit) {
    if (voice == null || named == null || !named.canName(voice)) return
    val sample = named.sample(voice)
    fun close() { vm.stopSample(); onDone() }
    app.podcastplayer.ui.components.VoiceNameSheet(
        voices = named,
        voice = voice,
        onHear = if (downloaded && sample != null) ({ vm.hearSample(id, sample) }) else null,
        onName = { name, remember -> vm.chooseVoiceName(id, named, voice, name, remember); close() },
        onDismiss = ::close,
    )
}

/** Lets the rows in [content] say what their episodes are about, unless that's switched off. */
@Composable
private fun WithAbout(vm: MainViewModel, settings: AppSettings, ids: List<Long>?, content: @Composable () -> Unit) {
    val about by vm.about.collectAsStateWithLifecycle()
    LaunchedEffect(ids, settings.showAbout) { if (settings.showAbout && ids != null) vm.readAbout(ids) }
    CompositionLocalProvider(LocalEpisodeAbout provides if (settings.showAbout) about else emptyMap(), content = content)
}
