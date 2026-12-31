package app.podcastplayer.pc.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Podcasts, audiobooks, music and videos don't play at the same time: whichever was started last goes on.
 * The others are told from another thread, so two players never wait for each other.
 */
class Turn(private val scope: CoroutineScope? = null) {
    enum class Who { PODCAST, BOOK, MUSIC, VIDEO, /** Half a minute of a song you don't have. */ SAMPLE }

    @Volatile var holder: Who? = null
        private set
    /** Who played last, apart from videos and samples: the player bar, the keys and the tray belong to it. */
    @Volatile var sound: Who? = null
        private set
    private val others = CopyOnWriteArrayList<() -> Unit>()

    /** [pause] is called whenever something else starts; it looks at [holder] first. */
    fun onChange(pause: () -> Unit) { others += pause }

    fun take(who: Who) {
        if (who != Who.VIDEO && who != Who.SAMPLE) sound = who
        if (holder == who) return
        holder = who
        for (o in others) scope?.launch(Dispatchers.IO) { o() } ?: o()
    }
}
