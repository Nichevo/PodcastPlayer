package app.podcastplayer.playback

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
    val title: String = "",
    val podcastTitle: String = "",
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val sleepAtMillis: Long = 0,
    val sleepEndOfEpisode: Boolean = false,
)

/** UI-side connection to [PlaybackService] through a MediaController. */
class PlayerConnection(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null

    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    _state.value = _state.value.copy(
                        sleepAtMillis = extras.getLong(Commands.EXTRA_SLEEP_AT, 0),
                        sleepEndOfEpisode = extras.getBoolean(Commands.EXTRA_SLEEP_END_OF_EPISODE, false),
                    )
                }
            })
            .buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
            })
            publish()
            scope.launch {
                while (isActive) {
                    delay(500)
                    if (controller?.isPlaying == true) publish()
                }
            }
        }, MoreExecutors.directExecutor())
    }

    private fun publish() {
        val c = controller ?: return
        val md = c.mediaMetadata
        _state.value = _state.value.copy(
            connected = true,
            episodeId = c.currentMediaItem?.mediaId?.toLongOrNull(),
            title = md.title?.toString() ?: "",
            podcastTitle = md.artist?.toString() ?: "",
            artworkUrl = md.artworkUri?.toString(),
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it > 0 } ?: (md.durationMs ?: 0),
            speed = c.playbackParameters.speed,
        )
    }

    /** Plays [episodeId] from Up Next (the service adds it after the current episode if needed). */
    fun play(episodeId: Long) {
        val c = controller ?: return
        c.setMediaItem(MediaItem.Builder().setMediaId(episodeId.toString()).build())
        c.prepare()
        c.play()
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.mediaItemCount == 0) return
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun seekTo(ms: Long) { controller?.seekTo(ms); publish() }
    fun skipBack() { controller?.seekBack(); publish() }
    fun skipForward() { controller?.seekForward(); publish() }
    fun setSpeed(speed: Float) { controller?.playbackParameters = PlaybackParameters(speed); publish() }

    fun skipAd() = send(Commands.skipAd)
    fun nextEpisode() = send(Commands.nextEpisode)
    fun sleep(minutes: Int) = send(Commands.sleep, Bundle().apply { putInt(Commands.ARG_MINUTES, minutes) })

    private fun send(cmd: androidx.media3.session.SessionCommand, args: Bundle = Bundle.EMPTY) {
        controller?.sendCustomCommand(cmd, args)
        scope.launch { delay(300); publish() }
    }
}
