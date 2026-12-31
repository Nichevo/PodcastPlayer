package app.podcastplayer.pc.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** Where the finished sound goes: 16-bit stereo at [AudioEngine.RATE]. One is opened for every start, and never used again after [close]. */
interface SoundOut {
    /** How much of what was written has been heard. */
    val frames: Long
    /** What went wrong, for people, if this output broke off. */
    val problem: String? get() = null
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
    override fun write(buf: ByteArray, at: Int, size: Int) { line.write(buf, at, size) }
    override fun drain() = line.drain()
    override fun close() { runCatching { line.stop(); line.flush(); line.close() } }
}

data class PlayOnState(
    /** The HomePods that are known, by name. */
    val homePods: List<String> = emptyList(),
    /** What plays now; none of them is this PC. */
    val chosen: List<String> = emptyList(),
    val looking: Boolean = false,
    val problem: String? = null,
    /** How loud each one is, 0 to 100, as far as it's known: only while they're connected. */
    val volumes: Map<String, Int> = emptyMap(),
)

/**
 * What podcasts, audiobooks and music play on: this PC, or one or more HomePods. HomePods are only used once they've
 * been picked, and every start of the app begins with this PC, so nobody's music there is interrupted by surprise.
 */
class PlayOn(private val homePods: HomePods, known: List<String> = emptyList(), private val remember: (List<String>) -> Unit = {}) {
    private val _state = MutableStateFlow(PlayOnState(homePods = known))
    val state: StateFlow<PlayOnState> = _state
    private val movers = CopyOnWriteArrayList<() -> Unit>()

    init { homePods.onVolumes = { v -> _state.update { if (it.chosen.isEmpty()) it else it.copy(volumes = v) } } }

    /** The program that talks to HomePods is there. */
    val available: Boolean get() = homePods.available

    /** [move] is called when something else was picked: what's playing goes on there. */
    fun onChange(move: () -> Unit) { movers += move }

    fun open(bufferMs: Int): SoundOut {
        val on = _state.value.chosen
        return if (on.isEmpty()) PcOut(bufferMs) else homePods.open(on, _state.value.homePods)
    }

    /** Picks these HomePods, or this PC when there are none. */
    fun choose(names: List<String>) {
        if (names == _state.value.chosen) return
        _state.update { it.copy(chosen = names, volumes = emptyMap(), problem = null) }
        movers.forEach { it() }
        // After the players: they have let go of the HomePods by now.
        if (names.isEmpty()) homePods.release()
    }

    fun volume(name: String, to: Int) {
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
        /** The app's own. */
        val app: PlayOn by lazy { PlayOn(HomePods(), Prefs.value.homePods) { found -> Prefs.change { it.copy(homePods = found) } } }
    }
}
