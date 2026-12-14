package app.podcastplayer.core

import app.podcastplayer.core.library.SwipeOutcome
import app.podcastplayer.core.library.SwipeTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SwipeTrackerTest {
    @Test fun oneSwipeRunsOneAction() {
        val t = SwipeTracker()
        t.onDragStart(inUpNext = false)
        assertEquals(SwipeOutcome(removeFromUpNext = false), t.onSettledOpen())
        // The row reports settling open again before it springs back: nothing more happens.
        assertNull(t.onSettledOpen())
    }

    @Test fun addDoesNotTurnIntoRemoveMidSwipe() {
        val t = SwipeTracker()
        t.onDragStart(inUpNext = false)
        // The add lands while the finger is still down; the row reports the drag again.
        t.onDragStart(inUpNext = true)
        assertEquals(SwipeOutcome(removeFromUpNext = false), t.onSettledOpen())
    }

    @Test fun restoredOpenRowDoesNothing() {
        // A row scrolled away and back can come back already swiped open, with no drag seen.
        assertNull(SwipeTracker().onSettledOpen())
    }

    @Test fun cancelledDragDoesNothing() {
        val t = SwipeTracker()
        t.onDragStart(inUpNext = false)
        t.onSettledClosed()
        assertNull(t.onSettledOpen())
    }

    @Test fun secondSwipeRemovesWhatTheFirstAdded() {
        val t = SwipeTracker()
        t.onDragStart(inUpNext = false)
        assertEquals(false, t.onSettledOpen()?.removeFromUpNext)
        t.onSettledClosed()
        t.onDragStart(inUpNext = true)
        assertEquals(true, t.onSettledOpen()?.removeFromUpNext)
    }
}
