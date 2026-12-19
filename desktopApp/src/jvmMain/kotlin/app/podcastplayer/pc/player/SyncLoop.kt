package app.podcastplayer.pc.player

import app.podcastplayer.pc.Dropbox
import app.podcastplayer.pc.HelperConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class SyncStatus(val lastAt: Long = 0, val phoneWrittenAt: Long = 0, val error: String? = null)

/** Syncs with the phone every minute, and a few seconds after a pause or an Up Next change. */
class SyncLoop(
    private val lib: Library,
    private val config: () -> HelperConfig,
    private val playing: () -> String?,
    private val stats: StatsData,
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun soon() { wake.trySend(Unit) }

    fun start(scope: CoroutineScope) = scope.launch {
        while (isActive) {
            val c = config()
            if (c.dropboxConnected) {
                try {
                    val dropbox = Dropbox(c.dropboxAppKey, c.dropboxRefreshToken)
                    lib.sync(dropbox, playing())
                    _status.value = SyncStatus(System.currentTimeMillis(), lib.data.value.phone?.writtenAt ?: 0)
                    stats.sync(dropbox)
                } catch (e: Exception) {
                    _status.value = _status.value.copy(error = e.message ?: e.javaClass.simpleName)
                }
            }
            withTimeoutOrNull(60_000) { wake.receive() }
            // Let a burst of changes settle before writing.
            delay(3_000)
        }
    }
}
