package app.podcastplayer.pc.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.roundToInt

/** Where the finished sound goes: 16-bit stereo at [AudioEngine.RATE]. One is opened for every start, and never used again after [close]. */
interface SoundOut {
    /** How much of what was written has been heard. */
    val frames: Long
    /** What went wrong, for people, if this output broke off. */
    val problem: String? get() = null
    /** It can stop for good without saying so, and then has to be opened again. */
    val canStick: Boolean get() = false
    /** Waits when enough is on its way already. */
    fun write(buf: ByteArray, at: Int, size: Int)
    /** Waits until all of it was heard. */
    fun drain()
    /** Silence at once. It doesn't wait for anything. */
    fun close()
}

/** An output that can't be opened, with a message for people. */
class NoSpeaker(message: String) : Exception(message)

/** The sound card, or whatever Windows plays on. */
class PcOut(bufferMs: Int) : SoundOut {
    private val line: SourceDataLine = AudioFormat(AudioEngine.RATE.toFloat(), 16, 2, true, false).let { format ->
        AudioSystem.getSourceDataLine(format).apply { open(format, AudioEngine.RATE * bufferMs / 1000 * 4); start() }
    }
    override val frames: Long get() = line.longFramePosition
    override val canStick get() = true
    private var gain = PcVolume.level.value.gain
    override fun write(buf: ByteArray, at: Int, size: Int) {
        // Here and not earlier: HomePods have a loudness of their own.
        val to = PcVolume.level.value.gain
        PcVolume.apply(buf, at, size, gain, to)
        gain = to
        line.write(buf, at, size)
    }
    override fun drain() = line.drain()
    override fun close() { runCatching { line.stop(); line.flush(); line.close() } }
}

data class PlayOnState(
    /** The HomePods that are known, by name. */
    val homePods: List<String> = emptyList(),
    /** What plays now; none of them is this PC. */
    val chosen: List<String> = emptyList(),
    /** This PC plays along with them. */
    val withPc: Boolean = false,
    val looking: Boolean = false,
    val problem: String? = null,
    /** How loud each one is, 0 to 100, as far as it's known: only while they're connected. */
    val volumes: Map<String, Int> = emptyMap(),
    /** They've been picked and are being connected, which can take a while. */
    val connecting: Boolean = false,
) {
    /** The loudest of all that play, 0 to 1: where one slider for them stands. [pc] is this PC's. Null while it isn't known. */
    fun loudest(pc: Float): Float? = volumes.filterKeys { it in chosen }.values.maxOrNull()?.let { maxOf(it / 100f, if (withPc) pc else 0f) }
}

/**
 * What podcasts, audiobooks and music play on: this PC, or one or more HomePods. HomePods are only used once they've
 * been picked, and every start of the app begins with this PC, so nobody's music there is interrupted by surprise.
 */
class PlayOn(private val homePods: HomePods, known: List<String> = emptyList(), private val remember: (List<String>) -> Unit = {}, private val laterMs: () -> Int = { 0 }, private val card: () -> SoundOut = { PcOut(500) }) {
    private val _state = MutableStateFlow(PlayOnState(homePods = known))
    val state: StateFlow<PlayOnState> = _state
    private val movers = CopyOnWriteArrayList<() -> Unit>()

    /** When each volume was last changed here: for a moment after that, what the sender says can be older. */
    private val changed = ConcurrentHashMap<String, Long>()
    /** How loud each one is next to the loudest, so moving them together to 0 and back keeps it. */
    private var balance: Map<String, Float>? = null
    private var beforeMute = 0f

    init {
        homePods.onVolumes = { v ->
            _state.update { s ->
                if (s.chosen.isEmpty()) s else s.copy(volumes = v.mapValues { (n, to) -> s.volumes[n]?.takeIf { System.nanoTime() - (changed[n] ?: return@mapValues to) < SETTLE_NS } ?: to })
            }
        }
    }

    /** The program that talks to HomePods is there. */
    val available: Boolean get() = homePods.available

    /** [move] is called when something else was picked: what's playing goes on there. */
    fun onChange(move: () -> Unit) { movers += move }

    fun open(bufferMs: Int): SoundOut {
        val on = _state.value.chosen
        if (on.isEmpty()) return PcOut(bufferMs)
        _state.update { it.copy(connecting = it.volumes.isEmpty(), problem = null) }
        try {
            val pods = homePods.open(on, _state.value.homePods)
            return if (_state.value.withPc) BothOut(pods, laterMs, { why -> _state.update { it.copy(problem = why) } }, card) else pods
        } finally { _state.update { it.copy(connecting = false) } }
    }

    /** Picks these HomePods, [withPc] or without it, or only this PC when there are none. */
    fun choose(names: List<String>, withPc: Boolean = false) {
        if (names == _state.value.chosen && withPc == _state.value.withPc) return
        // Those that play on stay as loud as they are.
        val same = names == _state.value.chosen
        if (!same) changed.clear()
        balance = null
        _state.update { it.copy(chosen = names, withPc = withPc && names.isNotEmpty(), volumes = if (same) it.volumes else emptyMap(), problem = null) }
        movers.forEach { it() }
        // After the players: they have let go of the HomePods by now.
        if (names.isEmpty()) homePods.release()
    }

    fun volume(name: String, to: Int) {
        balance = null
        set(name, to)
    }

    /** This PC's own, while it plays along. */
    fun pcVolume(to: Float) { balance = null; PcVolume.set(to) }

    /** All that play, 0 to 1: the loudest one gets there, and the others keep their share of it. */
    fun volume(to: Float) {
        val s = _state.value
        val pc = PcVolume.level.value.heard
        val top = s.loudest(pc) ?: return
        val now = s.chosen.associateWith { s.volumes[it]?.let { v -> v / 100f } ?: top } + if (s.withPc) mapOf(PC to pc) else emptyMap()
        val share = balance ?: now.mapValues { (_, v) -> if (top == 0f) 1f else v / top }.also { balance = it }
        share.forEach { (n, part) -> (to.coerceIn(0f, 1f) * part).let { if (n == PC) PcVolume.set(it) else set(n, (it * 100).roundToInt()) } }
    }

    /** Silence, or as loud as before it. */
    fun mute() {
        val now = _state.value.loudest(PcVolume.level.value.heard) ?: return
        if (now > 0f) { beforeMute = now; volume(0f) } else volume(if (beforeMute > 0f) beforeMute else 0.2f)
    }

    private fun set(name: String, to: Int) {
        changed[name] = System.nanoTime()
        _state.update { it.copy(volumes = it.volumes + (name to to)) }
        homePods.volume(name, to)
    }

    /** Looks for HomePods at home. It takes some seconds, and doesn't disturb them. */
    fun look() {
        if (_state.value.looking) return
        _state.update { it.copy(looking = true, problem = null) }
        homePods.look(_state.value.homePods) { found ->
            val names = found.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    looking = false,
                    homePods = names.ifEmpty { it.homePods },
                    problem = when {
                        found.isFailure -> found.exceptionOrNull()?.message ?: "Couldn't look for HomePods"
                        names.isEmpty() -> "No HomePods found"
                        else -> null
                    },
                )
            }
            if (names.isNotEmpty()) remember(names)
        }
    }

    fun close() = homePods.close()

    companion object {
        private const val SETTLE_NS = 1_500_000_000L
        private const val PC = ""

        /** The app's own. */
        val app: PlayOn by lazy { PlayOn(HomePods(), Prefs.value.homePods, { found -> Prefs.change { it.copy(homePods = found) } }, { Prefs.value.pcLaterMs }) }
    }
}
