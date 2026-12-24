package app.podcastplayer.core

import app.podcastplayer.core.discovery.AppleCharts
import app.podcastplayer.core.discovery.AppleGenres
import app.podcastplayer.core.discovery.DiscoverKind
import app.podcastplayer.core.discovery.DiscoverRow
import app.podcastplayer.core.discovery.Recommendations
import app.podcastplayer.core.discovery.Release
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.discovery.ShowFacts
import app.podcastplayer.core.discovery.ShowInterests
import app.podcastplayer.core.discovery.Suggestion
import app.podcastplayer.core.discovery.Taste
import app.podcastplayer.core.discovery.TidyReason
import app.podcastplayer.core.feed.RemoteItem
import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.library.RecentFacts
import app.podcastplayer.core.library.RecentFeed
import app.podcastplayer.core.library.RecentOptions
import app.podcastplayer.core.stats.EpisodeHistory
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.util.LocalDates.DAY_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscoveryTest {
    private val now = 1_000 * DAY_MS
    private fun daysAgo(d: Int) = now - d * DAY_MS

    private var nextId = 1L
    private fun heard(podcastId: Long, publishedDaysAgo: Int, heardDaysAgo: Int, listenedMs: Long = 30 * 60_000L) = EpisodeHistory(
        episodeId = nextId,
        info = EpisodeInfo(nextId++, podcastId, "Show $podcastId", "Ep", publishedAt = daysAgo(publishedDaysAgo)),
        listenedMs = listenedMs, audioMs = listenedMs, furthestMs = listenedMs,
        firstListenedAt = daysAgo(heardDaysAgo), lastListenedAt = daysAgo(heardDaysAgo), finishedAt = null, droppedAt = null,
        outcome = EpisodeOutcome.IN_PROGRESS, skipBacks = 0, transcriptSeeks = 0, clips = 0, adsSkipped = 0, sessions = 1,
    )

    private fun weekly(podcastId: Long, weeks: Int = 13) = (0 until weeks).map { Release(podcastId, daysAgo(it * 7 + 1)) }

    @Test
    fun showsWithNoListeningAreSuggestedOnlyAfterEnoughHistory() {
        val shows = listOf(ShowFacts(1, "Loved", daysAgo(200)), ShowFacts(2, "Ignored", daysAgo(200)), ShowFacts(3, "New sub", daysAgo(10)))
        val releases = weekly(1) + weekly(2) + weekly(3, 2)
        val histories = listOf(heard(1, 8, 5), heard(1, 15, 12))
        val r = ShowInterests.compute(shows, releases, histories, logStartedAt = daysAgo(120), kept = emptyMap(), now = now)
        assertNull(r.getValue(1).tidy)
        assertTrue(r.getValue(1).usual)
        assertEquals(TidyReason.NEVER, r.getValue(2).tidy)
        assertFalse(r.getValue(2).usual)
        assertEquals(13, r.getValue(2).newSinceLastHeard)
        // Subscribed ten days ago: too soon to judge.
        assertNull(r.getValue(3).tidy)
        assertTrue(r.getValue(3).usual)

        // The log only started 20 days ago: nobody is judged yet.
        val early = ShowInterests.compute(shows, releases, histories, logStartedAt = daysAgo(20), kept = emptyMap(), now = now)
        assertTrue(early.values.all { it.tidy == null })
    }

    @Test
    fun rarelyPlayedAndKept() {
        val shows = listOf(ShowFacts(1, "Daily", daysAgo(300)), ShowFacts(2, "Kept", daysAgo(300)))
        val daily = (1..90).map { Release(1, daysAgo(it)) }
        // One episode heard 60 days ago out of 90 released.
        val r = ShowInterests.compute(shows, daily + weekly(2), listOf(heard(1, 61, 60)), daysAgo(300), mapOf(2L to daysAgo(-30)), now)
        assertEquals(TidyReason.RARELY, r.getValue(1).tidy)
        assertNull(r.getValue(2).tidy)
        assertTrue(r.getValue(2).keptUntil != null)
        assertEquals(1, r.getValue(1).monthly.sum())
        assertEquals(12, r.getValue(1).monthly.size)
    }

    @Test
    fun shortListensDontCount() {
        val shows = listOf(ShowFacts(1, "Sampled", daysAgo(200)))
        val r = ShowInterests.compute(shows, weekly(1), listOf(heard(1, 8, 5, listenedMs = 30_000)), daysAgo(200), emptyMap(), now)
        assertEquals(TidyReason.NEVER, r.getValue(1).tidy)
        assertEquals(0, r.getValue(1).heard)
    }

    @Test
    fun usualFilterOnNewTab() {
        val items = listOf(
            RecentFacts(1, "A", now, 60, played = false, positionMs = 0, queued = false, usual = true),
            RecentFacts(2, "B", now, 60, played = false, positionMs = 0, queued = false, usual = false),
        )
        assertEquals(listOf(1L), RecentFeed.arrange(items, RecentOptions(usualOnly = true), now) { it }.map { it.id })
        assertEquals(2, RecentFeed.arrange(items, RecentOptions(usualOnly = false), now) { it }.size)
    }

    @Test
    fun tasteSplitsListeningByMainGenre() {
        val t = Taste.genres(mapOf(1L to 300L, 2L to 100L, 3L to 100L, 4L to 50L), mapOf(1L to listOf("History"), 2L to listOf("Technology", "Software"), 3L to listOf("History")))
        assertEquals(listOf("History", "Technology"), t.map { it.genre })
        assertEquals(0.8f, t[0].share, 0.001f)
    }

    @Test
    fun appleGenreNames() {
        assertEquals(1487, AppleGenres.idOf("History"))
        assertEquals(1512, AppleGenres.idOf("Health and Fitness"))
        assertNull(AppleGenres.idOf("Software"))
    }

    @Test
    fun decodesChart() {
        val body = """{"feed":{"entry":[
            {"im:name":{"label":"Made Up Show"},"im:image":[{"label":"https://img/55.png"},{"label":"https://img/170.png"}],
             "im:artist":{"label":"Example Media"},"id":{"label":"https://x","attributes":{"im:id":"123"}}},
            {"im:name":{"label":"Second"},"id":{"attributes":{"im:id":"456"}}}]}}"""
        val c = AppleCharts.decode(body)
        assertEquals(listOf(123L, 456L), c.map { it.appleId })
        assertEquals("https://img/170.png", c[0].imageUrl)
        val single = AppleCharts.decode("""{"feed":{"entry":{"im:name":{"label":"Only"},"id":{"attributes":{"im:id":"9"}}}}}""")
        assertEquals("Only", single.single().title)
        assertTrue(AppleCharts.decode("""{"feed":{}}""").isEmpty())
    }

    private fun show(url: String, title: String = url) = SearchResult(title, null, url, null)

    @Test
    fun tidyDropsSubscribedDismissedAndRepeats() {
        val rows = listOf(
            DiscoverRow(DiscoverKind.PODROLL, "A", listOf(Suggestion(show("https://a.com/feed/"), "x"), Suggestion(show("https://b.com/feed"), "x"))),
            DiscoverRow(DiscoverKind.CHART, "B", listOf(Suggestion(show("http://www.A.com/feed"), "x"), Suggestion(show("https://c.com/feed"), "x"))),
            DiscoverRow(DiscoverKind.GUEST, "C", listOf(Suggestion(show("https://d.com/feed"), "x"))),
        )
        val out = Recommendations.tidy(rows, subscribed = listOf("https://b.com/feed"), dismissed = listOf("https://d.com/feed"))
        assertEquals(listOf("https://a.com/feed/"), out[0].items.map { it.show.feedUrl })
        assertEquals(listOf("https://c.com/feed"), out[1].items.map { it.show.feedUrl })
        assertEquals(2, out.size)
    }

    @Test
    fun aShowCutFromAFullRowCanStillBeInALaterOne() {
        val row = listOf("https://a.com", "https://b.com", "https://c.com").map { Suggestion(show(it), "x") }
        val out = Recommendations.tidy(
            listOf(DiscoverRow(DiscoverKind.PODROLL, "A", row), DiscoverRow(DiscoverKind.CHART, "B", row)),
            subscribed = emptyList(), dismissed = emptyList(), perRow = 2,
        )
        assertEquals(listOf(listOf("https://a.com", "https://b.com"), listOf("https://c.com")), out.map { r -> r.items.map { it.show.feedUrl } })
    }

    @Test
    fun podrollRanksShowsPickedBySeveral() {
        val picks = listOf(show("https://x") to "Big", show("https://y") to "Big", show("https://y") to "Small")
        val s = Recommendations.podroll(picks) { if (it == "Big") 10 else 1 }
        assertEquals("https://y", s[0].show.feedUrl)
        assertEquals("Picked by Big + 1", s[0].reason)
        assertEquals("Picked by Big", s[1].reason)
    }

    @Test
    fun parsesPodroll() {
        val xml = """
            <rss version="2.0" xmlns:pc="https://podcastindex.org/namespace/1.0"><channel><title>T</title>
              <pc:podroll>
                <pc:remoteItem feedGuid="g-1" feedUrl="https://one.example/feed"/>
                <pc:remoteItem feedGuid="g-2"/>
                <pc:remoteItem feedGuid="g-3" medium="music"/>
              </pc:podroll>
            </channel></rss>
        """.trimIndent()
        val p = RssParser.parse("u", xml)
        assertEquals(listOf(RemoteItem("g-1", "https://one.example/feed"), RemoteItem("g-2", null)), p.podroll)
    }
}
