package app.podcastplayer.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/** Custom session commands between the UI and [PlaybackService]. */
object Commands {
    const val SLEEP = "app.podcastplayer.SLEEP"
    const val SKIP_AD = "app.podcastplayer.SKIP_AD"
    const val NEXT_EPISODE = "app.podcastplayer.NEXT_EPISODE"
    const val UNDO_AD_SKIP = "app.podcastplayer.UNDO_AD_SKIP"
    /** Saves the last [ARG_SECONDS] (default 30) as a clip. */
    const val CLIP_LAST = "app.podcastplayer.CLIP_LAST"
    const val ARG_SECONDS = "seconds"

    const val ARG_MINUTES = "minutes"

    /** Sleep timer: minutes > 0 sets a timer, 0 cancels, [SLEEP_END_OF_EPISODE] stops at the end of this episode. */
    const val SLEEP_END_OF_EPISODE = -1

    const val EXTRA_SLEEP_AT = "sleepAt"
    const val EXTRA_SLEEP_END_OF_EPISODE = "sleepEndOfEpisode"

    /** The ad playing now (start and end in ms), or 0: lights up "Skip ad". */
    const val EXTRA_AD_START = "adStart"
    const val EXTRA_AD_END = "adEnd"
    /** The last ad skipped automatically, and when, for "Skipped ad · Undo". */
    const val EXTRA_SKIPPED_AD_START = "skippedAdStart"
    const val EXTRA_SKIPPED_AD_END = "skippedAdEnd"
    const val EXTRA_SKIPPED_AD_AT = "skippedAdAt"

    val sleep = SessionCommand(SLEEP, Bundle.EMPTY)
    val skipAd = SessionCommand(SKIP_AD, Bundle.EMPTY)
    val nextEpisode = SessionCommand(NEXT_EPISODE, Bundle.EMPTY)
    val undoAdSkip = SessionCommand(UNDO_AD_SKIP, Bundle.EMPTY)
    val clipLast = SessionCommand(CLIP_LAST, Bundle.EMPTY)
    val all = listOf(sleep, skipAd, nextEpisode, undoAdSkip, clipLast)
}
