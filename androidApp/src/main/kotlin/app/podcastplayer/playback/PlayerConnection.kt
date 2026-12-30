package app.podcastplayer.playback

import app.podcastplayer.books.BookStore
import app.podcastplayer.books.bookId
import app.podcastplayer.music.gapOf
import app.podcastplayer.music.songId
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.diagnostics.CrashLog
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerUiState(
    val connected: Boolean = false,
    val episodeId: Long? = null,
    /** The audiobook that's loaded, if it isn't an episode. */
    val bookId: String? = null,
    /** The song that's loaded, if it's music. */
    val songId: String? = null,
    /** Between podcasts: the episode it came after, which song of how many, and the episode that follows. */
    val gapOf: Long? = null,
    val gapSong: Int = 0,
    val gapSongs: Int = 0,
    val nextEpisodeId: Long? = null,
    val title: String = "",
    val podcastTitle: String = "",
    val artworkUrl: String? = null,
    /** Also while a stream is still loading, after "play". */
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val sleepAtMillis: Long = 0,
    val sleepEndOfEpisode: Boolean = false,
    /** The detected ad playing now, if any (ms). */
    val adStartMs: Long = 0,
    val adEndMs: Long = 0,
    /** The last ad skipped automatically, and when (wall clock), for the undo prompt. */
    val skippedAdStartMs: Long = 0,
    val skippedAdEndMs: Long = 0,
    val skippedAdAt: Long = 0,
) {
    /** Music that plays by itself, with its own queue. */
    val music: Boolean get() = songId != null && gapOf == null
    val inAd: Boolean get() = adEndMs > 0
}

/** UI-side connection to [PlaybackService] through a MediaController. */
class PlayerConnection(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CrashLog.handler("player connection"))
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var polling: Job? = null
    @Volatile private var connecting = false

    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                /** The service was stopped: this controller is dead, and the next tap connects a new one. */
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlayerConnection.controller !== controller) return
                    this@PlayerConnection.controller = null
                    // Its sleep timer and the ad it was in went with it.
                    _state.value = _state.value.copy(
                        connected = false, isPlaying = false, isBuffering = false, sleepAtMillis = 0, sleepEndOfEpisode = false,
                        adStartMs = 0, adEndMs = 0, skippedAdStartMs = 0, skippedAdEndMs = 0, skippedAdAt = 0,
                    )
                }

                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    _state.value = _state.value.copy(
                        sleepAtMillis = extras.getLong(Commands.EXTRA_SLEEP_AT, 0),
                        sleepEndOfEpisode = extras.getBoolean(Commands.EXTRA_SLEEP_END_OF_EPISODE, false),
                        adStartMs = extras.getLong(Commands.EXTRA_AD_START, 0),
                        adEndMs = extras.getLong(Commands.EXTRA_AD_END, 0),
                        skippedAdStartMs = extras.getLong(Commands.EXTRA_SKIPPED_AD_START, 0),
                        skippedAdEndMs = extras.getLong(Commands.EXTRA_SKIPPED_AD_END, 0),
                        skippedAdAt = extras.getLong(Commands.EXTRA_SKIPPED_AD_AT, 0),
                    )
                }
            })
            .buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
            })
            publish()
            polling?.cancel()
            polling = scope.launch {
                while (isActive) {
                    delay(500)
                    if (controller?.isPlaying == true) publish()
                }
            }
        }, MoreExecutors.directExecutor())
    }

    /** Playing, or about to once the stream has loaded: the button shows "pause", and pauses. */
    private val MediaController.going: Boolean get() = isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING)

    /** Which song between podcasts it is; the ones that were played are no longer in the player. */
    private var gapStart: Pair<Long, Int>? = null

    private fun publish() {
        val c = controller ?: return
        val md = c.mediaMetadata
        val gap = c.currentMediaItem?.gapOf
        val left = if (gap == null) 0 else (c.currentMediaItemIndex until c.mediaItemCount).count { c.getMediaItemAt(it).gapOf == gap }
        val all = when {
            gap == null -> 0
            gapStart?.first == gap -> maxOf(left, gapStart!!.second)
            else -> left
        }
        gapStart = gap?.let { it to all }
        _state.value = _state.value.copy(
            connected = true,
            episodeId = c.currentMediaItem?.mediaId?.toLongOrNull(),
            bookId = c.currentMediaItem?.bookId,
            songId = c.currentMediaItem?.songId,
            gapOf = gap,
            gapSong = all - left + 1,
            gapSongs = all,
            nextEpisodeId = if (gap == null) null else (c.currentMediaItemIndex + 1 until c.mediaItemCount).firstNotNullOfOrNull { c.getMediaItemAt(it).mediaId.toLongOrNull() },
            title = md.title?.toString() ?: "",
            podcastTitle = md.artist?.toString() ?: "",
            artworkUrl = md.artworkUri?.toString(),
            isPlaying = c.going,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it > 0 } ?: (md.durationMs ?: 0),
            speed = c.playbackParameters.speed,
        )
    }

    /** Runs [block] now, or after connecting again if the service had stopped ([loaded]: and has Up Next loaded). */
    private fun withController(loaded: Boolean = false, block: (MediaController) -> Unit) {
        controller?.let { block(it); return }
        scope.launch {
            if (!awaitConnected()) return@launch
            var waited = 0
            while (loaded && !hasMedia && waited < 2000) {
                delay(100)
                waited += 100
            }
            controller?.let(block)
        }
    }

    /** Plays [episodeId] from Up Next (the service adds it after the current episode if needed). */
    fun play(episodeId: Long) = withController { c ->
        c.setMediaItem(MediaItem.Builder().setMediaId(episodeId.toString()).build())
        c.prepare()
        c.play()
    }

    /** Plays an audiobook that's on the phone, from where you left it or from [atMs]. */
    fun playBook(id: String, atMs: Long? = null) = withController { c ->
        if (c.currentMediaItem?.bookId == id) {
            atMs?.let { c.seekTo(it) }
        } else {
            val item = MediaItem.Builder().setMediaId(BookStore.MEDIA + id).build()
            if (atMs != null) c.setMediaItem(item, atMs) else c.setMediaItem(item)
        }
        if (c.playbackState == Player.STATE_IDLE || c.currentMediaItem?.bookId != id) c.prepare()
        c.play()
        publish()
    }

    /** Puts a loaded audiobook away; Up Next is loaded again, waiting for "play". */
    fun closeBook() = send(Commands.closeBook)

    /** Marks the loaded book finished or not started, and puts it away. */
    fun bookStatus(status: BookStatus) = send(Commands.bookStatus, Bundle().apply { putString(Commands.ARG_STATUS, status.name) })

    /** Plays the music's queue, as [app.podcastplayer.music.MusicStore] has it. */
    fun playMusic() = withController { it.sendCustomCommand(Commands.playMusic, Bundle.EMPTY); publish() }

    /** The music's queue was changed. */
    fun musicQueueChanged() = send(Commands.musicQueue)

    /** Puts the music away; Up Next is loaded again, waiting for "play". */
    fun closeMusic() = send(Commands.closeMusic)

    /** The song at [index] in the music's queue. */
    fun songAt(index: Int) = withController { c -> if (index < c.mediaItemCount) { c.seekTo(index, 0); c.play() } }

    fun nextSong() { controller?.seekToNext(); publish() }
    fun previousSong() { controller?.seekToPrevious(); publish() }

    fun togglePlayPause() = withController(loaded = true) { c ->
        if (c.going) c.pause() else if (c.mediaItemCount > 0) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        }
    }

    fun pause() { controller?.pause() }
    fun seekTo(ms: Long) { controller?.seekTo(ms); publish() }
    fun skipBack() { controller?.seekBack(); publish() }
    fun skipForward() { controller?.seekForward(); publish() }
    fun setSpeed(speed: Float) { controller?.playbackParameters = PlaybackParameters(speed); publish() }

    fun skipAd() = send(Commands.skipAd)
    fun undoAdSkip() = send(Commands.undoAdSkip)
    fun nextEpisode() = send(Commands.nextEpisode)

    /** Seeks within [episodeId] if it is the loaded episode, and plays. Returns false if another episode is loaded. */
    fun seekIfCurrent(episodeId: Long, positionMs: Long): Boolean {
        val c = controller ?: return false
        if (c.currentMediaItem?.mediaId != episodeId.toString()) return false
        c.seekTo(positionMs)
        if (!c.isPlaying) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
        publish()
        return true
    }

    fun clipLast(seconds: Int = 30) = send(Commands.clipLast, Bundle().apply { putInt(Commands.ARG_SECONDS, seconds) })

    /** Connects if needed and waits up to [timeoutMs] for the controller; false if it didn't connect. */
    suspend fun awaitConnected(timeoutMs: Long = 4000): Boolean {
        connect()
        var waited = 0L
        while (controller == null && waited < timeoutMs) {
            delay(50)
            waited += 50
        }
        return controller != null
    }

    /** Whether the player has anything loaded. */
    val hasMedia: Boolean get() = (controller?.mediaItemCount ?: 0) > 0

    fun sleep(minutes: Int) = send(Commands.sleep, Bundle().apply { putInt(Commands.ARG_MINUTES, minutes) })

    private fun send(cmd: androidx.media3.session.SessionCommand, args: Bundle = Bundle.EMPTY) {
        controller?.sendCustomCommand(cmd, args)
        scope.launch { delay(300); publish() }
    }
}
