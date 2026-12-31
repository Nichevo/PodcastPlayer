package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncPodcast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

data class NewState(
    val episodes: List<SyncEpisode> = emptyList(),
    val checkedAt: Long = 0,
    val checking: Boolean = false,
    /** Shows whose feed couldn't be read last time. */
    val failed: Int = 0,
    /** Every show's newest episodes, however old, by feed (the Podcasts page). */
    val shows: Map<String, List<SyncEpisode>> = emptyMap(),
    /** The feeds behind [failed]. */
    val notLoaded: Set<String> = emptySet(),
)

/**
 * The New page: recent episodes from the shows the phone subscribes to, read straight from
 * their feeds every three hours (or when asked), a few feeds at a time.
 */
class NewEpisodes(private val lib: Library) {
    private val _state = MutableStateFlow(NewState())
    val state: StateFlow<NewState> = _state
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var asked = false

    /** Each show's newest episodes as last read: a feed that doesn't load this time keeps the ones it had. */
    private val byShow = HashMap<String, List<SyncEpisode>>()
    private val notLoaded = HashSet<String>()
    private var readAt = 0L

    fun refresh() { asked = true; wake.trySend(Unit) }

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        // Shows added or removed, and another "look back" in Settings, show on the page at once.
        launch { lib.data.map { d -> d.podcasts.map { it.feedUrl }.toSet() }.distinctUntilChanged().collect { wake.trySend(Unit) } }
        launch { Prefs.flow.map { it.newDays }.distinctUntilChanged().collect { wake.trySend(Unit) } }
        while (isActive) {
            val shows = lib.data.value.podcasts
            val all = asked || System.currentTimeMillis() - readAt >= REFRESH_MS
            if (shows.isNotEmpty()) {
                asked = false
                if (all) readAt = System.currentTimeMillis()
                // In parts, so that with many shows the first ones are on the page within seconds.
                (if (all) shows else shows.filter { it.feedUrl !in byShow && it.feedUrl !in notLoaded }).chunked(PART).forEach { read(it); show(shows, checking = true) }
                show(shows)
            }
            withTimeoutOrNull((readAt + REFRESH_MS - System.currentTimeMillis()).coerceAtLeast(30_000)) { wake.receive() }
        }
    }

    private suspend fun read(shows: List<SyncPodcast>) {
        _state.update { it.copy(checking = true) }
        val gate = Semaphore(PARALLEL)
        val found = coroutineScope {
            shows.map { p -> async { p.feedUrl to gate.withPermit { runCatching { newest(p) }.getOrNull() } } }.awaitAll()
        }
        for ((feed, episodes) in found) {
            if (episodes == null) notLoaded += feed else { byShow[feed] = episodes; notLoaded -= feed }
        }
    }

    private fun newest(p: SyncPodcast): List<SyncEpisode> =
        Net.feed(p.feedUrl, keep = false).episodes.also { runCatching { Abouts.learn(p.feedUrl, it, PER_SHOW, lib.data.value.upNext.toSet()) } }
            .filter { it.audioUrl.isNotBlank() }
            .sortedByDescending { it.publishedAtMillis ?: 0 }
            .take(PER_SHOW)
            .map { lib.fromFeed(p, it) }

    private fun show(shows: List<SyncPodcast>, checking: Boolean = false) {
        val since = System.currentTimeMillis() - Prefs.value.newDays * 24 * 60 * 60_000L
        val feeds = shows.map { it.feedUrl }.toSet()
        byShow.keys.retainAll(feeds)
        notLoaded.retainAll(feeds)
        _state.value = NewState(
            episodes = byShow.values.flatten().filter { it.publishedAt >= since }.distinctBy { it.key }.sortedByDescending { it.publishedAt },
            checkedAt = readAt,
            checking = checking,
            failed = notLoaded.size,
            shows = HashMap(byShow),
            notLoaded = notLoaded.toSet(),
        )
    }

    companion object {
        private const val REFRESH_MS = 3 * 60 * 60_000L
        private const val PER_SHOW = 8
        private const val PARALLEL = 4
        private const val PART = 16
    }
}
