package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncPodcast
import app.podcastplayer.core.sync.SyncSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShowListTest {
    private val day = 24 * 60 * 60_000L
    private val now = 1_800_000_000_000L

    private fun episode(show: String, n: Int, daysAgo: Int, minutes: Int = 40, played: Boolean = false, position: Long = 0) =
        SyncEpisode("$show-$n", show, "$n", "$show part $n", publishedAt = now - daysAgo * day, durationMs = minutes * 60_000L, played = played, positionMs = position)

    private val data = LibraryData(
        phone = SyncSnapshot(
            device = "phone", writtenAt = now,
            podcasts = listOf(SyncPodcast("tide", "The Tide", "Ann Lee"), SyncPodcast("bench", "Bench", autoAdd = true), SyncPodcast("quiet", "Quiet Rooms"), SyncPodcast("gone", "Gone")),
        ),
        // The PC knows how far this one is; the feed doesn't.
        episodes = listOf(episode("tide", 1, 2, played = true), episode("tide", 2, 9, position = 60_000)).associateBy { it.key },
    )
    private val news = NewState(
        shows = mapOf(
            "tide" to (1..4).map { episode("tide", it, it * 7 - 5) },
            "bench" to listOf(episode("bench", 1, 1), episode("bench", 2, 2)),
            "quiet" to listOf(episode("quiet", 1, 200)),
        ),
        checkedAt = now, notLoaded = setOf("gone"),
    )
    private val rows = ShowList.rows(data, news, mapOf("tide" to 3_600_000L), newDays = 14, now = now)
    private fun shown(view: PodcastsView, query: String = "") = ShowList.shown(rows, view, query, now).map { it.show.feedUrl }

    @Test fun aShowKnowsWhatIsNewAndHowOftenItComes() {
        val tide = rows.first { it.show.feedUrl == "tide" }
        assertEquals(1, tide.fresh) // the first is played, the third is too old
        assertEquals("weekly", tide.every)
        assertEquals(40 * 60_000L, tide.length)
        assertNull(rows.first { it.show.feedUrl == "bench" }.every)
    }

    @Test fun everyFilterThatIsOnHasToFit() {
        assertEquals(listOf("bench", "tide"), shown(PodcastsView(filters = setOf(ShowFilter.FRESH))))
        assertEquals(listOf("bench"), shown(PodcastsView(filters = setOf(ShowFilter.FRESH, ShowFilter.AUTO))))
        assertEquals(listOf("tide"), shown(PodcastsView(filters = setOf(ShowFilter.STARTED))))
        assertEquals(listOf("quiet"), shown(PodcastsView(filters = setOf(ShowFilter.QUIET))))
        assertEquals(listOf("gone"), shown(PodcastsView(filters = setOf(ShowFilter.NOT_LOADED))))
    }

    @Test fun searchLooksInShowsAuthorsAndEpisodes() {
        assertEquals(listOf("tide"), shown(PodcastsView(), "ann"))
        assertEquals(listOf("bench"), shown(PodcastsView(), "bench part 2"))
    }

    @Test fun showsWithoutEpisodesComeLast() {
        assertEquals(listOf("bench", "gone", "quiet", "tide"), shown(PodcastsView()))
        assertEquals(listOf("bench", "tide", "quiet", "gone"), shown(PodcastsView(sort = ShowSort.NEWEST)))
        assertEquals(listOf("quiet", "tide", "bench", "gone"), shown(PodcastsView(sort = ShowSort.QUIET)))
        assertEquals("tide", shown(PodcastsView(sort = ShowSort.LISTENED)).first())
    }
}
