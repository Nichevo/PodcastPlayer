package app.podcastplayer.pc.player

import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.sync.SyncWords
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import app.podcastplayer.pc.HelperConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.concurrent.thread

data class SyncStatus(val lastAt: Long = 0, val phoneWrittenAt: Long = 0, val error: String? = null, /** Talking to Dropbox now. */ val busy: Boolean = false, /** Because you clicked. */ val asked: Boolean = false)

/**
 * Syncs with the phone every minute, and a few seconds after a pause or an Up Next change. For a while after
 * such a change it looks every few seconds whether the phone has it.
 */
class SyncLoop(
    private val lib: Library,
    private val config: () -> HelperConfig,
    private val playing: () -> String?,
    private val stats: StatsData,
    /** The audiobooks' own exchange with the phone. */
    private val books: (Dropbox) -> Unit = {},
    /** Stars and clips. */
    private val marks: (Dropbox) -> Unit = {},
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun soon() { wake.trySend(Unit) }

    /** You clicked. */
    fun now() { _status.update { it.copy(asked = true) }; soon() }

    /** The version of the phone's file that was read last. */
    private var phoneVersion: String? = null

    /** A minute's rest, or until there's something to do. */
    private suspend fun rest(dropbox: Dropbox?) {
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) {
            if (withTimeoutOrNull(LOOK_MS) { wake.receive() } != null) return
            val d = lib.data.value
            val watching = SyncWords.waiting(d.upNext, d.upNextUpdatedAt, d.phone) != null && System.currentTimeMillis() - d.upNextUpdatedAt < WATCH_MS
            if (dropbox != null && watching && runCatching { withContext(Dispatchers.IO) { dropbox.version(SyncFiles.PHONE) } }.getOrNull().let { it != null && it != phoneVersion }) return
        }
    }

    /** Fetches the phone's shared Up Next transcripts into AppFiles/phone-transcripts. They stay after the episode was heard, for searching. */
    private fun phoneTranscripts(dropbox: Dropbox) {
        val remote = dropbox.list(SyncFiles.TRANSCRIPTS).mapNotNull { e -> PcFiles.keyOf(e.path)?.let { it to e.size } }.toMap()
        val dir = AppFiles.phoneTranscripts
        var changed = false
        for ((key, size) in remote) {
            val f = File(dir, "$key.json")
            if (f.exists() && f.length() == size) continue
            dropbox.readText(SyncFiles.transcript(key))?.let { AppFiles.writeAtomic(f, it); changed = true }
        }
        if (changed) Net.resultArrived()
    }

    private val turn = Any()

    /** Takes the phone's news and gives it the PC's, one at a time. */
    private fun exchange(c: HelperConfig): Dropbox {
        val dropbox = Dropbox(c.dropboxAppKey, c.dropboxRefreshToken)
        synchronized(turn) {
            val version = dropbox.version(SyncFiles.PHONE)
            lib.sync(dropbox, playing())
            phoneVersion = version
        }
        return dropbox
    }

    /** One more exchange before the app closes, so the phone knows where you got to. Given up after [ms]. */
    fun last(ms: Long) {
        val c = config()
        if (c.dropboxConnected) thread(isDaemon = true, name = "last-sync") { runCatching { val d = exchange(c); runCatching { marks(d) }; books(d) } }.join(ms)
    }

    fun start(scope: CoroutineScope) = scope.launch {
        while (isActive) {
            val c = config()
            var reached: Dropbox? = null
            if (c.dropboxConnected) {
                _status.value = _status.value.copy(busy = true)
                try {
                    val dropbox = exchange(c)
                    reached = dropbox
                    _status.value = SyncStatus(System.currentTimeMillis(), lib.data.value.phone?.writtenAt ?: 0, busy = true)
                    runCatching { marks(dropbox) }
                    stats.sync(dropbox)
                    runCatching { phoneTranscripts(dropbox) }
                    runCatching { VoiceNames.sync(dropbox) }
                    runCatching { PhoneSpace.sync(dropbox) }
                    runCatching { Spoken.sync(dropbox) }
                    books(dropbox)
                    _status.value = _status.value.copy(busy = false)
                } catch (e: Exception) {
                    _status.value = _status.value.copy(error = problem(e), busy = false, asked = false)
                }
            }
            rest(reached)
            // Let a burst of changes settle before writing.
            delay(3_000)
        }
    }

    companion object {
        private const val LOOK_MS = 10_000L
        /** How long it keeps looking whether the phone has a change; after that once a minute will do. */
        private const val WATCH_MS = 10 * 60_000L

        /** In words, where it's only the connection. */
        fun problem(e: Exception): String =
            if (e is java.net.http.HttpTimeoutException || generateSequence<Throwable>(e) { it.cause }.any { it is java.net.SocketException || it is java.nio.channels.UnresolvedAddressException || it is java.net.UnknownHostException }) "${SyncWords.NO_DROPBOX} Click to try again."
            else e.message ?: e.javaClass.simpleName

        /** All of [parts], also when one of them goes wrong: a book that can't be read is no reason for the music to stay behind. */
        fun each(dropbox: Dropbox, vararg parts: (Dropbox) -> Unit) {
            parts.mapNotNull { runCatching { it(dropbox) }.exceptionOrNull() }.firstOrNull()?.let { throw it }
        }
    }
}
