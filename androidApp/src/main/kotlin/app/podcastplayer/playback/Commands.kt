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
    /** Takes a loaded audiobook out of the player. */
    const val CLOSE_BOOK = "app.podcastplayer.CLOSE_BOOK"
    /** Marks the loaded audiobook finished or not started ([ARG_STATUS], a BookStatus name) and takes it out of the player. */
    const val BOOK_STATUS = "app.podcastplayer.BOOK_STATUS"
    const val ARG_STATUS = "status"

    /** Plays the music's queue from where it is. */
    const val PLAY_MUSIC = "app.podcastplayer.PLAY_MUSIC"
    /** The music's queue was changed. */
    const val MUSIC_QUEUE = "app.podcastplayer.MUSIC_QUEUE"
    /** Takes music that plays by itself out of the player. */
    const val CLOSE_MUSIC = "app.podcastplayer.CLOSE_MUSIC"

    const val ARG_MINUTES = "minutes"

    /** Sleep timer: minutes > 0 sets a timer, 0 cancels, [SLEEP_END_OF_EPISODE] stops at the end of this episode (or of a book's chapter). */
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
    val closeBook = SessionCommand(CLOSE_BOOK, Bundle.EMPTY)
    val bookStatus = SessionCommand(BOOK_STATUS, Bundle.EMPTY)
    val playMusic = SessionCommand(PLAY_MUSIC, Bundle.EMPTY)
    val musicQueue = SessionCommand(MUSIC_QUEUE, Bundle.EMPTY)
    val closeMusic = SessionCommand(CLOSE_MUSIC, Bundle.EMPTY)
    val all = listOf(playMusic, musicQueue, closeMusic, sleep, skipAd, nextEpisode, undoAdSkip, clipLast, closeBook, bookStatus)
}
