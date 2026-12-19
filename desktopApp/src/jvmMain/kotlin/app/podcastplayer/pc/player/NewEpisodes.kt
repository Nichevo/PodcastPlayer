package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncEpisode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

data class NewState(
    val episodes: List<SyncEpisode> = emptyList(),
    val checkedAt: Long = 0,
    val checking: Boolean = false,
    /** Shows whose feed couldn't be read last time. */
    val failed: Int = 0,
)

/**
 * The New page: recent episodes from the shows the phone subscribes to, read straight from
 * their feeds every three hours (or when asked), a few feeds at a time.
 */
class NewEpisodes(private val lib: Library) {
    private val _state = MutableStateFlow(NewState())
    val state: StateFlow<NewState> = _state
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun refresh() { wake.trySend(Unit) }

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        // Wait for the phone's subscriptions on a first run.
        while (isActive && lib.data.value.podcasts.isEmpty()) withTimeoutOrNull(30_000) { wake.receive() }
        while (isActive) {
            check()
            withTimeoutOrNull(REFRESH_MS) { wake.receive() }
        }
    }

    private suspend fun check() {
        val podcasts = lib.data.value.podcasts
        if (podcasts.isEmpty()) return
        _state.value = _state.value.copy(checking = true)
        val since = System.currentTimeMillis() - WINDOW_MS
        val gate = Semaphore(PARALLEL)
        val failed = AtomicInteger()
        val found = coroutineScope {
            podcasts.map { p ->
                async {
                    gate.withPermit {
                        runCatching { Net.feed(p.feedUrl, keep = false) }.onFailure { failed.incrementAndGet() }.getOrNull()
                            ?.episodes.orEmpty()
                            .filter { (it.publishedAtMillis ?: 0) >= since && it.audioUrl.isNotBlank() }
                            .sortedByDescending { it.publishedAtMillis ?: 0 }
                            .take(PER_SHOW)
                            .map { lib.fromFeed(p, it) }
                    }
                }
            }.awaitAll()
        }
        _state.value = NewState(
            episodes = found.flatten().distinctBy { it.key }.sortedByDescending { it.publishedAt },
            checkedAt = System.currentTimeMillis(),
            failed = failed.get(),
        )
    }

    companion object {
        private const val REFRESH_MS = 3 * 60 * 60_000L
        private const val WINDOW_MS = 14 * 24 * 60 * 60_000L
        private const val PER_SHOW = 5
        private const val PARALLEL = 4
    }
}
