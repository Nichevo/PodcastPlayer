package app.podcastplayer.playback

import app.podcastplayer.diagnostics.CrashLog
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.podcastplayer.MainActivity
import app.podcastplayer.PodcastApp
import app.podcastplayer.books.BookSources
import app.podcastplayer.books.BookStore
import app.podcastplayer.books.bookId
import app.podcastplayer.core.books.BookMeter
import app.podcastplayer.core.books.BookShelf
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.BookSync
import app.podcastplayer.core.sync.SyncFiles
import androidx.media3.session.CommandButton
import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.ads.AdSkipState
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.rules.Trim
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.Http
import app.podcastplayer.data.Repository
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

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
    private val books get() = (application as PodcastApp).books

    private lateinit var exo: ExoPlayer
    private lateinit var player: PodcastForwardingPlayer
    private var session: MediaLibrarySession? = null

    @Volatile private var settings = AppSettings()
    private var currentEpisodeId: Long? = null
    /** The audiobook that's loaded. Then the playlist is that book alone, and Up Next waits. */
    private var currentBookId: String? = null
    private val bookMeter = BookMeter()
    private var meteredBook: String? = null
    /** Where a sleep timer set to "end of chapter" stops the book. */
    private var sleepChapterEndMs = 0L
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
    /**
     * Something was heard (or the place was moved by hand) since the position was last saved. An
     * episode that only sat paused is not saved again: that would stamp its old place with the
     * current time, and it would win over newer listening on the PC.
     */
    private var heardSinceSave = false
    /** The episode whose outro was already skipped, so pressing play again there lets it play. */
    private var outroDoneFor: Long? = null
    private lateinit var routes: AudioRoutes
    private lateinit var volumeKeeper: VolumeKeeper
    /** Volume boost, voice clarity and mono. */
    private val speechProcessor = SpeechAudioProcessor()

    // Ads in the current episode (detected from its transcript or chapters).
    private data class Loaded(val episodeId: Long, val localFile: Boolean)
    private val loadedFlow = MutableStateFlow<Loaded?>(null)
    private var adState = AdSkipState(emptyList(), autoSkip = false)
    private var autoSkipAds = false
    /** The loaded audio is the downloaded file. Transcript-detected ads only match that, so streams use chapter ads only. */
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
        // Publishers send streams through several addresses, some of them plain http in between.
        val http = DefaultHttpDataSource.Factory().setUserAgent(Http.userAgent).setAllowCrossProtocolRedirects(true)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)).setLoadErrorHandlingPolicy(PatientLoading())
        exo = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(BookSources(sources, books))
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
                    useDownloadedFiles()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashLog.caught("Up Next sync", e)
                }
                updateWidgets()
            }
        }
        scope.launch {
            repo.db.queue().observeFiles().distinctUntilChanged().collect { rows ->
                files = rows.mapNotNull { r -> r.path?.let { r.episodeId to it } }.toMap()
                useDownloadedFiles()
            }
        }
        scope.launch { repo.movedElsewhere.collect { followOtherDevice(it) } }
        scope.launch { books.movedElsewhere.collect { followPcInBook(it) } }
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
        PlayerWidgets.saveState(this, currentEpisodeId, false, exo.currentPosition, exo.duration, offeredAd != null, bookId = currentBookId)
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
        books.ready()
        // The service starts with what was playing last, also when that was a book.
        if (exo.mediaItemCount == 0) books.last?.let { id ->
            val item = books.playable(id) ?: return@let
            exo.setMediaItem(item, books.startAt(id))
            exo.prepare()
        }
        // Loading episodes suspends, and the player can move on meanwhile: go round again if it did.
        repeat(3) {
            if (exo.currentMediaItem?.bookId != null) return
            val currentId = exo.currentMediaItem?.mediaId?.toLongOrNull()
            val playlistIds = (0 until exo.mediaItemCount).mapNotNull { exo.getMediaItemAt(it).mediaId.toLongOrNull() }

            // Nothing loaded, or what's loaded has finished and left Up Next while not playing:
            // load Up Next from its head, so "play" starts the next episode and not the finished one again.
            val finishedAndGone = currentId != null && currentId !in queue &&
                (exo.playbackState == Player.STATE_ENDED || (currentId == lastFinishedId && !exo.playWhenReady))
            if (currentId == null || finishedAndGone) {
                if (queue.isEmpty()) return
                val first = repo.db.episodes().get(queue.first()) ?: return
                val items = playables(queue)
                if (exo.currentMediaItem?.bookId != null || exo.currentMediaItem?.mediaId?.toLongOrNull() != currentId) return@repeat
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

    /** Up Next episodes that are downloaded, and where. */
    private var files: Map<Long, String> = emptyMap()

    private fun localPath(item: MediaItem): String? =
        item.localConfiguration?.uri?.takeIf { it.scheme == "file" }?.path

    /**
     * Playlist items are made when an episode is queued, often before it's downloaded. Once the
     * file is there (or was deleted), the item is replaced so playback uses it: no data, and ads
     * found in the file are at the right times. The loaded episode only changes while paused.
     */
    private suspend fun useDownloadedFiles() {
        fun outdated(item: MediaItem): Boolean {
            val id = item.mediaId.toLongOrNull() ?: return false
            return localPath(item) != files[id]
        }
        val ids = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it) }.filter(::outdated).mapNotNull { it.mediaId.toLongOrNull() }
        if (ids.isEmpty()) return
        val fresh = playables(ids).associateBy { it.mediaId }
        for (i in 0 until exo.mediaItemCount) {
            val old = exo.getMediaItemAt(i)
            val new = fresh[old.mediaId] ?: continue
            if (new.localConfiguration?.uri == old.localConfiguration?.uri) continue
            if (i != exo.currentMediaItemIndex) {
                exo.replaceMediaItem(i, new)
            } else if (!exo.playWhenReady && exo.playbackState != Player.STATE_ENDED) {
                val items = (0 until exo.mediaItemCount).map { if (it == i) new else exo.getMediaItemAt(it) }
                exo.setMediaItems(items, i, exo.currentPosition)
            }
        }
    }

    /** The loaded episode was played further, or finished, on the PC: a paused player moves with it. */
    private suspend fun followOtherDevice(m: Repository.MovedElsewhere) {
        if (m.episodeId != currentEpisodeId || exo.playWhenReady) return
        heardSinceSave = false
        if (!m.played) {
            silentSeek = true
            exo.seekTo(m.positionMs)
            updateWidgets()
            return
        }
        // Finished there: on to the next in Up Next, waiting for "play".
        lastFinishedId = m.episodeId
        val queue = repo.db.queue().ids().filter { it != m.episodeId }
        if (exo.playWhenReady || currentEpisodeId != m.episodeId) return
        if (queue.isEmpty()) exo.clearMediaItems() else reconcile(queue)
    }

    /** The loaded book was played further, finished or removed elsewhere: a paused player moves with it. */
    private suspend fun followPcInBook(id: String) {
        if (id != currentBookId || exo.playWhenReady) return
        val s = books.data.value.state(id)
        if (s.status == BookStatus.FINISHED || !books.data.value.wanted(id)) { closeBook(); return }
        heardSinceSave = false
        silentSeek = true
        exo.seekTo(s.positionMs)
        updateWidgets()
    }

    /** Takes the book out of the player and puts Up Next back, waiting for "play". */
    private suspend fun closeBook() {
        val id = currentBookId ?: return
        exo.pause()
        // Stopped in the closing credits: that's finished.
        val length = books.data.value.book(id)?.durationMs ?: 0
        if (BookSync.nearEnd(exo.currentPosition, length)) {
            heardSinceSave = false
            books.change(id) { it.finished(System.currentTimeMillis()) }
        }
        putBookAway()
    }

    private suspend fun putBookAway() {
        exo.clearMediaItems()
        books.setLast(null)
        withContext(Dispatchers.IO) { books.tidy() }
        if (exo.mediaItemCount == 0) reconcile(repo.db.queue().ids())
        if (app.podcastplayer.export.PhoneSync.enabled(settings.export)) app.podcastplayer.export.PcHelper.runNow(this)
    }

    /** The book ran to its end. */
    private fun finishBook(id: String) {
        heardSinceSave = false
        books.change(id) { it.finished(System.currentTimeMillis()) }
        clearSleepTimer()
        scope.launch { putBookAway() }
    }

    private fun bookSpeed(id: String) = books.data.value.state(id).speed ?: settings.defaultSpeed

    private fun saveBook(id: String, positionMs: Long) =
        books.change(id) { it.heard(positionMs, books.data.value.book(id)?.durationMs ?: 0, SyncFiles.DEVICE_PHONE, System.currentTimeMillis()) }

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

    /** Counts listening to a book: every ten seconds, and when it starts or stops. */
    private fun countBook() {
        val id = exo.currentMediaItem?.bookId
        val took = bookMeter.beat(id != null && exo.isPlaying, SystemClock.elapsedRealtime())
        if (took > 0) meteredBook?.let { books.listened(it, took, (took * exo.playbackParameters.speed).toLong()) }
        meteredBook = id
    }

    private fun saveCurrentPosition(on: CoroutineScope = scope) {
        countBook()
        exo.currentMediaItem?.bookId?.let { id ->
            if (!heardSinceSave) return
            heardSinceSave = exo.isPlaying
            saveBook(id, exo.currentPosition)
            return
        }
        val id = exo.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (id == lastFinishedId || !heardSinceSave) return
        heardSinceSave = exo.isPlaying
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
        // What the player really has open: an episode that started streaming stays a stream after its download finishes.
        playingLocalFile = exo.currentMediaItem?.takeIf { it.mediaId == episodeId.toString() }?.let(::localPath) != null
        // Measure the episode's sound (loudness, tone, voices) for the player's graph, once per download.
        if (ep.downloadState == DownloadState.DONE && ep.downloadPath?.let { File(it).exists() } == true) repo.sound.measureLater(episodeId)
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
            if (currentBookId != null && sleepAt == END_OF_EPISODE && exo.currentPosition >= sleepChapterEndMs) {
                exo.pause()
                clearSleepTimer()
            }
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
        val marking = repo.settings.flow.map { it.detectAds }.distinctUntilChanged()
        loadedFlow
            .flatMapLatest { l ->
                if (l == null) emptyFlow()
                else combine(repo.db.ads().observe(l.episodeId), marking) { rows, on -> l to rows.takeIf { on }.orEmpty() }
            }
            .collect { (loaded, rows) ->
                if (loaded.episodeId != currentEpisodeId) return@collect
                val segments = rows
                    .filter { loaded.localFile || it.source == AdDetector.SOURCE_CHAPTER }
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
        loadedFlow
            .map { it?.episodeId }
            .distinctUntilChanged()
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
            val book = mediaItem?.bookId
            val otherBook = book != currentBookId
            if (previous != null && previous != newId && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                // The player is already on the next episode here, so its position and length are the
                // new episode's: use where the old one actually ended.
                finishEpisode(previous, autoEnd?.takeIf { it.first == previous }?.second ?: knownDurationMs)
                if (sleepAt == END_OF_EPISODE) {
                    heardSinceSave = false // nothing of the next episode was heard
                    exo.pause()
                    clearSleepTimer()
                    log(PlaybackEventType.SLEEP_TIMER_STOP, newId)
                }
            }
            // An episode finished a moment ago and started again counts as playing: its place is saved again.
            if (newId != previous && newId == lastFinishedId) lastFinishedId = null
            currentEpisodeId = newId
            currentBookId = book
            repo.nowPlayingId = newId
            updateWidgets()
            if (otherBook) {
                // Not when the player is just empty for a moment.
                if (mediaItem != null) books.setLast(book)
                if (sleepAt == END_OF_EPISODE) sleepAt = 0
                book?.let { exo.playbackParameters = PlaybackParameters(bookSpeed(it)) }
            }
            if (newId != previous || otherBook) {
                autoEnd = null
                knownDurationMs = 0
                outroDoneFor = null
                // "Rewind a little after a long pause" is about the episode that was paused, not a new one.
                pausedAt = 0
                offeredAd = null
                skippedAd = null
                skippedAdAt = 0
                adState = AdSkipState(emptyList(), autoSkip = false)
                loadedFlow.value = null
                publishExtras()
            }
            if (newId != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                val continuing = newId != previous && exo.playWhenReady
                scope.launch {
                    // Whatever is playing heads Up Next; the episode it interrupted comes next.
                    if (newId != previous) repo.pinToTopOfUpNext(newId)
                    startEpisode(newId)
                    // Ads load after the episode's settings, so the right skip mode applies.
                    if (currentEpisodeId == newId) loadedFlow.value = Loaded(newId, playingLocalFile)
                    // Moving straight on to another episode doesn't toggle play/pause, so mark
                    // where listening to this one starts (after any resume position or intro trim).
                    if (continuing && exo.playWhenReady && currentEpisodeId == newId) log(PlaybackEventType.PLAY, newId)
                }
            } else if (newId == null) {
                loadedFlow.value = null
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                currentBookId?.let(::finishBook)
                currentEpisodeId?.let { finishEpisode(it, exo.duration.takeIf { d -> d > 0 } ?: exo.currentPosition) }
                if (sleepAt == END_OF_EPISODE) clearSleepTimer()
                // Nothing left to play: without this the player still counts as playing, on the widget too.
                exo.pause()
            }
        }

        /** It can't go on: no connection for a while, or the audio is damaged or gone. Stopped until the next "play". */
        override fun onPlayerError(error: PlaybackException) {
            Log.w("Playback", "Stopped", error)
            if (!exo.playWhenReady) return
            // Saves the place, and the listening ends here in the log.
            exo.pause()
            val why = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "no connection"
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "the audio isn't available"
                else -> "the audio couldn't be read"
            }
            Toast.makeText(this@PlaybackService, "Playback stopped: $why", Toast.LENGTH_LONG).show()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            CrashLog.set("playing", isPlaying)
            countBook()
            if (isPlaying) heardSinceSave = true
            updateWidgets()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                // The last episode ran out and "play" starts it over: it's being listened to again.
                currentEpisodeId?.takeIf { it == lastFinishedId && exo.currentPosition < 1000 }?.let { id -> scope.launch { repo.startOver(id) } }
                lastFinishedId = null
                // The timer stands still while the phone sleeps: one that ran out during a long pause is over.
                if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) clearSleepTimer()
                volumeKeeper.onPlay()
                log(PlaybackEventType.PLAY)
            } else {
                pausedAt = System.currentTimeMillis()
                saveCurrentPosition()
                // At the very end the listening is over already.
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && exo.playbackState != Player.STATE_ENDED) log(PlaybackEventType.PAUSE)
                // A download that finished while this was streaming can be used from here on.
                scope.launch { useDownloadedFiles() }
                // Let the PC player know where you stopped.
                if (app.podcastplayer.export.PhoneSync.enabled(settings.export)) app.podcastplayer.export.PcHelper.runNow(this@PlaybackService)
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val oldId = old.mediaItem?.mediaId?.toLongOrNull()
            val newId = new.mediaItem?.mediaId?.toLongOrNull()
            val oldBook = old.mediaItem?.bookId
            if (oldBook != null && oldBook != new.mediaItem?.bookId && heardSinceSave) saveBook(oldBook, old.positionMs)
            // Straight from an episode to a book: the listening to the episode ends here.
            if (oldId != null && new.mediaItem?.bookId != null && exo.playWhenReady) log(PlaybackEventType.PAUSE, oldId, pos = old.positionMs)
            if (oldId != null && oldId != newId && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                autoEnd = oldId to old.positionMs
            }
            if (oldId != null && oldId != newId && reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION && oldId != lastFinishedId && heardSinceSave) {
                // Leaving an episode part-way: remember where, under that episode's id.
                val pos = old.positionMs
                scope.launch(Dispatchers.IO) { repo.db.episodes().savePosition(oldId, pos, System.currentTimeMillis()) }
            }
            if (old.mediaItem?.mediaId != new.mediaItem?.mediaId) heardSinceSave = exo.playWhenReady
            if (reason == Player.DISCONTINUITY_REASON_SEEK && oldId == newId && !silentSeek) {
                val type = pendingSeekType ?: PlaybackEventType.SEEK
                log(type, pos = old.positionMs, to = new.positionMs)
                // Moved by hand (not past the intro as the episode loads): worth keeping, also while paused.
                if (type != PlaybackEventType.SKIP_INTRO) {
                    heardSinceSave = true
                    if (!exo.playWhenReady) saveCurrentPosition()
                }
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
            val book = currentBookId ?: return
            if (params.speed != bookSpeed(book)) books.change(book) { it.copy(speed = params.speed, speedAt = System.currentTimeMillis()) }
        }
    }

    // ---------- Sleep timer ----------

    private fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        when {
            minutes == Commands.SLEEP_END_OF_EPISODE -> {
                sleepAt = END_OF_EPISODE
                currentBookId?.let { books.data.value.book(it) }?.let { b -> sleepChapterEndMs = b.chapterEnd(b.chapterAt(exo.currentPosition)) }
            }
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
            .setDisplayName(if (currentBookId != null) "Bookmark" else "Clip last 30 seconds")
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
        PlayerWidgets.saveState(this, currentEpisodeId, exo.isPlaying || exo.playWhenReady, exo.currentPosition, exo.duration, offeredAd != null, exo.playbackParameters.speed, currentBookId)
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
        currentBookId?.let { book ->
            val at = exo.currentPosition
            books.change(book) { it.withMark(at, System.currentTimeMillis()) }
            Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
            return
        }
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
            // Not when it's already playing (a second "play" from a car or headset).
            if (settings.rewindOnResume && pausedAt > 0 && !playWhenReady) {
                val away = System.currentTimeMillis() - pausedAt
                val rewind = when {
                    away > 60 * 60_000L -> 10_000L
                    away > 5 * 60_000L -> 3_000L
                    else -> 0L
                }
                if (rewind > 0) seekTo((currentPosition - rewind).coerceAtLeast(0))
            }
            pausedAt = 0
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
                Commands.CLOSE_BOOK -> scope.launch { closeBook() }
                Commands.BOOK_STATUS -> currentBookId?.let { id ->
                    val status = BookStatus.entries.firstOrNull { it.name == args.getString(Commands.ARG_STATUS) } ?: return@let
                    // What was set by hand counts, not the place it was paused at.
                    heardSinceSave = false
                    exo.pause()
                    books.change(id) { it.with(status, System.currentTimeMillis()) }
                    scope.launch { putBookAway() }
                }
                Commands.CLIP_LAST -> clipLast(args.getInt(Commands.ARG_SECONDS, 30))
                Commands.NEXT_EPISODE -> {
                    currentEpisodeId?.let { id ->
                        log(PlaybackEventType.REMOVED_FROM_UP_NEXT, id)
                        scope.launch { repo.removeFromUpNext(listOf(id), logRemoval = false) }
                    }
                    if (exo.hasNextMediaItem()) {
                        exo.seekToNextMediaItem()
                    } else {
                        // Pause first, so the place is saved and the listening ends in the log.
                        exo.pause()
                        exo.stop()
                    }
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
            BookStore.idOf(mediaId)?.let { b -> books.ready(); books.playable(b) }?.let { return@future LibraryResult.ofItem(it, null) }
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
                MediaItems.ROOT -> listOfNotNull(
                    MediaItems.folder(MediaItems.UP_NEXT, "Up Next"),
                    MediaItems.folder(MediaItems.LATEST, "New episodes"),
                    // A car shows four at the top: with books on the phone, "Downloaded" is under Playlists.
                    if (anyBooks()) MediaItems.folder(MediaItems.BOOKS, "Audiobooks") else null,
                    MediaItems.folder(MediaItems.PLAYLISTS, "Playlists"),
                    if (anyBooks()) null else MediaItems.folder(MediaItems.DOWNLOADED, "Downloaded"),
                )
                MediaItems.BOOKS -> books.data.value.let { d ->
                    BookShelf.arrange(d.books.filter { it.id in d.have }, d.states).flatMap { it.books }.mapNotNull { books.playable(it.id) }
                }
                MediaItems.PLAYLISTS -> listOfNotNull(if (anyBooks()) MediaItems.folder(MediaItems.DOWNLOADED, "Downloaded") else null) +
                    repo.db.playlists().all().map { MediaItems.folder(MediaItems.playlistId(it.id), it.name) }
                MediaItems.UP_NEXT -> playables(repo.db.queue().ids())
                MediaItems.LATEST -> repo.db.episodes().latest(50).filter { !it.episode.played }.map(MediaItems::playable)
                MediaItems.DOWNLOADED -> repo.db.episodes().downloaded().map(MediaItems::playable)
                else -> MediaItems.parsePlaylistId(parentId)?.let { id -> playlistItems(id) }.orEmpty()
            }
            // In Long: "everything" is asked for as one page of Int.MAX_VALUE.
            val from = (page.toLong() * pageSize).coerceAtMost(items.size.toLong())
            val to = (from + pageSize).coerceAtMost(items.size.toLong())
            LibraryResult.ofItemList(ImmutableList.copyOf(items.subList(from.toInt(), to.toInt())), params)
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
            BookStore.idOf(mediaItems.firstOrNull()?.mediaId)?.let { book ->
                books.ready()
                val item = books.playable(book) ?: return@future MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
                return@future MediaSession.MediaItemsWithStartPosition(listOf(item), 0, if (startPositionMs == C.TIME_UNSET) books.startAt(book) else startPositionMs)
            }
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
            books.ready()
            books.last?.let { id -> books.playable(id)?.let { return@future MediaSession.MediaItemsWithStartPosition(listOf(it), 0, books.startAt(id)) } }
            val head = repo.db.queue().ids().firstOrNull()
            if (head == null) MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0) else resolveQueueFrom(head)
        }
    }

    private suspend fun anyBooks(): Boolean {
        books.ready()
        return books.data.value.have.isNotEmpty()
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

    /**
     * Keeps trying to load a stream for a minute or two: a tunnel or a lift shouldn't end playback.
     * An answer that says no (the file is gone) isn't asked for as often.
     */
    private class PatientLoading : DefaultLoadErrorHandlingPolicy() {
        override fun getMinimumLoadableRetryCount(dataType: Int): Int = 20
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (loadErrorInfo.exception is HttpDataSource.InvalidResponseCodeException && loadErrorInfo.errorCount > 3) C.TIME_UNSET
            else super.getRetryDelayMsFor(loadErrorInfo)
    }

    private companion object {
        const val END_OF_EPISODE = -1L
    }
}
