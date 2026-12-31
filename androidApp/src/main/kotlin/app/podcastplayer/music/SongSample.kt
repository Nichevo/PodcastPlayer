package app.podcastplayer.music

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.podcastplayer.core.music.NewSong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Plays half a minute of a song that isn't in the music, straight from Apple; nothing of it is kept. It has a player of
 * its own and asks Android for the sound, so whatever else plays pauses. Used on the main thread.
 */
class SongSample(private val context: Context, private val failed: () -> Unit) {
    private var exo: ExoPlayer? = null
    private val _key = MutableStateFlow<String?>(null)
    /** The song that's heard now, by [NewSong.key]. */
    val key: StateFlow<String?> = _key

    fun toggle(s: NewSong) {
        val again = _key.value == s.key
        stop()
        if (again) return
        val link = s.preview ?: return
        _key.value = s.key
        exo = ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true).build().apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) stop() }
                    // Something else took the sound, or the headphones came off.
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (!playWhenReady) stop() }
                    override fun onPlayerError(error: PlaybackException) { stop(); failed() }
                })
                setMediaItem(MediaItem.fromUri(link))
                prepare()
                play()
            }
    }

    fun stop(s: NewSong) { if (_key.value == s.key) stop() }

    fun stop() {
        _key.value = null
        exo?.let { exo = null; it.release() }
    }
}
