package app.podcastplayer.pc.player

import app.podcastplayer.core.music.EqDsp
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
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
    /** Goes up each time what was put behind it with [AudioEngine.follow] took over. */
    val joined: Int = 0,
)

/** What comes right behind the sound that's playing, without the sound stopping in between. */
class Follow(
    /** Says what it is, to tell whether it's still the right one. */
    val key: Any,
    val source: String,
    val filters: (Long) -> List<String>,
    /** Fades into each other over this long; 0 joins them end to end. */
    val blendMs: Int = 0,
    /** Silence in between. */
    val pauseMs: Int = 0,
)

/**
 * Plays podcast audio on the PC: ffmpeg (shipped with the helper) reads the file or URL from the
 * wanted point and changes speed without changing pitch (atempo), and Java Sound plays the
 * result. Pausing, seeking and changing speed restart ffmpeg at the current position.
 *
 * [follow] puts the next song behind the one that's playing: both go to the sound card as one stream.
 */
class AudioEngine(
    /** What is played, in what it says when that fails. */
    private val what: String = "episode",
    /** How much sound waits at the sound card. Less makes the EQ quicker to hear. */
    private val bufferMs: Int = 1_000,
) {
    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state

    /** The EQ. It can change while it plays. */
    @Volatile var eq = MusicEq()

    private var process: Process? = null
    /** What comes next, opened and waiting, or already on its way to the sound card ([taken]). */
    private class Ahead(val follow: Follow, val process: Process) { var taken = false }
    @Volatile private var ahead: Ahead? = null
    /** Where in the sound card's count the next one starts, and from where on it's the one that's playing. */
    private class Crossing(val startFrame: Long, val switchFrame: Long)
    @Volatile private var crossing: Crossing? = null
    /** Where in that count the one that's playing started. */
    private var baseFrame = 0L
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
        _state.value = AudioState(source = source, positionMs = positionMs, speed = speed, joined = _state.value.joined)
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
        _state.value = AudioState(joined = _state.value.joined)
    }

    /** Current position, counting what the sound card has actually played. */
    @Synchronized
    fun position(): Long {
        settle()
        val s = _state.value
        val l = line ?: return s.positionMs
        if (!s.playing) return s.positionMs
        val played = (l.longFramePosition - baseFrame) * 1000.0 / RATE * s.speed
        return startMs + played.toLong()
    }

    /** The [Follow.key] of what's coming next. */
    val following: Any? get() = ahead?.follow?.key

    /** Puts [next] behind what's playing, instead of what was there before; null for nothing. Forgotten after a pause or jump. */
    @Synchronized
    fun follow(next: Follow?) {
        settle()
        if (!_state.value.playing || next?.key == following) return
        // The old one is partly on its way to the sound card already: that part is made again.
        if (ahead?.taken == true) start(position())
        dropAhead()
        if (next == null) return
        val cmd = command(next.source, next.filters(0))
        val p = runCatching { ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull() ?: return
        ahead = Ahead(next, p)
    }

    private fun dropAhead() {
        ahead?.let { runCatching { it.process.destroy() } }
        ahead = null
        crossing = null
    }

    /** Once the next one is heard, it's the one that's playing. */
    private fun settle(now: Boolean = false) {
        val c = crossing ?: return
        val a = ahead ?: return
        val l = line ?: return
        if (!now && l.longFramePosition < c.switchFrame) return
        crossing = null
        ahead = null
        filters = a.follow.filters
        startMs = 0
        baseFrame = c.startFrame
        _state.update { it.copy(source = a.follow.source, positionMs = 0, joined = it.joined + 1) }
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
            addAll(output(filters(fromMs) + if (speed != 1f) listOf(tempo(speed)) else emptyList()))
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

    private fun command(src: String, change: List<String>) = buildList {
        add(Ffmpeg.tool("ffmpeg")); add("-nostdin"); add("-hide_banner"); add("-loglevel"); add("error")
        add("-i"); add(src)
        addAll(output(change))
    }

    private fun output(change: List<String>) = buildList {
        add("-vn")
        if (change.isNotEmpty()) { add("-af"); add(change.joinToString(",")) }
        add("-f"); add("s16le"); add("-ac"); add("2"); add("-ar"); add(RATE.toString()); add("-")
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

    private fun pump(first: Process, rest: WebAudio.Rest?, gen: Int) {
        val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        val l = try {
            AudioSystem.getSourceDataLine(format).apply { open(format, RATE * bufferMs / 1000 * 4); start() }
        } catch (e: Exception) {
            if (gen == generation) _state.update { it.copy(playing = false, error = "No sound output: ${e.message}") }
            first.destroy()
            return
        }
        // A pause or seek can land while the line opens: then this run is already over, and its
        // line mustn't become the current one (the position would be read from it).
        synchronized(this) {
            if (gen != generation) { runCatching { l.stop(); l.close() }; first.destroy(); return }
            line = l
        }
        var p = first
        var wrote = 0L
        val out = Out(l)
        try {
            while (true) {
                val next = p.inputStream.use { input ->
                    var buf = ByteArray(CHUNK)
                    // A read can end part-way through a 4-byte frame: the rest is carried into the next
                    // write, since dropping it would shift every later sample (loud noise).
                    var have = 0
                    while (gen == generation) {
                        // Before a blend, the sound's end is kept back until it's sure that it is the end.
                        val keep = ahead?.let { bytes(it.follow.blendMs) } ?: 0
                        if (buf.size < keep + CHUNK) buf = buf.copyOf(keep + CHUNK)
                        val n = input.read(buf, have, buf.size - have)
                        if (n < 0) break
                        have += n
                        val whole = (have - keep).coerceAtLeast(0).let { it - it % 4 }
                        if (whole > 0) {
                            out.write(buf, whole)
                            wrote += whole
                            System.arraycopy(buf, whole, buf, 0, have - whole)
                            have -= whole
                        }
                    }
                    if (gen != generation) return@use null
                    join(out, buf, have - have % 4, p, gen).also { wrote += have }
                } ?: break
                p = next.first
                wrote = next.second
            }
            if (gen == generation) l.drain()
        } catch (_: Exception) {
            // Stopped on purpose (pause, seek) or the stream broke; handled below.
        }
        // ffmpeg ends with an error when the stream broke off (connection lost) rather than reaching the end.
        val exit = runCatching { if (p.waitFor(5, TimeUnit.SECONDS)) p.exitValue() else -1 }.getOrDefault(-1)
        synchronized(this) {
            if (gen != generation) return
            settle(now = true)
            dropAhead()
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

    /**
     * [p] has given all its sound; the last [size] bytes of it are in [tail]. Writes them, and what comes next behind it.
     * Gives the ffmpeg to go on with and how much of it was written, or null when this was the end.
     */
    private fun join(out: Out, tail: ByteArray, size: Int, p: Process, gen: Int): Pair<Process, Long>? {
        val a = synchronized(this) { ahead?.takeIf { gen == generation && crossing == null }?.also { it.taken = true } }
        // A sound that broke off isn't at its end.
        if (a == null || runCatching { !p.waitFor(5, TimeUnit.SECONDS) || p.exitValue() != 0 }.getOrDefault(true)) { out.write(tail, size); return null }
        val blend = minOf(bytes(a.follow.blendMs), size)
        out.write(tail, size - blend)
        val head = ByteArray(maxOf(blend, CHUNK))
        val got = a.process.inputStream.readNBytes(head, 0, head.size).let { it - it % 4 }
        val both = minOf(blend, got)
        if (blend > both) out.write(tail, blend - both, size - blend)
        // It can't be played: this one ends the usual way, and then that's found out.
        if (got == 0) return null
        if (a.follow.pauseMs > 0) bytes(a.follow.pauseMs).let { out.write(ByteArray(it), it) }
        synchronized(this) {
            if (gen != generation) return null
            process = a.process
            crossing = Crossing(out.frames, out.frames + both / 8)
        }
        if (both > 0) mix(tail, size - both, head, both)
        out.write(head, got)
        return a.process to got.toLong()
    }

    /** Fades the end of one song, from [at] in [tail], into the start of the next, in [head]. Together they stay about as loud. */
    private fun mix(tail: ByteArray, at: Int, head: ByteArray, size: Int) {
        val old = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        val new = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until size step 4) {
            val turn = i.toDouble() / size * PI / 2
            for (c in i..i + 2 step 2) {
                val v = old.getShort(at + c) * cos(turn) + new.getShort(c) * sin(turn)
                new.putShort(c, v.roundToInt().coerceIn(-32768, 32767).toShort())
            }
        }
    }

    /** Whole frames for this long. */
    private fun bytes(ms: Int): Int = (ms.toLong() * RATE / 1000).toInt() * 4

    /** To the sound card, through the EQ. Without one the sound isn't touched. */
    private inner class Out(private val line: SourceDataLine) {
        var frames = 0L
            private set
        private val dsp = EqDsp(RATE, 2)
        private var floats = FloatArray(0)

        fun write(buf: ByteArray, size: Int, from: Int = 0) {
            // In small parts, so a slider is heard soon.
            var at = from
            while (at < from + size) {
                val n = minOf(CHUNK, from + size - at)
                dsp.eq = eq
                if (dsp.busy) {
                    val b = ByteBuffer.wrap(buf, at, n).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    if (floats.size < n / 2) floats = FloatArray(n / 2)
                    for (i in 0 until n / 2) floats[i] = b.get(i) / 32768f
                    dsp.process(floats, n / 2)
                    for (i in 0 until n / 2) b.put(i, (floats[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                line.write(buf, at, n)
                frames += n / 4
                at += n
            }
        }
    }

    private fun stopOutput() {
        generation++
        dropAhead()
        baseFrame = 0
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
        private const val CHUNK = 16 * 1024
        /** Up to here, ffmpeg gets there quickly enough by reading a stream from its start. */
        private const val NEAR_START_MS = 60_000L
    }
}
