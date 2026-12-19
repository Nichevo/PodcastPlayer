package app.podcastplayer.pc.player

import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.sync.ListeningLog
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.TimeZone
import java.util.zip.GZIPInputStream

data class StatsState(
    val stats: ListeningStats? = null,
    val infos: Map<Long, EpisodeInfo> = emptyMap(),
    /** When the phone wrote the history these stats come from. */
    val writtenAt: Long = 0,
    val error: String? = null,
    val loading: Boolean = false,
)

/**
 * The phone's listening history (sync/listening-log.json.gz), turned into the same stats the
 * phone shows. Fetched every half hour by [SyncLoop] and kept on disk for offline use.
 */
class StatsData {
    private val file = File(AppFiles.dir, "listening-log.json.gz")
    private val _state = MutableStateFlow(StatsState())
    val state: StateFlow<StatsState> = _state
    private var fetchedAt = 0L
    @Volatile private var wanted = false

    /** PC time zone, daylight saving included: days and hours are the PC's local ones. */
    private val zone = ZoneOffsets { TimeZone.getDefault().getOffset(it).toLong() }

    /** Asks for a fresh copy at the next sync. */
    fun refreshSoon() { wanted = true }

    /** Called from the sync loop: downloads the log when due, then rebuilds the stats. */
    fun sync(dropbox: Dropbox) {
        val now = System.currentTimeMillis()
        if (_state.value.stats == null && file.exists() && !_state.value.loading) load()
        if (!wanted && now - fetchedAt < REFRESH_MS) return
        wanted = false
        fetchedAt = now
        try {
            dropbox.download(ListeningLog.PATH, file)
            load()
        } catch (e: Exception) {
            if (_state.value.stats == null) _state.value = _state.value.copy(error = noLog(e))
        }
    }

    private fun load() {
        _state.value = _state.value.copy(loading = true)
        try {
            val text = GZIPInputStream(file.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }
            val log = ListeningLog.parse(text) ?: throw IllegalStateException("The history file couldn't be read")
            val infos = log.infos()
            val stats = ListeningStats(log.events, infos, zone, System.currentTimeMillis())
            _state.value = StatsState(stats, infos, log.writtenAt)
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    private fun noLog(e: Exception): String =
        if ((e.message ?: "").contains("not_found") || (e.message ?: "").contains("409"))
            "The phone hasn't shared its listening history yet. It does with the next sync after updating the phone app."
        else "Couldn't get the listening history: ${e.message ?: e.javaClass.simpleName}"

    private companion object {
        const val REFRESH_MS = 30 * 60_000L
    }
}
