package app.podcastplayer.playback

import app.podcastplayer.diagnostics.CrashLog
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import app.podcastplayer.R
import app.podcastplayer.widget.PlayerWidgets
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.podcastplayer.MainActivity
import app.podcastplayer.PodcastApp
import androidx.media3.session.CommandButton
import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.ads.AdSkipState
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.rules.Trim
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import java.io.File
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Plays Up Next. The player's playlist mirrors the Up Next table: when the
 * queue changes in the database, the playlist is reconciled around the
 * episode that is playing. Finished episodes are marked played and leave the queue.
 *
 * Every play, pause, seek, skip and speed change is logged for statistics.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CrashLog.handler("playback service"))
    private val repo get() = (application as PodcastApp).repository

    private lateinit var exo: ExoPlayer
    private lateinit var player: PodcastForwardingPlayer
    private var session: MediaLibrarySession? = null

    @Volatile private var settings = AppSettings()
    private var currentEpisodeId: Long? = null
    private var pausedAt: Long = 0
    private var sleepJob: Job? = null
    private var sleepAt: Long = 0
    private var pendingSeekType: PlaybackEventType? = null
    private var carConnected = false
    /** The current podcast's outro trim, in seconds. */
    private var outroSec: Int? = null
    /** Set while the service seeks on its own (resume, intro skip) so it isn't logged as a user seek. */
    private var silentSeek = false
    private var lastFinishedId: Long? = null
    /** Where the episode that just ran to its end stopped (episode id, position), from the player's own report. */
    private var autoEnd: Pair<Long, Long>? = null
    /** The loaded episode's length, as last seen while it played. */
    private var knownDurationMs = 0L
    /** The episode whose outro was already skipped, so pressing play again there lets it play. */
    private var outroDoneFor: Long? = null
    private lateinit var routes: AudioRoutes
    private lateinit var volumeKeeper: VolumeKeeper
    /** Volume boost, voice clarity and mono. */
    private val speechProcessor = SpeechAudioProcessor()

    // Ads in the current episode (detected from its transcript or chapters).
    private val currentIdFlow = MutableStateFlow<Long?>(null)
    private var adState = AdSkipState(emptyList(), autoSkip = false)
    private var autoSkipAds = false
    /** Transcript-detected ads only match the downloaded file, so streams use chapter ads only. */
    private var playingLocalFile = false
    private var offeredAd: AdSegment? = null
    private var skippedAd: AdSegment? = null
    private var skippedAdAt = 0L

    override fun onCreate() {
        super.onCreate()
        settings = runBlocking { repo.settings.current() }

        routes = AudioRoutes(this)
        volumeKeeper = VolumeKeeper(
            context = this,
            scope = scope,
            store = repo.deviceVolumes,
            routes = routes,
            enabled = { settings.rememberDeviceVolume },
            carConnected = { carConnected },
            onOutputChanged = { _, _ -> if (exo.isPlaying) log(PlaybackEventType.OUTPUT_CHANGED) },
        )

        speechProcessor.effects = settings.effects
        // Audio only: one audio renderer whose sink runs the speech effects.
        val renderers = RenderersFactory { handler, _, audioListener, _, _ ->
            val sink = DefaultAudioSink.Builder(this)
                .setAudioProcessors(arrayOf(speechProcessor))
                .build()
            arrayOf(MediaCodecAudioRenderer(this, MediaCodecSelector.DEFAULT, handler, audioListener, sink))
        }
        exo = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones disconnect
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo.skipSilenceEnabled = settings.skipSilence
        exo.addListener(Listener())

        player = PodcastForwardingPlayer(exo)

        val activityIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(activityIntent)
            .build()

        scope.launch {
            repo.settings.flow.collect { s ->
                val skipChanged = s.skipAdsEverywhere != settings.skipAdsEverywhere
                settings = s
                if (skipChanged) currentEpisodeId?.let { id ->
                    // The player's Auto-skip toggle: applies to the ad that's coming up, not just the next episode.
                    val podcast = repo.db.episodes().get(id)?.let { repo.db.podcasts().get(it.podcastId) }
                    autoSkipAds = podcast?.autoSkipAds == true || s.skipAdsEverywhere
                    adState.autoSkip = autoSkipAds
                }
                exo.skipSilenceEnabled = s.skipSilence
                speechProcessor.effects = s.effects
            }
        }
        scope.launch {
            repo.db.queue().observeIds().distinctUntilChanged().collect {
                // One failed pass mustn't stop the player following Up Next for the rest of the session.
                try {
                    reconcile(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashLog.caught("Up Next sync", e)
                }
                updateWidgets()
            }
        }
        scope.launch { savePositionLoop() }
        scope.launch { tickLoop() }
        scope.launch { observeAds() }
        scope.launch { observeSpeed() }

        volumeKeeper.start()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!exo.playWhenReady || exo.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        volumeKeeper.stop()
        // On the app's scope: this service's own scope is cancelled a few lines down, before a save could run.
        saveCurrentPosition((application as PodcastApp).appScope)
        PlayerWidgets.saveState(this, currentEpisodeId, false, exo.currentPosition, exo.duration, offeredAd != null)
        PlayerWidgets.requestUpdate(this)
        session?.release()
        exo.release()
        scope.cancel()
        super.onDestroy()
    }

    // ---------- Queue mirroring ----------

    /** Loads [ids] as playable items, in order, with one query. */
    private suspend fun playables(ids: List<Long>): List<MediaItem> {
        if (ids.isEmpty()) return emptyList()
        val byId = ids.chunked(500).flatMap { repo.db.episodes().withPodcastByIds(it) }.associateBy { it.episode.id }
        return ids.mapNotNull { byId[it] }.map(MediaItems::playable)
    }

    private suspend fun reconcile(queue: List<Long>) {
        // Loading episodes suspends, and the player can move on meanwhile: go round again if it did.
        repeat(3) {
            val currentId = exo.currentMediaItem?.mediaId?.toLongOrNull()
            val playlistIds = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaId.toLong() }

            // Nothing loaded, or what's loaded has finished and left Up Next while not playing:
            // load Up Next from its head, so "play" starts the next episode and not the finished one again.
            val finishedAndGone = currentId != null && currentId !in queue &&
                (exo.playbackState == Player.STATE_ENDED || (currentId == lastFinishedId && !exo.playWhenReady))
            if (currentId == null || finishedAndGone) {
                if (queue.isEmpty()) return
                val first = repo.db.episodes().get(queue.first()) ?: return
                val items = playables(queue)
                if (exo.currentMediaItem?.mediaId?.toLongOrNull() != currentId) return@repeat
                // An episode added after everything finished waits for "play"; it doesn't start by itself.
                if (finishedAndGone) exo.pause()
                exo.setMediaItems(items, 0, if (first.played) 0 else first.positionMs)
                exo.prepare()
                return
            }

            val desired = if (currentId in queue) queue else listOf(currentId) + queue
            if (desired == playlistIds) return

            val idx = desired.indexOf(currentId)
            val before = playables(desired.subList(0, idx))
            val after = playables(desired.subList(idx + 1, desired.size))
            if (exo.currentMediaItem?.mediaId?.toLongOrNull() != currentId) return@repeat

            val cur = exo.currentMediaItemIndex
            if (cur + 1 < exo.mediaItemCount) exo.removeMediaItems(cur + 1, exo.mediaItemCount)
            if (cur > 0) exo.removeMediaItems(0, cur)
            exo.addMediaItems(after)
            exo.addMediaItems(0, before)
            return
        }
    }

    private suspend fun resolveQueueFrom(episodeId: Long): MediaSession.MediaItemsWithStartPosition {
        val queue = repo.db.queue().ids().let { q -> if (episodeId in q) q else listOf(episodeId) + q }
        val byId = queue.chunked(500).flatMap { repo.db.episodes().withPodcastByIds(it) }.associateBy { it.episode.id }
        val items = queue.mapNotNull { byId[it] }
        val start = items.indexOfFirst { it.episode.id == episodeId }.coerceAtLeast(0)
        val startPos = items.getOrNull(start)?.episode?.let { if (it.played) 0 else it.positionMs } ?: 0
        return MediaSession.MediaItemsWithStartPosition(items.map(MediaItems::playable), start, startPos)
    }

    // ---------- Listening state ----------

    private suspend fun savePositionLoop() {
        while (scope.isActive) {
            delay(10_000)
            if (exo.isPlaying) saveCurrentPosition()
        }
    }

    private fun saveCurrentPosition(on: CoroutineScope = scope) {
        val id = exo.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (id == lastFinishedId) return
        val pos = exo.currentPosition
        val repo = repo
        on.launch(Dispatchers.IO) { repo.db.episodes().savePosition(id, pos, System.currentTimeMillis()) }
    }

    private fun log(type: PlaybackEventType, episodeId: Long? = currentEpisodeId, pos: Long = exo.currentPosition, to: Long? = null) {
        val id = episodeId ?: return
        val speed = exo.playbackParameters.speed
        val device = routes.current(carConnected)
        // Stamped now: the save runs in the background, and events are ordered by this time.
        val at = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) { repo.log(id, type, pos, to, speed, device.kind, device.name, at) }
    }

    /** [endPositionMs] is where [id] stopped playing; the player may already be on the next episode. */
    private fun finishEpisode(id: Long, endPositionMs: Long) {
        lastFinishedId = id
        log(PlaybackEventType.COMPLETED, id, pos = endPositionMs.coerceAtLeast(0))
        scope.launch(Dispatchers.IO) {
            repo.db.episodes().setPlayed(listOf(id), true, System.currentTimeMillis())
            repo.finished(listOf(id))
        }
    }

    /**
     * Starts a newly loaded episode in the right place: where it was left (unless finished),
     * and past the podcast's intro. Also picks up the podcast's speed and outro trim.
     */
    private suspend fun startEpisode(episodeId: Long) {
        val ep = repo.db.episodes().get(episodeId) ?: return
        val podcast = repo.db.podcasts().get(ep.podcastId)
        val speed = podcast?.speed ?: settings.defaultSpeed
        if (exo.playbackParameters.speed != speed) exo.playbackParameters = PlaybackParameters(speed)
        outroSec = podcast?.trimOutroSec
        autoSkipAds = podcast?.autoSkipAds == true || settings.skipAdsEverywhere
        playingLocalFile = ep.downloadState == DownloadState.DONE && ep.downloadPath?.let { File(it).exists() } == true
        // Measure the episode's sound (loudness, tone, voices) for the player's graph, once per download.
        if (playingLocalFile && !repo.sound.has(episodeId)) {
            scope.launch { runCatching { repo.sound.measure(episodeId) } }
        }
        if (settings.detectAds && repo.db.ads().forEpisode(episodeId).isEmpty()) {
            scope.launch(Dispatchers.IO) { runCatching { repo.transcripts.detectAds(episodeId) } }
        }

        val saved = if (ep.played) 0 else ep.positionMs
        val target = Trim.startPosition(saved, podcast?.trimIntroSec)
        if (exo.currentMediaItem?.mediaId != episodeId.toString()) return
        if (exo.currentPosition < target - 1000) {
            if (target > saved) {
                pendingSeekType = PlaybackEventType.SKIP_INTRO
            } else {
                silentSeek = true
            }
            exo.seekTo(target)
        }
    }

    /** Every second while playing: the podcast's outro trim, and ads. */
    private suspend fun tickLoop() {
        var ticks = 0
        while (scope.isActive) {
            delay(1000)
            if (!exo.isPlaying) continue
            if (++ticks % 30 == 0) updateWidgets()
            val id = currentEpisodeId ?: continue
            exo.duration.takeIf { it > 0 }?.let { knownDurationMs = it }
            if (id != outroDoneFor && Trim.inOutro(exo.currentPosition, exo.duration, outroSec)) {
                outro(id)
                continue
            }
            checkAds(id)
        }
    }

    /** Moves on when playback reaches the podcast's outro. */
    private fun outro(id: Long) {
        outroDoneFor = id
        log(PlaybackEventType.SKIP_OUTRO, id, to = exo.duration)
        // Listening stopped here, not at the very end: the skipped outro isn't counted as heard.
        finishEpisode(id, exo.currentPosition)
        when {
            sleepAt == END_OF_EPISODE -> {
                exo.pause()
                clearSleepTimer()
                log(PlaybackEventType.SLEEP_TIMER_STOP, id)
                if (exo.hasNextMediaItem()) exo.seekToNextMediaItem()
            }
            exo.hasNextMediaItem() -> exo.seekToNextMediaItem()
            else -> exo.pause()
        }
    }

    // ---------- Ads ----------

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observeAds() {
        currentIdFlow
            .flatMapLatest { id -> if (id == null) emptyFlow() else repo.db.ads().observe(id) }
            .collect { rows ->
                val segments = rows
                    .filter { settings.detectAds && (playingLocalFile || it.source == AdDetector.SOURCE_CHAPTER) }
                    .map { AdSegment(it.startMs, it.endMs, it.source, it.confidence) }
                adState = AdSkipState(segments, autoSkipAds)
                offeredAd = null
                publishExtras()
            }
    }

    /**
     * Keeps the current episode at its podcast's speed, or the default speed, when either setting
     * changes while it's loaded (for example the default is changed in Settings mid-episode).
     * A speed picked by hand in the player stays until one of those settings changes again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observeSpeed() {
        currentIdFlow
            .flatMapLatest { id ->
                if (id == null) {
                    emptyFlow()
                } else {
                    flow {
                        val podcastId = repo.db.episodes().get(id)?.podcastId
                        val podcast = podcastId?.let { repo.db.podcasts().observe(it) } ?: flowOf(null)
                        emitAll(combine(podcast, repo.settings.flow) { p, s -> id to (p?.speed ?: s.defaultSpeed) })
                    }
                }
            }
            .distinctUntilChanged()
            .collect { (id, speed) ->
                if (currentEpisodeId == id && exo.playbackParameters.speed != speed) {
                    exo.playbackParameters = PlaybackParameters(speed)
                }
            }
    }

    private fun checkAds(id: Long) {
        when (val action = adState.check(exo.currentPosition)) {
            is AdSkipState.Action.AutoSkip -> {
                val ad = action.segment
                log(PlaybackEventType.AD_AUTO_SKIPPED, id, to = ad.endMs)
                silentSeek = true
                exo.seekTo(ad.endMs)
                skippedAd = ad
                skippedAdAt = System.currentTimeMillis()
                offeredAd = null
                publishExtras()
            }
            is AdSkipState.Action.Offer -> if (offeredAd != action.segment) {
                offeredAd = action.segment
                publishExtras()
            }
            AdSkipState.Action.None -> if (offeredAd != null) {
                offeredAd = null
                publishExtras()
            }
        }
    }

    /** "Skip ad": past the whole ad break if one is playing, otherwise a fixed jump. */
    private fun skipAd() {
        pendingSeekType = PlaybackEventType.SKIP_AD
        val d = exo.duration
        val ad = adState.breakAt(exo.currentPosition)
        val target = ad?.endMs ?: (exo.currentPosition + settings.adSkipSeconds * 1000L)
        exo.seekTo(if (d != C.TIME_UNSET && d > 0) target.coerceAtMost(d - 1000) else target)
        offeredAd = null
        publishExtras()
    }

    private fun undoAdSkip() {
        val ad = skippedAd ?: return
        adState.undo(ad)
        currentEpisodeId?.let { id -> scope.launch { runCatching { repo.transcripts.noteUndo(id, ad) } } }
        log(PlaybackEventType.AD_SKIP_UNDONE, pos = exo.currentPosition, to = ad.startMs)
        silentSeek = true
        exo.seekTo(ad.startMs)
        skippedAd = null
        skippedAdAt = 0
        publishExtras()
    }

    private inner class Listener : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val previous = currentEpisodeId
            val newId = mediaItem?.mediaId?.toLongOrNull()
            if (previous != null && previous != newId && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                // The player is already on the next episode here, so its position and length are the
                // new episode's: use where the old one actually ended.
                finishEpisode(previous, autoEnd?.takeIf { it.first == previous }?.second ?: knownDurationMs)
                if (sleepAt == END_OF_EPISODE) {
                    exo.pause()
                    clearSleepTimer()
                    log(PlaybackEventType.SLEEP_TIMER_STOP, newId)
                }
            }
            currentEpisodeId = newId
            repo.nowPlayingId = newId
            updateWidgets()
            if (newId != previous) {
                autoEnd = null
                knownDurationMs = 0
                outroDoneFor = null
                // "Rewind a little after a long pause" is about the episode that was paused, not a new one.
                pausedAt = 0
                offeredAd = null
                skippedAd = null
                skippedAdAt = 0
                adState = AdSkipState(emptyList(), autoSkip = false)
                publishExtras()
            }
            if (newId != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                val continuing = newId != previous && exo.playWhenReady
                scope.launch {
                    // Whatever is playing heads Up Next; the episode it interrupted comes next.
                    if (newId != previous) repo.pinToTopOfUpNext(newId)
                    startEpisode(newId)
                    // Ads load after the episode's settings, so the right skip mode applies.
                    currentIdFlow.value = newId
                    // Moving straight on to another episode doesn't toggle play/pause, so mark
                    // where listening to this one starts (after any resume position or intro trim).
                    if (continuing && exo.playWhenReady && currentEpisodeId == newId) log(PlaybackEventType.PLAY, newId)
                }
            } else if (newId == null) {
                currentIdFlow.value = null
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                currentEpisodeId?.let { finishEpisode(it, exo.duration.takeIf { d -> d > 0 } ?: exo.currentPosition) }
                if (sleepAt == END_OF_EPISODE) clearSleepTimer()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            CrashLog.set("playing", isPlaying)
            updateWidgets()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                lastFinishedId = null
                volumeKeeper.onPlay()
                log(PlaybackEventType.PLAY)
            } else {
                pausedAt = System.currentTimeMillis()
                saveCurrentPosition()
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) log(PlaybackEventType.PAUSE)
                // Let the PC player know where you stopped.
                if (app.podcastplayer.export.PhoneSync.enabled(settings.export)) app.podcastplayer.export.PcHelper.runNow(this@PlaybackService)
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val oldId = old.mediaItem?.mediaId?.toLongOrNull()
            val newId = new.mediaItem?.mediaId?.toLongOrNull()
            if (oldId != null && oldId != newId && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                autoEnd = oldId to old.positionMs
            }
            if (oldId != null && oldId != newId && reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION && oldId != lastFinishedId) {
                // Leaving an episode part-way: remember where, under that episode's id.
                val pos = old.positionMs
                scope.launch(Dispatchers.IO) { repo.db.episodes().savePosition(oldId, pos, System.currentTimeMillis()) }
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK && oldId == newId && !silentSeek) {
                val type = pendingSeekType ?: PlaybackEventType.SEEK
                log(type, pos = old.positionMs, to = new.positionMs)
                // A hand skip past ad-sounding talk teaches the show's ad memory.
                if (oldId != null && playingLocalFile && new.positionMs > old.positionMs &&
                    (type == PlaybackEventType.SKIP_FORWARD || type == PlaybackEventType.SEEK)
                ) {
                    val from = old.positionMs
                    val to = new.positionMs
                    scope.launch { runCatching { repo.transcripts.noteSkip(oldId, from, to) } }
                }
            }
            pendingSeekType = null
            silentSeek = false
        }

        override fun onPlaybackParametersChanged(params: PlaybackParameters) {
            log(PlaybackEventType.SPEED_CHANGE)
        }
    }

    // ---------- Sleep timer ----------

    private fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        when {
            minutes == Commands.SLEEP_END_OF_EPISODE -> sleepAt = END_OF_EPISODE
            minutes <= 0 -> sleepAt = 0
            else -> {
                sleepAt = System.currentTimeMillis() + minutes * 60_000L
                sleepJob = scope.launch {
                    delay(minutes * 60_000L)
                    exo.pause()
                    log(PlaybackEventType.SLEEP_TIMER_STOP)
                    clearSleepTimer()
                }
            }
        }
        publishExtras()
    }

    private fun clearSleepTimer() {
        sleepJob?.cancel()
        sleepAt = 0
        publishExtras()
    }

    private fun publishExtras() {
        val s = session ?: return
        s.setSessionExtras(
            Bundle().apply {
                putLong(Commands.EXTRA_SLEEP_AT, if (sleepAt > 0) sleepAt else 0)
                putBoolean(Commands.EXTRA_SLEEP_END_OF_EPISODE, sleepAt == END_OF_EPISODE)
                putLong(Commands.EXTRA_AD_START, offeredAd?.startMs ?: 0)
                putLong(Commands.EXTRA_AD_END, offeredAd?.endMs ?: 0)
                putLong(Commands.EXTRA_SKIPPED_AD_START, skippedAd?.startMs ?: 0)
                putLong(Commands.EXTRA_SKIPPED_AD_END, skippedAd?.endMs ?: 0)
                putLong(Commands.EXTRA_SKIPPED_AD_AT, skippedAdAt)
            }
        )
        // The notification, lock screen, car and watch get "Clip" (the last 30 seconds),
        // and "Skip ad" while an ad plays.
        val clip = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_w_clip)
            .setDisplayName("Clip last 30 seconds")
            .setSessionCommand(Commands.clipLast)
            .build()
        val buttons = if (offeredAd != null) listOf(
            CommandButton.Builder(CommandButton.ICON_FAST_FORWARD)
                .setDisplayName("Skip ad")
                .setSessionCommand(Commands.skipAd)
                .build(),
            clip,
        ) else listOf(clip)
        s.setMediaButtonPreferences(buttons)
        updateWidgets()
    }

    // ---------- Widgets and clips ----------

    private var lastWidgetUpdate = 0L

    /** Tells the home-screen widgets what's playing; throttled so a burst of events is one redraw. */
    private fun updateWidgets() {
        if (!::exo.isInitialized) return
        PlayerWidgets.saveState(this, currentEpisodeId, exo.isPlaying || exo.playWhenReady, exo.currentPosition, exo.duration, offeredAd != null, exo.playbackParameters.speed)
        val now = System.currentTimeMillis()
        if (now - lastWidgetUpdate < 700) {
            scope.launch {
                delay(800)
                if (System.currentTimeMillis() - lastWidgetUpdate >= 700) {
                    lastWidgetUpdate = System.currentTimeMillis()
                    PlayerWidgets.requestUpdate(this@PlaybackService)
                }
            }
            return
        }
        lastWidgetUpdate = now
        PlayerWidgets.requestUpdate(this)
    }

    /** Saves the last [seconds] heard as a clip, from the notification, car, watch or widget. */
    private fun clipLast(seconds: Int) {
        val id = currentEpisodeId ?: return
        val end = exo.currentPosition
        val start = (end - seconds * 1000L).coerceAtLeast(0)
        scope.launch {
            val saved = runCatching { repo.clips.save(id, start, end) }.getOrNull()
            val msg = when {
                saved == null -> "Couldn't save the clip"
                saved.audioSaved -> "Clip saved"
                else -> "Clip saved (text and times only)"
            }
            Toast.makeText(this@PlaybackService, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Player wrapper ----------

    /**
     * Headset, car and notification "next / previous" skip within the episode, as
     * podcast listeners expect. Skip lengths follow the settings. Resuming after a
     * long pause rewinds a few seconds.
     */
    private inner class PodcastForwardingPlayer(p: ExoPlayer) : ForwardingPlayer(p) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_FORWARD)
                .add(Player.COMMAND_SEEK_BACK)
                .build()

        override fun isCommandAvailable(command: Int): Boolean =
            command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                command == Player.COMMAND_SEEK_FORWARD || command == Player.COMMAND_SEEK_BACK ||
                super.isCommandAvailable(command)

        override fun getSeekBackIncrement(): Long = settings.skipBackSeconds * 1000L
        override fun getSeekForwardIncrement(): Long = settings.skipForwardSeconds * 1000L

        override fun seekBack() {
            pendingSeekType = PlaybackEventType.SKIP_BACK
            seekTo((currentPosition - seekBackIncrement).coerceAtLeast(0))
        }

        override fun seekForward() {
            pendingSeekType = PlaybackEventType.SKIP_FORWARD
            val d = duration
            val target = currentPosition + seekForwardIncrement
            seekTo(if (d != C.TIME_UNSET && d > 0) target.coerceAtMost(d - 1000) else target)
        }

        override fun seekToNext() = seekForward()
        override fun seekToPrevious() = seekBack()

        override fun play() {
            if (settings.rewindOnResume && pausedAt > 0) {
                val away = System.currentTimeMillis() - pausedAt
                val rewind = when {
                    away > 60 * 60_000L -> 10_000L
                    away > 5 * 60_000L -> 3_000L
                    else -> 0L
                }
                if (rewind > 0) seekTo((currentPosition - rewind).coerceAtLeast(0))
            }
            super.play()
        }
    }

    // ---------- Session / Android Auto ----------

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.packageName == "com.google.android.projection.gearhead") carConnected = true
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .apply { Commands.all.forEach { add(it) } }
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            if (controller.packageName == "com.google.android.projection.gearhead") carConnected = false
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                Commands.SLEEP -> setSleepTimer(args.getInt(Commands.ARG_MINUTES, 0))
                Commands.SKIP_AD -> skipAd()
                Commands.UNDO_AD_SKIP -> undoAdSkip()
                Commands.CLIP_LAST -> clipLast(args.getInt(Commands.ARG_SECONDS, 30))
                Commands.NEXT_EPISODE -> {
                    currentEpisodeId?.let { id ->
                        log(PlaybackEventType.REMOVED_FROM_UP_NEXT, id)
                        scope.launch { repo.removeFromUpNext(listOf(id), logRemoval = false) }
                    }
                    if (exo.hasNextMediaItem()) exo.seekToNextMediaItem() else exo.stop()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(MediaItems.folder(MediaItems.ROOT, "PodcastPlayer"), params))

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            val id = mediaId.toLongOrNull()
            val e = id?.let { repo.db.episodes().getWithPodcast(it) }
            if (e != null) LibraryResult.ofItem(MediaItems.playable(e), null)
            else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items: List<MediaItem> = when (parentId) {
                MediaItems.ROOT -> listOf(
                    MediaItems.folder(MediaItems.UP_NEXT, "Up Next"),
                    MediaItems.folder(MediaItems.LATEST, "New episodes"),
                    MediaItems.folder(MediaItems.PLAYLISTS, "Playlists"),
                    MediaItems.folder(MediaItems.DOWNLOADED, "Downloaded"),
                )
                MediaItems.PLAYLISTS -> repo.db.playlists().all().map { MediaItems.folder(MediaItems.playlistId(it.id), it.name) }
                MediaItems.UP_NEXT -> playables(repo.db.queue().ids())
                MediaItems.LATEST -> repo.db.episodes().latest(50).filter { !it.episode.played }.map(MediaItems::playable)
                MediaItems.DOWNLOADED -> repo.db.episodes().downloaded().map(MediaItems::playable)
                else -> MediaItems.parsePlaylistId(parentId)?.let { id -> playlistItems(id) }.orEmpty()
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = scope.future {
            playables(mediaItems.mapNotNull { it.mediaId.toLongOrNull() })
        }

        /** Choosing one episode (from the app or the car) plays Up Next from that episode. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val id = mediaItems.getOrNull(startIndex.coerceAtLeast(0))?.mediaId?.toLongOrNull()
                ?: mediaItems.firstOrNull()?.mediaId?.toLongOrNull()
            if (id == null) {
                MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
            } else {
                if (id !in repo.db.queue().ids()) repo.addToUpNext(listOf(id), playNext = true, currentId = currentEpisodeId)
                resolveQueueFrom(id)
            }
        }

        /** Bluetooth "play" with nothing loaded resumes the head of Up Next. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val head = repo.db.queue().ids().firstOrNull()
            if (head == null) MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0) else resolveQueueFrom(head)
        }
    }

    private suspend fun playlistItems(id: Long): List<MediaItem> {
        val p = repo.db.playlists().get(id) ?: return emptyList()
        val episodes = if (p.smart) {
            repo.evaluate(repo.queryOf(p)).take(100)
        } else {
            val ids = repo.db.playlists().entries(id).map { it.episodeId }
            val byId = repo.db.episodes().withPodcastByIds(ids).associateBy { it.episode.id }
            ids.mapNotNull { byId[it] }
        }
        return episodes.map(MediaItems::playable)
    }

    private companion object {
        const val END_OF_EPISODE = -1L
    }
}
