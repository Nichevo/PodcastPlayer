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
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.podcastplayer.ui.components.MiniPlayer
import app.podcastplayer.ui.screens.AddScreen
import app.podcastplayer.ui.screens.EpisodeScreen
import app.podcastplayer.ui.screens.PlayerScreen
import app.podcastplayer.ui.screens.PodcastScreen
import app.podcastplayer.ui.screens.PodcastSettingsDialog
import app.podcastplayer.ui.screens.PodcastsScreen
import app.podcastplayer.ui.screens.SettingsScreen
import app.podcastplayer.ui.screens.UpNextScreen

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("upnext", "Up Next", Icons.AutoMirrored.Filled.QueueMusic),
    Tab("podcasts", "Podcasts", Icons.Filled.Podcasts),
    Tab("add", "Add", Icons.Filled.Add),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

@Composable
fun AppRoot(sharedText: String?, onSharedTextConsumed: () -> Unit, vm: MainViewModel = viewModel()) {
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

    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (route != "player") {
                Column {
                    if (!(wide && route == "upnext")) {
                        MiniPlayer(
                            state = player,
                            onOpen = { nav.navigate("player") { launchSingleTop = true } },
                            onPlayPause = vm.player::togglePlayPause,
                            onSkipBack = vm.player::skipBack,
                        )
                    }
                    NavigationBar {
                        tabs.forEach { t ->
                            NavigationBarItem(
                                selected = route == t.route,
                                onClick = {
                                    nav.navigate(t.route) {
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
                    val upNext = @Composable {
                        UpNextScreen(
                            queue = queue,
                            player = player,
                            onPlay = vm::play,
                            onOpenEpisode = { nav.navigate("episode/$it") },
                            onRemove = { vm.removeFromUpNext(it) },
                            onReorder = { vm.reorderUpNext(it) },
                            onGetNow = { vm.download(listOf(it), getNow = true) },
                        )
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { upNext() }
                            VerticalDivider()
                            Surface(Modifier.weight(1f).fillMaxHeight()) { Player(vm, player, settings, onClose = null, nav = { nav.navigate(it) }) }
                        }
                    } else {
                        upNext()
                    }
                }
                composable("podcasts") {
                    PodcastsScreen(podcasts, onOpen = { nav.navigate("podcast/$it") }, onRefresh = vm::refreshAll)
                }
                composable("add") {
                    AddScreen(
                        initialText = addText,
                        results = results,
                        subscribedUrls = podcasts.map { it.podcast.feedUrl }.toSet(),
                        busy = busy,
                        onSubmit = { text -> vm.submitAddInput(text) { id -> nav.navigate("podcast/$id") } },
                        onSubscribe = { url -> vm.subscribe(url) { id -> nav.navigate("podcast/$id") } },
                        onImportOpml = vm::importOpml,
                    )
                }
                composable("settings") {
                    SettingsScreen(
                        settings = settings,
                        downloadedBytes = downloadedBytes,
                        podcasts = podcasts,
                        eventCount = eventCount,
                        onUpdate = { vm.updateSettings(it) },
                        onCleanUp = vm::cleanUpStorage,
                        onExportOpml = vm::exportOpml,
                    )
                }
                composable("player") {
                    Player(vm, player, settings, onClose = { nav.popBackStack() }, nav = { nav.navigate(it) })
                }
                composable("podcast/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val podcast by vm.podcast(id).collectAsStateWithLifecycle(null)
                    val episodes by vm.episodes(id).collectAsStateWithLifecycle(emptyList())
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
                    )
                    val p = podcast
                    if (showSettings && p != null) {
                        PodcastSettingsDialog(
                            podcast = p,
                            global = settings,
                            onSave = { vm.updatePodcast(it); showSettings = false },
                            onUnsubscribe = { vm.unsubscribe(p.id); showSettings = false; nav.popBackStack() },
                            onDismiss = { showSettings = false },
                        )
                    }
                }
                composable("episode/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0
                    val item by vm.episode(id).collectAsStateWithLifecycle(null)
                    val e = item?.episode
                    EpisodeScreen(
                        item = item,
                        isCurrent = player.episodeId == id,
                        loadChapters = { e?.let { vm.chapters(it) } ?: emptyList() },
                        persons = e?.let { vm.persons(it) } ?: emptyList(),
                        onBack = { nav.popBackStack() },
                        onOpenPodcast = { nav.navigate("podcast/$it") },
                        onPlay = { vm.play(id) },
                        onPlayNext = { vm.playNext(listOf(id)) },
                        onPlayLast = { vm.playLast(listOf(id)) },
                        onDownload = { getNow -> vm.download(listOf(id), getNow) },
                        onDeleteDownload = { e?.let { vm.deleteDownload(it) } },
                        onFavourite = { vm.setFavourite(id, it) },
                        onSetPlayed = { vm.setPlayed(listOf(id), it) },
                        onSeek = vm.player::seekTo,
                    )
                }
            }
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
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
) {
    PlayerScreen(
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
    )
}
