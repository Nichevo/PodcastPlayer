package app.podcastplayer.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/** Custom session commands between the UI and [PlaybackService]. */
object Commands {
    const val SLEEP = "app.podcastplayer.SLEEP"
    const val SKIP_AD = "app.podcastplayer.SKIP_AD"
    const val NEXT_EPISODE = "app.podcastplayer.NEXT_EPISODE"

    const val ARG_MINUTES = "minutes"

    /** Sleep timer: minutes > 0 sets a timer, 0 cancels, [SLEEP_END_OF_EPISODE] stops at the end of this episode. */
    const val SLEEP_END_OF_EPISODE = -1

    const val EXTRA_SLEEP_AT = "sleepAt"
    const val EXTRA_SLEEP_END_OF_EPISODE = "sleepEndOfEpisode"

    val sleep = SessionCommand(SLEEP, Bundle.EMPTY)
    val skipAd = SessionCommand(SKIP_AD, Bundle.EMPTY)
    val nextEpisode = SessionCommand(NEXT_EPISODE, Bundle.EMPTY)
    val all = listOf(sleep, skipAd, nextEpisode)
}
