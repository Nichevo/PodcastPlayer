package app.podcastplayer.core.library

/** What one finished swipe should do. */
data class SwipeOutcome(
    /** True when the episode was in Up Next as the swipe began, so an Up Next action removes it. */
    val removeFromUpNext: Boolean,
)

/**
 * Makes one swipe on an episode row run exactly one action.
 *
 * The row reports when a drag starts and when it settles open. Only a settle that follows a
 * drag seen here produces an outcome, and only once: a row whose open state was restored
 * (scrolled away and back, rotation) or that reports settling twice does nothing.
 * Whether the action adds or removes is fixed when the drag starts, so adding an episode
 * can never turn into removing it within the same swipe.
 */
class SwipeTracker {
    private var dragging = false
    private var queuedAtStart = false

    fun onDragStart(inUpNext: Boolean) {
        if (dragging) return
        dragging = true
        queuedAtStart = inUpNext
    }

    /** The row came to rest fully swiped; returns what to do, or null to just spring back. */
    fun onSettledOpen(): SwipeOutcome? {
        if (!dragging) return null
        dragging = false
        return SwipeOutcome(removeFromUpNext = queuedAtStart)
    }

    /** The row is back at rest without being swiped open (a cancelled drag). */
    fun onSettledClosed() {
        dragging = false
    }
}
