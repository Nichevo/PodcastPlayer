package app.podcastplayer.core

import app.podcastplayer.core.queue.UpNext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpNextTest {
    @Test fun playNextGoesAfterCurrent() =
        assertEquals(listOf(1L, 9L, 2L, 3L), UpNext.playNext(listOf(1, 2, 3), listOf(9), currentId = 1))

    @Test fun playNextWithoutCurrentGoesToTop() =
        assertEquals(listOf(9L, 1L, 2L), UpNext.playNext(listOf(1, 2), listOf(9)))

    @Test fun playNextMovesExisting() =
        assertEquals(listOf(1L, 3L, 2L), UpNext.playNext(listOf(1, 2, 3), listOf(3), currentId = 1))

    @Test fun playLastMovesToEnd() =
        assertEquals(listOf(2L, 3L, 1L), UpNext.playLast(listOf(1, 2, 3), listOf(1)))

    @Test fun moveReorders() {
        assertEquals(listOf(2L, 3L, 1L), UpNext.move(listOf(1, 2, 3), 0, 2))
        assertEquals(listOf(1L, 2L, 3L), UpNext.move(listOf(1, 2, 3), 0, 5))
    }

    @Test fun nextAfter() {
        assertEquals(3L, UpNext.nextAfter(listOf(1, 2, 3), 2))
        assertNull(UpNext.nextAfter(listOf(1, 2, 3), 3))
    }

    @Test fun pinToTopMovesPlayingEpisodeFirst() =
        assertEquals(listOf(3L, 1L, 2L, 4L), UpNext.pinToTop(listOf(1, 2, 3, 4), 3))

    @Test fun pinToTopLeavesQueueAloneWhenAlreadyFirstOrMissing() {
        assertEquals(listOf(1L, 2L), UpNext.pinToTop(listOf(1, 2), 1))
        assertEquals(listOf(1L, 2L), UpNext.pinToTop(listOf(1, 2), 9))
    }

    @Test fun playNextAfterPinnedEpisode() =
        assertEquals(listOf(3L, 4L, 1L, 2L), UpNext.playNext(UpNext.pinToTop(listOf(1, 2, 3, 4), 3), listOf(4), currentId = 3))
}
