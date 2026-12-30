package app.podcastplayer.pc.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** Paused because [by] started, and what waits. */
data class Paused(val what: Turn.Who, val by: String)

data class AutoPauseNow(
    val paused: Paused? = null,
    /** Programs that were heard since the app started. */
    val heard: Set<String> = emptySet(),
    /** Windows doesn't say what plays. */
    val deaf: Boolean = false,
)

/**
 * Pauses the music (or podcast, or book) when another program on the PC starts playing something, and starts
 * it again after a while without any sound. What was already playing when you pressed play doesn't count,
 * and neither does anything once you've pressed play yourself.
 */
class AutoPause(
    private val players: List<Plays>,
    private val turn: Turn = Turn(),
    /** A video is on in the app's own window. */
    private val videoOn: () -> Boolean = { false },
    private val settings: () -> AutoPausePrefs = { Prefs.value.autoPause },
    private val ears: () -> Set<String>? = OtherSounds::now,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    /** One of the app's players. [on] is what it has loaded, null if nothing. */
    class Plays(val what: Turn.Who, val playing: () -> Boolean, val on: () -> Any?, val toggle: () -> Unit)

    private class Wait(val player: Plays, val on: Any?, var quietSince: Long)

    private val _now = MutableStateFlow(AutoPauseNow())
    val now: StateFlow<AutoPauseNow> = _now

    @Volatile private var wait: Wait? = null
    private var lookedAt = 0L
    private var wasOn = false
    /** For each program whether it was heard, at each of the last looks. */
    private val looks = HashMap<String, ArrayDeque<Boolean>>()
    private val lastHeard = HashMap<String, Long>()
    /** What played at the last look, if it's something that gives way. */
    @Volatile private var playing: Plays? = null
    /** Programs that were on already when that was started. */
    private val before = HashSet<String>()

    fun start() {
        thread(name = "auto-pause", isDaemon = true) {
            while (true) {
                runCatching { look() }
                // Often enough to be quick only when there is something to pause or to start again.
                Thread.sleep(if (settings().on && (wait != null || playing != null)) LOOK_MS else 1_000)
            }
        }
    }

    /** What's waiting stays paused, or was started some other way. */
    @Synchronized
    fun stayPaused() { wait = null; tell() }

    @Synchronized
    fun playNow() {
        val w = wait ?: return
        stayPaused()
        if (!w.player.playing()) w.player.toggle()
    }

    @Synchronized
    internal fun look() {
        val p = settings()
        val t = clock()
        // The PC was asleep: nothing starts by itself when it wakes up.
        if (!p.on || t - lookedAt > ASLEEP_MS) forget()
        lookedAt = t
        if (!p.on) { wasOn = false; return }
        // Just switched on: what's playing over the music now is what you want it to pause for.
        val switchedOn = !wasOn
        wasOn = true
        val all = ears()
        _now.value = _now.value.let { it.copy(deaf = all == null, heard = if (all == null) it.heard else it.heard + all) }
        val heard = all.orEmpty() - p.alongside
        for (name in heard + looks.keys) looks.getOrPut(name) { ArrayDeque() }.let { it += name in heard; if (it.size > LOOKS) it.removeFirst() }
        looks.values.removeIf { true !in it }
        heard.forEach { lastHeard[it] = t }

        val w = wait
        if (w != null) {
            // Pressed play, or put it away, or chose something else: that's your say.
            if (players.any { it.playing() } || w.player.on() != w.on) stayPaused()
            else {
                if (heard.isNotEmpty() || videoOn() || all == null) w.quietSince = t
                else if (p.again && t - w.quietSince >= p.seconds * 1_000L) { log("Auto-pause: started again after ${p.seconds} s of silence"); playNow() }
                return
            }
        }

        val was = playing
        val current = players.firstOrNull { it.playing() && (p.all || it.what == Turn.Who.MUSIC) }
        playing = current
        if (current == null) {
            // A video in the app's own window has paused the music already. (A podcast isn't started again: it can be the same episode.)
            if (was?.what == Turn.Who.MUSIC && turn.holder == Turn.Who.VIDEO && videoOn()) giveWay(was, "a video")
            return
        }
        if (was == null) {
            looks.clear(); before.clear()
            if (!switchedOn) before += lastHeard.filterValues { t - it <= JUST_NOW_MS }.keys
            if (before.isNotEmpty()) log("Auto-pause: ${before.joinToString()} was on already, and plays alongside")
        }
        else before.removeIf { t - (lastHeard[it] ?: 0) > OVER_MS }
        val by = looks.entries.firstOrNull { (name, l) -> name !in before && l.count { it } >= ENOUGH }?.key ?: return
        if (current.playing()) current.toggle()
        giveWay(current, by)
    }

    private fun giveWay(player: Plays, by: String) {
        wait = Wait(player, player.on(), clock())
        log("Auto-pause: paused for $by")
        playing = null
        tell(by)
    }

    private fun forget() {
        wait = null; playing = null
        looks.clear(); lastHeard.clear(); before.clear()
        tell()
    }

    private fun tell(by: String? = null) { _now.value = _now.value.copy(paused = wait?.let { Paused(it.player.what, by.orEmpty()) }) }

    companion object {
        private const val LOOK_MS = 250L
        /** Heard at 8 of the last 12 looks is about two seconds of sound: more than a ping, and speech with its gaps gets there. */
        private const val LOOKS = 12
        private const val ENOUGH = 8
        private const val ASLEEP_MS = 30_000L
        /** On when you pressed play: heard up to this long before. */
        private const val JUST_NOW_MS = 3_000L
        /** What was on when you pressed play has stopped when it's been quiet for this long. After that it counts again, as when you go on with a video. */
        private const val OVER_MS = 3_000L

        const val TRIAL = "--auto-pause-trial"

        /**
         * For the trial on Windows: plays a tone of its own as if it were music, listens to the other programs, and writes
         * down in [to] what happens for [seconds]. The silence is 4 seconds here.
         */
        fun trial(to: File, seconds: Int) {
            val began = System.currentTimeMillis()
            fun say(line: String) = to.appendText(String.format(Locale.ROOT, "%6.2f  %s\n", (System.currentTimeMillis() - began) / 1000.0, line))
            var on = true
            thread(isDaemon = true) {
                runCatching {
                    val format = AudioFormat(44_100f, 16, 1, true, false)
                    AudioSystem.getSourceDataLine(format).apply { open(format, 8_820); start() }.let { line ->
                        val tone = ByteArray(8_820) { i -> (sin(2 * PI * 440 * (i / 2) / 44_100) * 6_000).toInt().let { if (i % 2 == 0) it else it shr 8 }.toByte() }
                        while (true) if (on) line.write(tone, 0, tone.size) else Thread.sleep(50)
                    }
                }.onFailure { say("no sound of its own: $it") }
            }
            val music = Plays(Turn.Who.MUSIC, { on }, { 1 }) { on = !on; say(if (on) "music plays" else "music paused") }
            val auto = AutoPause(listOf(music), settings = { AutoPausePrefs(on = true, seconds = 4) })
            var last: Any? = null
            var looks = 0; var took = 0L
            while (System.currentTimeMillis() - began < seconds * 1_000L) {
                val from = System.nanoTime()
                auto.look()
                looks++; took += System.nanoTime() - from
                val seen = runCatching { OtherSounds.sessions() }.fold({ l -> l.map { "${it.pid == ProcessHandle.current().pid()} ${it.windowsOwn} ${it.muted} ${it.loudness > 0.001f}" } }, { it.toString() })
                val state = listOf(auto.now.value, OtherSounds.problem, "own, Windows', muted, loud: $seen")
                if (state != last) { last = state; say(state.joinToString(" | ")) }
                Thread.sleep(LOOK_MS)
            }
            say("done, ${took / looks / 1_000} µs a look")
        }
    }
}
