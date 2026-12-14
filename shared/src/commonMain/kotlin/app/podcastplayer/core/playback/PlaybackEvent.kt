package app.podcastplayer.core.playback

import kotlinx.serialization.Serializable

/**
 * Every playback action is logged from day one, so later statistics
 * (hours, what was skipped, how listening happened) can be computed from history.
 */
@Serializable
enum class PlaybackEventType {
    PLAY, PAUSE, SEEK, SKIP_FORWARD, SKIP_BACK, SKIP_AD, SPEED_CHANGE,
    COMPLETED, REMOVED_FROM_UP_NEXT, ADDED_TO_UP_NEXT, MARKED_PLAYED, MARKED_UNPLAYED,
    FAVOURITED, UNFAVOURITED, SLEEP_TIMER_STOP,
    // Phase 2: rules, playlists and trimming
    EXPIRED, SKIP_INTRO, SKIP_OUTRO, ADDED_TO_PLAYLIST, REMOVED_FROM_PLAYLIST,
    // Phase 3: transcripts, clips and ads
    AD_AUTO_SKIPPED, AD_SKIP_UNDONE, CLIP_SAVED, TRANSCRIPT_SEEK,
    // Audio moved to another output (e.g. earbuds connected) while playing.
    OUTPUT_CHANGED,
}

/** Where the audio was going, useful for "how I listened" statistics. */
@Serializable
enum class AudioOutput { PHONE_SPEAKER, WIRED, BLUETOOTH, CAR, WATCH, CAST, UNKNOWN }

@Serializable
data class PlaybackEvent(
    val episodeId: Long,
    val type: PlaybackEventType,
    val atMillis: Long,
    /** Playback position when the event happened. */
    val positionMs: Long,
    /** For seeks and skips: where playback landed. */
    val toPositionMs: Long? = null,
    val speed: Float = 1f,
    val output: AudioOutput = AudioOutput.UNKNOWN,
    /** The output device's own name (e.g. a Bluetooth device's name), when known. */
    val device: String? = null,
)

/** A continuous stretch of listening, derived from PLAY and PAUSE-like events. */
@Serializable
data class ListeningSession(
    val episodeId: Long,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val speed: Float,
    val output: AudioOutput,
    val device: String? = null,
) {
    val wallClockMs: Long get() = endedAtMillis - startedAtMillis
}
