package app.podcastplayer.transcribe

import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.WhisperModels
import java.io.Closeable
import java.io.File

/** whisper.cpp through JNI (see src/main/cpp). One transcription runs at a time. */
object WhisperNative {
    private val loaded: Boolean by lazy { runCatching { System.loadLibrary("podcastplayer_whisper") }.isSuccess }

    val available: Boolean get() = loaded

    @JvmStatic private external fun nativeInit(modelPath: String): Long
    @JvmStatic private external fun nativeFree(ctx: Long)
    @JvmStatic private external fun nativeRequestAbort(abort: Boolean)
    @JvmStatic private external fun nativeTranscribe(ctx: Long, samples: FloatArray, threads: Int, language: String): ByteArray?
    @JvmStatic private external fun nativeSystemInfo(): String

    fun systemInfo(): String = if (loaded) nativeSystemInfo() else "native library not loaded"

    /** Asks a running transcription to stop as soon as it can. */
    fun abort() { if (loaded) nativeRequestAbort(true) }

    fun open(model: File): Session {
        check(loaded) { "On-device transcription isn't available on this phone" }
        nativeRequestAbort(false)
        val ctx = nativeInit(model.path)
        check(ctx != 0L) { "Couldn't load the transcription model; try downloading it again" }
        return Session(ctx)
    }

    class Session internal constructor(private var ctx: Long) : Closeable {
        /** Transcribes 16 kHz mono samples; times in the result are shifted by [offsetMs]. Null if stopped. */
        fun transcribe(samples: FloatArray, offsetMs: Long, threads: Int, language: String): List<TranscriptSegment>? {
            check(ctx != 0L)
            val bytes = nativeTranscribe(ctx, samples, threads, language) ?: return null
            return WhisperModels.parseOutput(String(bytes, Charsets.UTF_8), offsetMs)
        }

        override fun close() {
            if (ctx != 0L) nativeFree(ctx)
            ctx = 0
        }
    }

    /**
     * Threads to use: one fewer than the cores Android lets this process run on right now, at most 6.
     * Android moves background work onto fewer cores, and whisper's threads spin-wait for each other,
     * so asking for more threads than cores makes it many times slower, not a bit slower.
     */
    fun threads(): Int {
        val n = usableCores()
        return (if (n > 3) n - 1 else n).coerceIn(1, 6)
    }

    /** Cores in this thread's CPU set (from /proc), or all of them if that can't be read. */
    fun usableCores(): Int {
        val all = Runtime.getRuntime().availableProcessors()
        val line = runCatching {
            File("/proc/thread-self/status").useLines { lines -> lines.firstOrNull { it.startsWith("Cpus_allowed_list:") } }
        }.getOrNull() ?: return all
        return parseCpuList(line.substringAfter(':').trim())?.coerceIn(1, all) ?: all
    }

    /** "0-3,6" -> 5. */
    internal fun parseCpuList(list: String): Int? = runCatching {
        list.split(',').filter { it.isNotBlank() }.sumOf { part ->
            val bounds = part.trim().split('-').map { it.trim().toInt() }
            if (bounds.size == 2) bounds[1] - bounds[0] + 1 else 1
        }
    }.getOrNull()?.takeIf { it > 0 }
}
