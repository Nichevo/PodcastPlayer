package app.podcastplayer.pc.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Podcasts, audiobooks and videos don't play at the same time: whichever was started last goes on.
 * The others are told from another thread, so two players never wait for each other.
 */
class Turn(private val scope: CoroutineScope? = null) {
    enum class Who { PODCAST, BOOK, VIDEO }

    @Volatile var holder: Who? = null
        private set
    private val others = CopyOnWriteArrayList<() -> Unit>()

    /** [pause] is called whenever something else starts; it looks at [holder] first. */
    fun onChange(pause: () -> Unit) { others += pause }

    fun take(who: Who) {
        if (holder == who) return
        holder = who
        for (o in others) scope?.launch(Dispatchers.IO) { o() } ?: o()
    }
}
