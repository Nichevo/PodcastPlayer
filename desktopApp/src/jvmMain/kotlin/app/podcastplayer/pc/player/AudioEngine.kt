package app.podcastplayer.pc.player

import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.sqrt

data class AudioState(
    val source: String? = null,
    val playing: Boolean = false,
    /** Where playback is, in the episode's own time. */
    val positionMs: Long = 0,
    val speed: Float = 1f,
    /** True once the end was reached. */
    val ended: Boolean = false,
    val error: String? = null,
)

/**
 * Plays podcast audio on the PC: ffmpeg (shipped with the helper) reads the file or URL from the
 * wanted point and changes speed without changing pitch (atempo), and Java Sound plays the
 * result. Pausing, seeking and changing speed restart ffmpeg at the current position.
 */
class AudioEngine(/** What is played, in what it says when that fails. */ private val what: String = "episode") {
    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state

    private var process: Process? = null
    /** The stream that [process] is given, if it doesn't open the file or link itself. */
    private var feeding: WebAudio.Rest? = null
    /** The last stream that was started in its middle, with what is known about its file. */
    private var web: WebAudio? = null
    private var thread: Thread? = null
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var startMs = 0L
    @Volatile private var generation = 0
    /** What else is done to the sound, given where it starts: ffmpeg filters (loudness, fades). */
    @Volatile private var filters: (Long) -> List<String> = { emptyList() }

    /** Loads [source] at [positionMs]; starts playing if [play]. */
    @Synchronized
    fun load(source: String, positionMs: Long, speed: Float, play: Boolean, filters: (Long) -> List<String> = { emptyList() }) {
        stopOutput()
        this.filters = filters
        _state.value = AudioState(source = source, positionMs = positionMs, speed = speed)
        if (play) start(positionMs)
    }

    @Synchronized
    fun play() {
        val s = _state.value
        if (s.source == null || s.playing) return
        start(if (s.ended) 0 else s.positionMs)
    }

    @Synchronized
    fun pause() {
        if (!_state.value.playing) return
        val pos = position()
        stopOutput()
        _state.update { it.copy(playing = false, positionMs = pos) }
    }

    @Synchronized
    fun seek(ms: Long) {
        val target = ms.coerceAtLeast(0)
        if (_state.value.playing) start(target) else _state.update { it.copy(positionMs = target, ended = false) }
    }

    @Synchronized
    fun setSpeed(speed: Float) {
        val pos = position()
        _state.update { it.copy(speed = speed) }
        if (_state.value.playing) start(pos) else _state.update { it.copy(positionMs = pos) }
    }

    @Synchronized
    fun close() {
        stopOutput()
        _state.value = AudioState()
    }

    /** Current position, counting what the sound card has actually played. */
    fun position(): Long {
        val s = _state.value
        val l = line ?: return s.positionMs
        if (!s.playing) return s.positionMs
        val played = l.longFramePosition * 1000.0 / RATE * s.speed
        return startMs + played.toLong()
    }

    private fun start(fromMs: Long) {
        stopOutput()
        val src = _state.value.source ?: return
        val speed = _state.value.speed
        startMs = fromMs
        val gen = ++generation
        _state.update { it.copy(playing = true, positionMs = fromMs, ended = false, error = null) }
        thread = Thread({ run(src, fromMs, speed, gen) }, "audio").apply { isDaemon = true; start() }
    }

    private fun run(src: String, fromMs: Long, speed: Float, gen: Int) {
        val stream = src.startsWith("http", ignoreCase = true)
        val web = if (stream && fromMs > NEAR_START_MS) webAudio(src) else null
        val rest = web?.from(fromMs) { gen == generation }
        val cmd = buildList {
            add(Ffmpeg.tool("ffmpeg")); add("-nostdin"); add("-hide_banner"); add("-loglevel"); add("error")
            if (rest != null) {
                // Read by [feed], which starts at the right place.
                add("-f"); add("mp3"); add("-i"); add("pipe:0")
            } else {
                // A stream that goes quiet is picked up again after 15 s; without the timeout it stayed silent for good.
                if (stream) addAll(listOf("-user_agent", "PodcastPlayer", "-rw_timeout", "15000000", "-reconnect", "1", "-reconnect_streamed", "1"))
                add("-ss"); add(String.format(Locale.ROOT, "%.3f", fromMs / 1000.0))
                add("-i"); add(web?.address ?: src)
            }
            add("-vn")
            val change = filters(fromMs) + if (speed != 1f) listOf(tempo(speed)) else emptyList()
            if (change.isNotEmpty()) { add("-af"); add(change.joinToString(",")) }
            add("-f"); add("s16le"); add("-ac"); add("2"); add("-ar"); add(RATE.toString()); add("-")
        }
        val p = try {
            launch(cmd, rest, gen)
        } catch (e: Exception) {
            synchronized(this) {
                if (gen == generation) _state.update { it.copy(playing = false, error = "Couldn't start ffmpeg: ${e.message}") }
            }
            null
        }
        if (p == null) { rest?.close(); return }
        if (rest != null) feed(rest, p)
        pump(p, rest, gen)
    }

    @Synchronized
    private fun webAudio(link: String): WebAudio = web?.takeIf { it.link == link } ?: WebAudio(link).also { web = it }

    /** Starts ffmpeg for run [gen], or gives null if a pause or jump has ended that run. */
    @Synchronized
    private fun launch(cmd: List<String>, rest: WebAudio.Rest?, gen: Int): Process? =
        if (gen != generation) null
        else ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { process = it; feeding = rest }

    /** Hands a stream to ffmpeg as it comes in, until its end or until ffmpeg is stopped. */
    private fun feed(rest: WebAudio.Rest, p: Process) = Thread({
        runCatching {
            p.outputStream.use { out ->
                rest.use {
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = it.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        out.flush()
                    }
                }
            }
        }
    }, "audio-stream").apply { isDaemon = true; start() }

    /** Above 2x one atempo drops samples instead of blending them, so two share the work. */
    private fun tempo(speed: Float): String {
        fun step(by: Double) = "atempo=" + String.format(Locale.ROOT, "%.5f", by)
        return if (speed > 2f) sqrt(speed.toDouble()).let { step(it) + "," + step(it) } else step(speed.toDouble())
    }

    private fun pump(p: Process, rest: WebAudio.Rest?, gen: Int) {
        val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        val l = try {
            AudioSystem.getSourceDataLine(format).apply { open(format, RATE * 4 / 4); start() }
        } catch (e: Exception) {
            if (gen == generation) _state.update { it.copy(playing = false, error = "No sound output: ${e.message}") }
            p.destroy()
            return
        }
        // A pause or seek can land while the line opens: then this run is already over, and its
        // line mustn't become the current one (the position would be read from it).
        synchronized(this) {
            if (gen != generation) { runCatching { l.stop(); l.close() }; p.destroy(); return }
            line = l
        }
        var wrote = 0L
        try {
            p.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                // A read can end part-way through a 4-byte frame: the rest is carried into the next
                // write, since dropping it would shift every later sample (loud noise).
                var have = 0
                while (gen == generation) {
                    val n = input.read(buf, have, buf.size - have)
                    if (n < 0) break
                    have += n
                    val whole = have - have % 4
                    if (whole > 0) {
                        l.write(buf, 0, whole)
                        wrote += whole
                        System.arraycopy(buf, whole, buf, 0, have - whole)
                        have -= whole
                    }
                }
            }
            if (gen == generation) l.drain()
        } catch (_: Exception) {
            // Stopped on purpose (pause, seek) or the stream broke; handled below.
        }
        // ffmpeg ends with an error when the stream broke off (connection lost) rather than reaching the end.
        val exit = runCatching { if (p.waitFor(5, TimeUnit.SECONDS)) p.exitValue() else -1 }.getOrDefault(-1)
        synchronized(this) {
            if (gen != generation) return
            val end = position()
            line = null
            runCatching { l.stop(); l.close() }
            val lost = rest?.lost == true
            // Nothing to play from here, but no error either: the place is past the end of this copy
            // (it can be shorter than the one it was left in, with fewer ads).
            val pastEnd = wrote == 0L && exit == 0 && startMs > 0 && !lost
            val failed = wrote == 0L && !pastEnd
            val broke = !failed && (exit != 0 || lost)
            _state.update {
                it.copy(
                    playing = false,
                    positionMs = end,
                    ended = !failed && !broke,
                    error = when {
                        failed -> "Couldn't play this $what's audio"
                        broke -> "The audio stopped early (connection lost?). Press play to carry on."
                        else -> null
                    },
                )
            }
        }
    }

    private fun stopOutput() {
        generation++
        process?.let { runCatching { it.destroy() } }
        process = null
        feeding?.stop()
        feeding = null
        line?.let { l -> runCatching { l.stop(); l.flush(); l.close() } }
        line = null
        thread = null
    }

    companion object {
        const val RATE = 44_100
        /** Up to here, ffmpeg gets there quickly enough by reading a stream from its start. */
        private const val NEAR_START_MS = 60_000L
    }
}
