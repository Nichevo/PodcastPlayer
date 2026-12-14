package app.podcastplayer.core

import app.podcastplayer.core.library.RecentFacts
import app.podcastplayer.core.library.RecentFeed
import app.podcastplayer.core.library.RecentOptions
import app.podcastplayer.core.library.RecentSort
import app.podcastplayer.core.library.RecentWindow
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals

class RecentFeedTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    // Sunday 2026-12-13 12:00 UTC
    private val now = 1_765_627_200_000L + 365L * day

    private fun ep(id: Long, ageHours: Long, dur: Long? = 3600, podcast: String = "B show", played: Boolean = false, pos: Long = 0, queued: Boolean = false) =
        RecentFacts(id, podcast, now - ageHours * hour, dur, played, pos, queued)

    private fun ids(list: List<RecentFacts>) = list.map { it.id }

    @Test fun newestFirstWithinWindow() {
        val items = listOf(ep(1, 30), ep(2, 2), ep(3, 24 * 10), ep(4, 50))
        val out = RecentFeed.arrange(items, RecentOptions(window = RecentWindow.WEEK), now) { it }
        assertEquals(listOf(2L, 1L, 4L), ids(out))
        val all = RecentFeed.arrange(items, RecentOptions(window = RecentWindow.ALL, sort = RecentSort.OLDEST), now) { it }
        assertEquals(listOf(3L, 4L, 1L, 2L), ids(all))
        val day1 = RecentFeed.arrange(items, RecentOptions(window = RecentWindow.DAY), now) { it }
        assertEquals(listOf(2L), ids(day1))
    }

    @Test fun filters() {
        val items = listOf(ep(1, 1, played = true), ep(2, 2, pos = 5000), ep(3, 3, queued = true), ep(4, 4))
        assertEquals(listOf(3L, 4L), ids(RecentFeed.arrange(items, RecentOptions(), now) { it }))
        assertEquals(listOf(4L), ids(RecentFeed.arrange(items, RecentOptions(hideQueued = true), now) { it }))
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(RecentFeed.arrange(items, RecentOptions(unplayedOnly = false), now) { it }))
    }

    @Test fun lengthAndPodcastSorts() {
        val items = listOf(ep(1, 1, dur = 1800), ep(2, 2, dur = null), ep(3, 3, dur = 600), ep(4, 4, dur = 1800, podcast = "a show"))
        assertEquals(listOf(3L, 1L, 4L, 2L), ids(RecentFeed.arrange(items, RecentOptions(sort = RecentSort.SHORTEST), now) { it }))
        assertEquals(listOf(1L, 4L, 3L, 2L), ids(RecentFeed.arrange(items, RecentOptions(sort = RecentSort.LONGEST), now) { it }))
        val byPodcast = RecentFeed.arrange(items, RecentOptions(sort = RecentSort.PODCAST), now) { it }
        assertEquals(listOf(4L, 1L, 2L, 3L), ids(byPodcast))
        val sections = RecentFeed.sections(byPodcast, RecentSort.PODCAST, now, ZoneOffsets.UTC) { it }
        assertEquals(listOf("a show", "B show"), sections.map { it.heading })
        assertEquals(listOf(null), RecentFeed.sections(byPodcast, RecentSort.SHORTEST, now, ZoneOffsets.UTC) { it }.map { it.heading })
    }

    @Test fun dayHeadings() {
        val z = ZoneOffsets.UTC
        assertEquals("Today", RecentFeed.dayHeading(now - 11 * hour, now, z))
        assertEquals("Yesterday", RecentFeed.dayHeading(now - 13 * hour, now, z))
        assertEquals("Friday", RecentFeed.dayHeading(now - 2 * day, now, z))
        assertEquals("6 Dec", RecentFeed.dayHeading(now - 7 * day, now, z))
        assertEquals("13 Dec 2025", RecentFeed.dayHeading(now - 365 * day, now, z))
        // A zone ahead of UTC moves an early-evening UTC episode to "today" local time.
        assertEquals("Today", RecentFeed.dayHeading(now - 13 * hour, now, ZoneOffsets.fixed(2 * hour)))
        val items = listOf(ep(1, 1), ep(2, 2), ep(3, 20), ep(4, 60))
        val sections = RecentFeed.sections(items, RecentSort.NEWEST, now, z) { it }
        assertEquals(listOf("Today", "Yesterday", "Friday"), sections.map { it.heading })
        assertEquals(listOf(2, 1, 1), sections.map { it.items.size })
    }

    @Test fun eachEpisodeOnlyOnce() {
        // The list is keyed by episode id; a repeat would crash it.
        val items = listOf(ep(1, 1), ep(2, 2), ep(1, 1), ep(2, 2))
        assertEquals(listOf(1L, 2L), ids(RecentFeed.arrange(items, RecentOptions(), now) { it }))
    }
}
