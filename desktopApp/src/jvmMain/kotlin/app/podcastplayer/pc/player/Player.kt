package app.podcastplayer.pc.player

import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.ads.AdSkipState
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.pc.Ffmpeg
import app.podcastplayer.pc.TranscriptReuse
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the player bar shows. */
data class NowPlaying(
    val episode: SyncEpisode? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val error: String? = null,
)

/**
 * The PC player: plays episodes through [AudioEngine], keeps the position in the [Library]
 * (every 10 seconds and on pause), logs listening for the phone's stats, and moves on through
 * Up Next when an episode ends. [onPause] is asked to sync, so the phone hears soon.
 */
val SPEEDS = listOf(0.8f, 1f, 1.2f, 1.5f, 1.7f, 1.8f, 1.9f, 2f, 2.1f, 2.2f, 2.3f, 2.5f, 2.75f, 3f)

class Player(private val lib: Library, private val scope: CoroutineScope, private val onPause: () -> Unit) {
    private val audio = AudioEngine()
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now
    private var lastSaved = 0L
    private var handledEnd = false
    private var wasPlaying = false

    init {
        // Load (paused) what was playing last time.
        lib.data.value.nowPlaying?.let { lib.episode(it) }?.let { e ->
            audio.load(Offline.source(e.key, e.audioUrl), e.positionMs, lib.speedFor(e), play = false)
            publish(e)
        }
        scope.launch { tick() }
    }

    val playingKey: String? get() = _now.value.episode?.key?.takeIf { _now.value.playing }

    // ---------- Ads ----------

    /** The playing episode's ads, when its offline copy is the file they were found in. */
    @Volatile private var ads: Pair<String, AdSkipState>? = null
    @Volatile private var adsVersion = -1
    private val _skipped = MutableStateFlow<Pair<AdSegment, Long>?>(null)
    /** The ad break just skipped by itself, and when: the player bar offers Undo for a while. */
    val skipped: StateFlow<Pair<AdSegment, Long>?> = _skipped

    private fun loadAds(key: String) {
        val version = Net.resultsChanged.value
        if (ads?.first == key && adsVersion == version) return
        adsVersion = version
        // Only when they were found in this very audio: another download has other ads in other places.
        val file = Offline.file(key)
        val result = if (file != null) Net.result(key)?.takeIf { it.ads != null } else null
        val fits = result != null && file != null && (result.audioBytes == file.length() ||
            (result.audioMs > 0 && Ffmpeg.durationMs(file)?.let { TranscriptReuse.sameLength(result.audioMs, it) } == true))
        val found = if (fits) result?.ads.orEmpty() else emptyList()
        ads = key to AdSkipState(LlmPass.toAdSegments(found), autoSkip = Prefs.value.autoSkipAds)
        // Measure the episode's sound for the graph while it plays, once.
        if (Offline.file(key) != null) scope.launch(Dispatchers.IO) { runCatching { Sound.measure(key) } }
    }

    /** The ad break playing at [positionMs] (the whole run of back-to-back ads), if any. */
    fun adBreakAt(positionMs: Long): AdSegment? = ads?.takeIf { it.first == _now.value.episode?.key }?.second?.breakAt(positionMs)

    /** Jumps past the ad break playing now. */
    fun skipAd() {
        val e = _now.value.episode ?: return
        val ad = adBreakAt(audio.position()) ?: return
        val from = audio.position()
        audio.seek(ad.endMs)
        lib.log(e.key, "SKIP_AD", from, ad.endMs, audio.state.value.speed)
        lib.savePosition(e.key, ad.endMs)
        publish(e)
    }

    /** Back to the start of the break that was just skipped by itself; it won't skip again. */
    fun undoAdSkip() {
        val e = _now.value.episode ?: return
        val (ad, _) = _skipped.value ?: return
        ads?.takeIf { it.first == e.key }?.second?.undo(ad)
        lib.log(e.key, "AD_SKIP_UNDONE", audio.position(), ad.startMs, audio.state.value.speed)
        audio.seek(ad.startMs)
        lib.savePosition(e.key, ad.startMs)
        _skipped.value = null
        publish(e)
    }

    private fun checkAds(e: SyncEpisode) {
        val state = ads?.takeIf { it.first == e.key }?.second ?: return
        state.autoSkip = Prefs.value.autoSkipAds
        val action = state.check(audio.position())
        if (action is AdSkipState.Action.AutoSkip) {
            val ad = action.segment
            lib.log(e.key, "AD_AUTO_SKIPPED", audio.position(), ad.endMs, audio.state.value.speed)
            audio.seek(ad.endMs)
            _skipped.value = ad to System.currentTimeMillis()
        }
    }

    fun play(e: SyncEpisode) {
        val cur = _now.value.episode
        if (cur?.key == e.key) { toggle(); return }
        if (e.audioUrl.isBlank() && lib.episode(e.key)?.audioUrl.isNullOrBlank()) return
        if (cur != null) stopCurrent()
        lib.remember(e)
        val fresh = lib.episode(e.key) ?: e
        val start = if (fresh.played) 0 else fresh.positionMs
        val speed = lib.speedFor(fresh)
        handledEnd = false
        audio.load(Offline.source(fresh.key, fresh.audioUrl), start, speed, play = true)
        lib.setNowPlaying(fresh.key)
        lib.pinToTop(fresh.key)
        lib.log(fresh.key, "PLAY", start, speed = speed)
        publish(fresh)
    }

    fun toggle() {
        val e = _now.value.episode ?: return
        if (audio.state.value.playing) {
            audio.pause()
            val pos = audio.position()
            lib.savePosition(e.key, pos)
            lib.log(e.key, "PAUSE", pos, speed = audio.state.value.speed)
            onPause()
        } else {
            handledEnd = false
            audio.play()
            lib.log(e.key, "PLAY", audio.position(), speed = audio.state.value.speed)
        }
        publish(e)
    }

    fun seekTo(ms: Long) {
        val e = _now.value.episode ?: return
        val from = audio.position()
        val d = duration(e)
        val to = if (d > 1000) ms.coerceIn(0, d - 1000) else ms.coerceAtLeast(0)
        audio.seek(to)
        lib.log(e.key, "SEEK", from, to, audio.state.value.speed)
        lib.savePosition(e.key, to)
        publish(e)
    }

    fun skip(deltaMs: Long) = seekTo(audio.position() + deltaMs)

    /** Speed one step up or down the speed list (keyboard shortcuts). */
    fun nudgeSpeed(up: Boolean) {
        val cur = audio.state.value.speed
        val next = if (up) SPEEDS.firstOrNull { it > cur + 0.01f } else SPEEDS.lastOrNull { it < cur - 0.01f }
        next?.let { setSpeed(it) }
    }

    fun setSpeed(speed: Float) {
        val e = _now.value.episode ?: return
        val s = speed.coerceIn(0.5f, 4f)
        audio.setSpeed(s)
        lib.log(e.key, "SPEED_CHANGE", audio.position(), speed = s)
        publish(e)
    }

    /** Pauses the audio if it's playing (a video started). */
    fun pauseAudio() { if (audio.state.value.playing) toggle() }

    private var videoPlaying = HashMap<String, Boolean>()
    private var videoSaved = HashMap<String, Long>()

    /**
     * What the video window reports every couple of seconds: keeps the episode's place (the
     * video and the audio share one timeline), logs play and pause for the stats, and marks it
     * played at the end.
     */
    @Synchronized
    fun videoState(e: SyncEpisode, positionMs: Long, playing: Boolean, ended: Boolean, rate: Float) {
        lib.remember(e)
        if (playing) pauseAudio()
        val was = videoPlaying[e.key] ?: false
        val now = System.currentTimeMillis()
        if (ended) {
            if (was || lib.episode(e.key)?.played == false) {
                lib.log(e.key, "COMPLETED", positionMs, speed = rate)
                lib.markPlayed(e.key, true)
                onPause()
            }
            videoPlaying[e.key] = false
            return
        }
        if (playing && !was) lib.log(e.key, "PLAY", positionMs, speed = rate)
        if (!playing && was) lib.log(e.key, "PAUSE", positionMs, speed = rate)
        videoPlaying[e.key] = playing
        if (!playing || now - (videoSaved[e.key] ?: 0) > 10_000) {
            videoSaved[e.key] = now
            lib.savePosition(e.key, positionMs)
            if (!playing && was) onPause()
        }
        // Keep the audio's place in step, so switching back carries on from here.
        if (_now.value.episode?.key == e.key && !audio.state.value.playing) audio.load(Offline.source(e.key, e.audioUrl), positionMs, audio.state.value.speed, play = false)
    }

    fun markPlayedAndNext() {
        val e = _now.value.episode ?: return
        finish(e, completed = false)
    }

    fun close() {
        _now.value.episode?.let { stopCurrent() }
        audio.close()
    }

    private fun stopCurrent() {
        val e = _now.value.episode ?: return
        val wasPlaying = audio.state.value.playing
        val pos = audio.position()
        audio.pause()
        lib.savePosition(e.key, pos)
        if (wasPlaying) lib.log(e.key, "PAUSE", pos, speed = audio.state.value.speed)
    }

    private fun finish(e: SyncEpisode, completed: Boolean) {
        val pos = audio.position()
        // Marked played while it plays: the listening ends here, for the stats.
        if (!completed && audio.state.value.playing) lib.log(e.key, "PAUSE", pos, speed = audio.state.value.speed)
        audio.close()
        lib.log(e.key, if (completed) "COMPLETED" else "MARKED_PLAYED", pos, speed = _now.value.speed)
        lib.markPlayed(e.key, true)
        lib.setNowPlaying(null)
        _now.value = NowPlaying()
        wasPlaying = false
        onPause()
        // On to the next in Up Next.
        lib.data.value.queue().firstOrNull { it.key != e.key && !it.played }?.let { play(it) }
    }

    /** The library's place for the loaded episode on the last tick, when it differed from the player's. */
    private var elsewhereMs: Long? = null

    /**
     * The phone played the loaded episode further (or finished it) while it sat paused here: move
     * with it, so pressing play carries on from there and the old place isn't saved over it.
     * Returns true when the episode was unloaded.
     */
    private fun followLibrary(e: SyncEpisode, s: AudioState): Boolean {
        val mine = lib.episode(e.key)
        val idle = !s.playing && !s.ended && s.error == null && videoPlaying[e.key] != true
        if (!idle || mine == null || (!mine.played && abs(mine.positionMs - s.positionMs) <= 1_500)) {
            elsewhereMs = null
            return false
        }
        // Seen twice in a row: not just a pause or seek whose place is being saved right now.
        val target = if (mine.played) -1L else mine.positionMs
        if (elsewhereMs != target) {
            elsewhereMs = target
            return false
        }
        elsewhereMs = null
        if (!mine.played) {
            audio.seek(mine.positionMs)
            return false
        }
        audio.close()
        lib.setNowPlaying(null)
        _now.value = NowPlaying()
        wasPlaying = false
        return true
    }

    private fun duration(e: SyncEpisode): Long = e.durationMs ?: 0

    private fun publish(e: SyncEpisode) {
        val s = audio.state.value
        val fresh = lib.episode(e.key) ?: e
        _now.value = NowPlaying(fresh, s.playing, audio.position(), duration(fresh), s.speed, s.error)
    }

    private suspend fun tick() {
        while (scope.isActive) {
            delay(500)
            val e = _now.value.episode ?: continue
            val s = audio.state.value
            if (s.ended && !handledEnd) {
                handledEnd = true
                finish(e, completed = true)
                continue
            }
            // Stopped by itself without reaching the end (the stream broke off): keep the place.
            if (wasPlaying && !s.playing && !s.ended && s.error != null) {
                lib.savePosition(e.key, s.positionMs)
                lib.log(e.key, "PAUSE", s.positionMs, speed = s.speed)
                onPause()
            }
            wasPlaying = s.playing
            if (followLibrary(e, s)) continue
            if (ads?.first != e.key || adsVersion != Net.resultsChanged.value) {
                val key = e.key
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { loadAds(key) } }
            }
            if (s.playing) checkAds(e)
            publish(e)
            val now = System.currentTimeMillis()
            if (s.playing && now - lastSaved > 10_000) {
                lastSaved = now
                lib.savePosition(e.key, audio.position())
            }
        }
    }
}
