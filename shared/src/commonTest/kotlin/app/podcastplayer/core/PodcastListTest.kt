package app.podcastplayer.core

import app.podcastplayer.core.library.PodcastList
import app.podcastplayer.core.library.PodcastListOptions
import app.podcastplayer.core.library.PodcastSort
import app.podcastplayer.core.library.PodcastSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PodcastListTest {
    private val items = listOf(
        PodcastSummary(1, "The Daily", "News Co", latestAt = 300, unplayed = 2, episodeCount = 10, folder = "News"),
        PodcastSummary(2, "EconTalk", "Library of Economics", latestAt = null, unplayed = 0, episodeCount = 0),
        PodcastSummary(3, "Acquired", latestAt = 200, unplayed = 9, episodeCount = 50, folder = "Business"),
        PodcastSummary(4, "Big Ideas", latestAt = 100, unplayed = 1, episodeCount = 5, folder = "business", refreshError = "HTTP 500"),
    )

    @Test fun latestPutsShowsWithoutEpisodesLast() {
        assertEquals(listOf(1L, 3, 4, 2), PodcastList.arrange(items, PodcastListOptions()).map { it.id })
    }

    @Test fun titleSortIgnoresArticles() {
        assertEquals(listOf(3L, 4, 1, 2), PodcastList.arrange(items, PodcastListOptions(sort = PodcastSort.TITLE)).map { it.id })
    }

    @Test fun unplayedSort() {
        assertEquals(listOf(3L, 1, 4, 2), PodcastList.arrange(items, PodcastListOptions(sort = PodcastSort.UNPLAYED)).map { it.id })
    }

    @Test fun queryMatchesTitleWithoutSpacesAndAuthor() {
        assertEquals(listOf(2L), PodcastList.arrange(items, PodcastListOptions(query = "econ talk")).map { it.id })
        assertEquals(listOf(2L), PodcastList.arrange(items, PodcastListOptions(query = "economics")).map { it.id })
        assertEquals(listOf(1L), PodcastList.arrange(items, PodcastListOptions(query = "daily")).map { it.id })
    }

    @Test fun foldersAreCaseInsensitive() {
        assertEquals(listOf("Business", "News"), PodcastList.folders(items))
        assertEquals(setOf(3L, 4L), PodcastList.arrange(items, PodcastListOptions(folder = "Business")).map { it.id }.toSet())
        assertEquals(setOf(2L), PodcastList.arrange(items, PodcastListOptions(folder = "")).map { it.id }.toSet())
    }

    @Test fun problems() {
        assertTrue(items[1].hasProblem); assertTrue(items[3].hasProblem); assertTrue(!items[0].hasProblem)
    }
}
