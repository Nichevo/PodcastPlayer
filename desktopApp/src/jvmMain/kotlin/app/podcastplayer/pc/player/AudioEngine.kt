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
class AudioEngine {
    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state

    private var process: Process? = null
    private var thread: Thread? = null
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var startMs = 0L
    @Volatile private var generation = 0

    /** Loads [source] at [positionMs]; starts playing if [play]. */
    @Synchronized
    fun load(source: String, positionMs: Long, speed: Float, play: Boolean) {
        stopOutput()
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
        val straightThere = stream && fromMs > NEAR_START_MS && steady(src, fromMs, gen)
        val cmd = buildList {
            add(Ffmpeg.tool("ffmpeg")); add("-nostdin"); add("-hide_banner"); add("-loglevel"); add("error")
            if (stream) {
                addAll(NETWORK); add("-reconnect"); add("1"); add("-reconnect_streamed"); add("1")
            }
            if (straightThere) { add("-fflags"); add("+fastseek") }
            add("-ss"); add(seconds(fromMs))
            add("-i"); add(src)
            add("-vn")
            if (speed != 1f) { add("-af"); add(tempo(speed)) }
            add("-f"); add("s16le"); add("-ac"); add("2"); add("-ar"); add(RATE.toString()); add("-")
        }
        val p = try {
            launch(cmd, gen) ?: return
        } catch (e: Exception) {
            synchronized(this) {
                if (gen == generation) _state.update { it.copy(playing = false, error = "Couldn't start ffmpeg: ${e.message}") }
            }
            return
        }
        pump(p, gen)
    }

    /** Starts ffmpeg or ffprobe for run [gen], or gives null if a pause or seek has ended that run. */
    @Synchronized
    private fun launch(cmd: List<String>, gen: Int): Process? =
        if (gen != generation) null
        else ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { process = it }

    /** What [steady] found for a stream, up to which place. */
    private class Checked(val url: String, val upToMs: Long, val steady: Boolean)
    @Volatile private var checked: Checked? = null

    /**
     * True when every second of the stream takes the same number of bytes, as in most podcasts. ffmpeg can then work
     * out where [atMs] is and go straight there. In other files that lands seconds or even minutes off, so there it
     * downloads everything before [atMs] first: exact, but slow.
     */
    private fun steady(url: String, atMs: Long, gen: Int): Boolean {
        checked?.takeIf { it.url == url }?.let { if (!it.steady || atMs <= it.upToMs) return it.steady }
        // Some packets from the start, from half-way and from there: an ad joined on can differ from the rest.
        val cmd = listOf(Ffmpeg.tool("ffprobe"), "-v", "error") + NETWORK + listOf(
            "-fflags", "+fastseek", "-select_streams", "a:0", "-show_entries", "packet=size",
            "-read_intervals", "%+#200,${seconds(atMs / 2)}%+#50,${seconds(atMs)}%+#50", "-of", "csv=p=0", url,
        )
        val sizes = try {
            val p = launch(cmd, gen) ?: return false
            // The list is short enough to wait in the pipe. No answer in time counts as "don't know".
            if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroy(); return false }
            if (p.exitValue() != 0) return false
            p.inputStream.bufferedReader().readLines().mapNotNull { it.trim().trimEnd(',').toIntOrNull() }
        } catch (_: Exception) {
            return false
        }
        // One byte more or less is padding.
        val steady = sizes.size >= 250 && sizes.max() - sizes.min() <= 1
        checked = Checked(url, atMs, steady)
        return steady
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    /** Above 2x one atempo drops samples instead of blending them, so two share the work. */
    private fun tempo(speed: Float): String {
        fun step(by: Double) = "atempo=" + String.format(Locale.ROOT, "%.5f", by)
        return if (speed > 2f) sqrt(speed.toDouble()).let { step(it) + "," + step(it) } else step(speed.toDouble())
    }

    private fun pump(p: Process, gen: Int) {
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
            // Nothing to play from here, but no error either: the place is past the end of this copy
            // (it can be shorter than the one it was left in, with fewer ads).
            val pastEnd = wrote == 0L && exit == 0 && startMs > 0
            val failed = wrote == 0L && !pastEnd
            val broke = !failed && exit != 0
            _state.update {
                it.copy(
                    playing = false,
                    positionMs = end,
                    ended = !failed && !broke,
                    error = when {
                        failed -> "Couldn't play this episode's audio"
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
        line?.let { l -> runCatching { l.stop(); l.flush(); l.close() } }
        line = null
        thread = null
    }

    companion object {
        const val RATE = 44_100
        /** Up to here a stream is simply read from its start. */
        private const val NEAR_START_MS = 60_000L
        // A connection that goes quiet is picked up again after 15 s; without the timeout it stayed silent for good.
        private val NETWORK = listOf("-user_agent", "PodcastPlayer", "-rw_timeout", "15000000")
    }
}
