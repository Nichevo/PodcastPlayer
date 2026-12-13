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

    /** Leaves headroom for the player and the UI. */
    fun threads(): Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)
}
