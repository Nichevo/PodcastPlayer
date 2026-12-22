package app.podcastplayer.pc.player

import app.podcastplayer.core.audio.OnnxVoiceEmbedder
import app.podcastplayer.core.audio.SoundAnalyzer
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.audio.VoiceModel
import app.podcastplayer.core.audio.VoiceModelFile
import app.podcastplayer.core.audio.VoicePrintMaker
import app.podcastplayer.core.audio.VoicePrints
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Each offline episode's sound (loudness, tone and voices per second), measured on this PC with
 * ffmpeg from the episode's own file and kept beside the helper's other files, and its [VoicePrints]
 * for telling the speakers apart. The voice model (29 MB) is downloaded the first time.
 */
object Sound {
    private val _profiles = MutableStateFlow<Map<String, SoundProfile>>(emptyMap())
    val profiles: StateFlow<Map<String, SoundProfile>> = _profiles

    /** Voiceprints of the last few episodes shown (one playing, one open beside it); the rest stay on disk. */
    private val _prints = MutableStateFlow<Map<String, VoicePrints>>(emptyMap())
    val prints: StateFlow<Map<String, VoicePrints>> = _prints
    private val shown = ArrayDeque<String>()

    private fun show(key: String, v: VoicePrints) = synchronized(shown) {
        if (key in shown) _prints.update { m -> (m + (key to v)).filterKeys { it in shown } }
    }

    /** The episode being measured and how far along (0..1). */
    private val _measuring = MutableStateFlow<Pair<String, Float>?>(null)
    val measuring: StateFlow<Pair<String, Float>?> = _measuring

    private fun file(key: String) = File(File(AppFiles.dir, "sound").apply { mkdirs() }, "$key.bin")

    private fun printsFile(key: String) = File(File(AppFiles.dir, "sound").apply { mkdirs() }, "$key.voices")

    /** Loads saved voiceprints for the episode on show. Call off the UI thread. */
    fun loadPrints(key: String) {
        synchronized(shown) {
            shown.remove(key)
            shown.addLast(key)
            while (shown.size > 3) shown.removeFirst()
        }
        if (key in _prints.value) return
        printsFile(key).takeIf { it.exists() }
            ?.let { runCatching { VoicePrints.decode(it.readBytes()) }.getOrNull() }
            ?.let { show(key, it) }
    }

    private fun log(line: String) {
        runCatching { AppFiles.logFile.appendText("${java.time.Instant.now()} $line\n") }
    }

    private fun voiceEmbedder(): OnnxVoiceEmbedder? = try {
        val model = VoiceModelFile.of(AppFiles.models).takeIf { it.exists() }
            ?: URI(VoiceModel.URL).toURL().openConnection().run {
                connectTimeout = 15_000
                readTimeout = 30_000
                getInputStream().use { VoiceModelFile.save(it, AppFiles.models) }
            }
        OnnxVoiceEmbedder(model, threads = 4)
    } catch (e: Throwable) { // Exception, or the runtime's native library not loading
        log("No voice model, voices are a rough guess: $e")
        null
    }

    /** A saved profile, loading it into [profiles] the first time. Call off the UI thread. */
    fun load(key: String): SoundProfile? =
        _profiles.value[key] ?: file(key).takeIf { it.exists() }
            ?.let { runCatching { SoundProfile.decode(it.readBytes()) }.getOrNull() }
            ?.also { p -> _profiles.update { it + (key to p) } }

    /** Measures the episode's offline file, if there is one and it isn't measured yet. Blocking; one at a time. */
    @Synchronized
    fun measure(key: String): SoundProfile? {
        val before = load(key)
        if (before != null && printsFile(key).exists()) return before
        val audio = Offline.file(key) ?: return before
        val embedder = voiceEmbedder()
        // Measured before, and still no voice model: nothing more to do for now.
        if (before != null && embedder == null) return before
        var voices = embedder?.let { VoicePrintMaker(it) }
        fun hear(chunk: FloatArray, atMs: Long) {
            // Trouble with the voices mustn't cost the rest of the measurement.
            try {
                voices?.add(chunk, atMs)
            } catch (e: Exception) {
                log("Couldn't tell voices apart: $e")
                voices = null
            }
        }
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
                    samples += feed(analyzer, buf, filled, samples, ::hear)
                    filled = 0
                    if (durationMs > 0) _measuring.value = key to (samples * 1000f / 16_000 / durationMs).coerceIn(0f, 0.99f)
                }
                if (filled >= 4) samples += feed(analyzer, buf, filled - filled % 4, samples, ::hear)
            }
            if (p.waitFor() != 0 && samples == 0L) throw IOException("ffmpeg couldn't read the audio")
            val profile = analyzer.result()
            if (profile.seconds == 0) return null
            AppFiles.writeAtomicBytes(file(key), profile.encode())
            voices?.result()?.let {
                AppFiles.writeAtomicBytes(printsFile(key), it.encode())
                show(key, it)
            }
            _profiles.update { it + (key to profile) }
            return profile
        } finally {
            _measuring.value = null
            embedder?.close()
        }
    }

    private fun feed(analyzer: SoundAnalyzer, bytes: ByteArray, len: Int, at: Long, hear: (FloatArray, Long) -> Unit): Long {
        val fb = ByteBuffer.wrap(bytes, 0, len).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val chunk = FloatArray(fb.remaining()).also { fb.get(it) }
        analyzer.add(chunk, at * 1000 / 16_000)
        hear(chunk, at * 1000 / 16_000)
        return chunk.size.toLong()
    }
}
