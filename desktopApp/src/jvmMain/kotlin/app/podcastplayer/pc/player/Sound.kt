package app.podcastplayer.pc.player

import app.podcastplayer.core.audio.SoundAnalyzer
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Each offline episode's sound (loudness, tone and voices per second), measured on this PC with
 * ffmpeg from the episode's own file and kept beside the helper's other files.
 */
object Sound {
    private val _profiles = MutableStateFlow<Map<String, SoundProfile>>(emptyMap())
    val profiles: StateFlow<Map<String, SoundProfile>> = _profiles

    /** The episode being measured and how far along (0..1). */
    private val _measuring = MutableStateFlow<Pair<String, Float>?>(null)
    val measuring: StateFlow<Pair<String, Float>?> = _measuring

    private fun file(key: String) = File(File(AppFiles.dir, "sound").apply { mkdirs() }, "$key.bin")

    /** A saved profile, loading it into [profiles] the first time. Call off the UI thread. */
    fun load(key: String): SoundProfile? =
        _profiles.value[key] ?: file(key).takeIf { it.exists() }
            ?.let { runCatching { SoundProfile.decode(it.readBytes()) }.getOrNull() }
            ?.also { p -> _profiles.update { it + (key to p) } }

    /** Measures the episode's offline file, if there is one and it isn't measured yet. Blocking; one at a time. */
    @Synchronized
    fun measure(key: String): SoundProfile? {
        load(key)?.let { return it }
        val audio = Offline.file(key) ?: return null
        val durationMs = runCatching { Ffmpeg.durationMs(audio) }.getOrNull() ?: 0L
        val analyzer = SoundAnalyzer(16_000)
        _measuring.value = key to 0f
        try {
            val p = ProcessBuilder(
                Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "error", "-i", audio.absolutePath,
                "-ac", "1", "-ar", "16000", "-f", "f32le", "-",
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val buf = ByteArray(16_000 * 4 * 5)
            var samples = 0L
            p.inputStream.use { input ->
                var filled = 0
                while (true) {
                    val n = input.read(buf, filled, buf.size - filled)
                    if (n < 0) break
                    filled += n
                    if (filled < buf.size) continue
                    samples += feed(analyzer, buf, filled, samples)
                    filled = 0
                    if (durationMs > 0) _measuring.value = key to (samples * 1000f / 16_000 / durationMs).coerceIn(0f, 0.99f)
                }
                if (filled >= 4) samples += feed(analyzer, buf, filled - filled % 4, samples)
            }
            if (p.waitFor() != 0 && samples == 0L) throw IOException("ffmpeg couldn't read the audio")
            val profile = analyzer.result()
            if (profile.seconds == 0) return null
            AppFiles.writeAtomicBytes(file(key), profile.encode())
            _profiles.update { it + (key to profile) }
            return profile
        } finally {
            _measuring.value = null
        }
    }

    private fun feed(analyzer: SoundAnalyzer, bytes: ByteArray, len: Int, at: Long): Long {
        val fb = ByteBuffer.wrap(bytes, 0, len).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val chunk = FloatArray(fb.remaining()).also { fb.get(it) }
        analyzer.add(chunk, at * 1000 / 16_000)
        return chunk.size.toLong()
    }
}
