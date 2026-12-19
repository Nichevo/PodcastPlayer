package app.podcastplayer.pc

import app.podcastplayer.core.pc.GpuPause
import app.podcastplayer.core.pc.GpuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Watches for Forge's pause file and keeps `gpu-state.json` up to date, as set out in
 * docs/PC-HELPER.md. The file is checked every 2 seconds; the state is written whenever it
 * changes and at least once a minute.
 */
class ForgeGate(private val dir: File = AppFiles.dir) {
    private val pauseFile = File(dir, GpuPause.FILE)
    private val stateFile = File(dir, GpuState.FILE)

    private val _pause = MutableStateFlow<GpuPause?>(null)
    /** The pause file as last read, active or expired; null when there's no file. */
    val pause: StateFlow<GpuPause?> = _pause

    @Volatile private var busySince: Long? = null
    @Volatile private var engine: String? = null
    @Volatile private var model: String? = null
    private var lastWritten: GpuState? = null
    private var lastWrittenAt = 0L

    /** Paused by Forge right now. */
    fun pausedNow(now: Long = System.currentTimeMillis()): GpuPause? = _pause.value?.takeIf { it.active(now) }

    /** Called by the worker around each piece of GPU work. */
    fun busy(engine: String, model: String?) {
        if (busySince == null) busySince = System.currentTimeMillis()
        this.engine = engine
        this.model = model
        writeState()
    }

    fun idle() {
        busySince = null
        engine = null
        writeState()
    }

    /** [onPause] runs when a pause starts or changes, so running work can stop. */
    fun start(scope: CoroutineScope, onPause: (GpuPause) -> Unit) = scope.launch {
        var lastStamp: Pair<Long, Long>? = null
        while (isActive) {
            val now = System.currentTimeMillis()
            val stamp = if (pauseFile.exists()) pauseFile.lastModified() to pauseFile.length() else null
            if (stamp != lastStamp) {
                lastStamp = stamp
                val p = stamp?.let { GpuPause.parse(runCatching { pauseFile.readText() }.getOrNull(), it.first) }
                _pause.value = p
                if (p != null && p.active(now)) onPause(p)
            }
            writeState(onlyIfChanged = now - lastWrittenAt < 60_000)
            delay(2_000)
        }
    }

    @Synchronized
    private fun writeState(onlyIfChanged: Boolean = true) {
        val now = System.currentTimeMillis()
        val s = GpuState.of(AppFiles.appVersion, ProcessHandle.current().pid(), busySince, engine, model, _pause.value, now)
        val prev = lastWritten
        if (onlyIfChanged && prev != null && prev.copy(ts = s.ts) == s) return
        runCatching { AppFiles.writeAtomic(stateFile, s.toJson()) }
        lastWritten = s
        lastWrittenAt = now
    }
}
