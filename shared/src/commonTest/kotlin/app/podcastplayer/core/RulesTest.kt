package app.podcastplayer.core

import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.AutoAddRules
import app.podcastplayer.core.rules.Conditions
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.EpisodeFacts
import app.podcastplayer.core.rules.ExpiringEntry
import app.podcastplayer.core.rules.Expiry
import app.podcastplayer.core.rules.InsertAt
import app.podcastplayer.core.rules.PlayState
import app.podcastplayer.core.rules.PlaylistSort
import app.podcastplayer.core.rules.RuleAction
import app.podcastplayer.core.rules.RuleTarget
import app.podcastplayer.core.rules.SmartPlaylistQuery
import app.podcastplayer.core.rules.SmartPlaylists
import app.podcastplayer.core.rules.Trim
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L
private const val NOW = 1_000 * DAY

private fun ep(
    id: Long,
    podcast: Long = 1,
    title: String = "Episode $id",
    daysAgo: Int = 1,
    minutes: Long? = 30,
    played: Boolean = false,
    positionMs: Long = 0,
    favourite: Boolean = false,
    downloaded: Boolean = false,
    type: String? = null,
) = EpisodeFacts(id, podcast, title, NOW - daysAgo * DAY, minutes?.times(60), played, positionMs, favourite, downloaded, type)

class ConditionsTest {
    private fun m(c: EpisodeConditions, e: EpisodeFacts) = Conditions.matches(c, e, NOW)

    @Test fun podcastSet() {
        val c = EpisodeConditions(podcastIds = listOf(2, 3))
        assertFalse(m(c, ep(1, podcast = 1)))
        assertTrue(m(c, ep(1, podcast = 3)))
        assertTrue(m(EpisodeConditions(), ep(1, podcast = 99)))
    }

    @Test fun playStates() {
        val fresh = ep(1); val started = ep(2, positionMs = 5_000); val done = ep(3, played = true)
        assertEquals(listOf(true, false, false), listOf(fresh, started, done).map { m(EpisodeConditions(playState = PlayState.UNPLAYED), it) })
        assertEquals(listOf(false, true, false), listOf(fresh, started, done).map { m(EpisodeConditions(playState = PlayState.IN_PROGRESS), it) })
        assertEquals(listOf(true, true, false), listOf(fresh, started, done).map { m(EpisodeConditions(playState = PlayState.NOT_FINISHED), it) })
        assertEquals(listOf(false, false, true), listOf(fresh, started, done).map { m(EpisodeConditions(playState = PlayState.PLAYED), it) })
        assertEquals(listOf(true, true, true), listOf(fresh, started, done).map { m(EpisodeConditions(playState = PlayState.ANY), it) })
    }

    @Test fun lengthBoundsAreInclusiveAndUnknownNeverMatches() {
        val short = EpisodeConditions(maxMinutes = 20)
        assertTrue(m(short, ep(1, minutes = 20)))
        assertFalse(m(short, ep(1, minutes = 21)))
        assertFalse(m(short, ep(1, minutes = null)))
        assertTrue(m(EpisodeConditions(minMinutes = 60), ep(1, minutes = 60)))
        assertFalse(m(EpisodeConditions(minMinutes = 60), ep(1, minutes = 59)))
    }

    @Test fun age() {
        val c = EpisodeConditions(maxAgeDays = 3)
        assertTrue(m(c, ep(1, daysAgo = 3)))
        assertFalse(m(c, ep(1, daysAgo = 4)))
    }

    @Test fun keywordsAreCaseInsensitiveAndAnyOf() {
        val c = EpisodeConditions(keywords = listOf("Interview", " q&a "))
        assertTrue(m(c, ep(1, title = "An INTERVIEW with a chef")))
        assertTrue(m(c, ep(1, title = "Listener Q&A")))
        assertFalse(m(c, ep(1, title = "Weekly roundup")))
        assertTrue(m(c, ep(1, title = "Weekly roundup").copy(notes = "includes an interview")))
        assertFalse(m(EpisodeConditions(excludeKeywords = listOf("rerun")), ep(1, title = "Best of (Rerun)")))
    }

    @Test fun trailersLeftOutByDefault() {
        assertFalse(m(EpisodeConditions(), ep(1, type = "trailer")))
        assertFalse(m(EpisodeConditions(), ep(1, type = "Bonus")))
        assertTrue(m(EpisodeConditions(), ep(1, type = "full")))
        assertTrue(m(EpisodeConditions(includeTrailersAndBonus = true), ep(1, type = "trailer")))
    }

    @Test fun downloadedAndFavourites() {
        assertFalse(m(EpisodeConditions(downloadedOnly = true), ep(1)))
        assertTrue(m(EpisodeConditions(downloadedOnly = true), ep(1, downloaded = true)))
        assertFalse(m(EpisodeConditions(favouritesOnly = true), ep(1)))
        assertTrue(m(EpisodeConditions(favouritesOnly = true, playState = PlayState.ANY), ep(1, favourite = true, played = true)))
    }

    @Test fun parseKeywords() = assertEquals(listOf("a", "b c"), Conditions.parseKeywords(" a, ,b c,"))
}

class SmartPlaylistTest {
    private val eps = listOf(ep(1, daysAgo = 5, minutes = 50), ep(2, daysAgo = 1, minutes = 10), ep(3, daysAgo = 3, minutes = null), ep(4, daysAgo = 2, played = true))

    @Test fun sortsAndFilters() {
        val q = SmartPlaylistQuery(EpisodeConditions(playState = PlayState.UNPLAYED))
        assertEquals(listOf(2L, 3L, 1L), SmartPlaylists.evaluate(q, eps, NOW))
        assertEquals(listOf(1L, 3L, 2L), SmartPlaylists.evaluate(q.copy(sort = PlaylistSort.OLDEST_FIRST), eps, NOW))
        assertEquals(listOf(2L, 1L, 3L), SmartPlaylists.evaluate(q.copy(sort = PlaylistSort.SHORTEST_FIRST), eps, NOW))
        assertEquals(listOf(1L, 2L, 3L), SmartPlaylists.evaluate(q.copy(sort = PlaylistSort.LONGEST_FIRST), eps, NOW))
    }

    @Test fun limit() =
        assertEquals(listOf(2L), SmartPlaylists.evaluate(SmartPlaylistQuery(limit = 1), eps, NOW))

    @Test fun roundTripsThroughJson() {
        val q = SmartPlaylistQuery(EpisodeConditions(podcastIds = listOf(4), maxMinutes = 20), PlaylistSort.SHORTEST_FIRST, null)
        val s = Json.encodeToString(SmartPlaylistQuery.serializer(), q)
        assertEquals(q, Json.decodeFromString(SmartPlaylistQuery.serializer(), s))
    }
}

class AutoAddRulesTest {
    private val news = AutoAddRule(
        id = 1, name = "News on top",
        conditions = EpisodeConditions(podcastIds = listOf(7), playState = PlayState.UNPLAYED),
        action = RuleAction(insertAt = InsertAt.TOP, expireAfterDays = 3),
    )
    private val short = AutoAddRule(
        id = 2, name = "Short",
        conditions = EpisodeConditions(maxMinutes = 20, playState = PlayState.UNPLAYED),
        action = RuleAction(target = RuleTarget.PLAYLIST, playlistId = 50),
    )
    private val everything = AutoAddRule(id = 3, name = "Everything else", action = RuleAction(insertAt = InsertAt.BOTTOM))

    @Test fun firstRuleForADestinationWins() {
        val e1 = ep(10, podcast = 7, daysAgo = 1, minutes = 15)
        val e2 = ep(11, podcast = 8, daysAgo = 2, minutes = 45)
        val plan = AutoAddRules.plan(listOf(news, short, everything), listOf(e1, e2), NOW)
        assertEquals(listOf(10L), plan.upNextTop.map { it.episodeId })
        assertEquals(listOf(11L), plan.upNextBottom.map { it.episodeId })
        assertEquals(listOf(10L), plan.forPlaylist(50).map { it.episodeId })
        assertEquals(e1.publishedAtMillis + 3 * DAY, plan.upNextTop.single().expiresAtMillis)
        assertEquals("News on top", plan.upNextTop.single().ruleName)
    }

    @Test fun oldestFirstWithinADestination() {
        val plan = AutoAddRules.plan(listOf(everything), listOf(ep(1, daysAgo = 1), ep(2, daysAgo = 3), ep(3, daysAgo = 2)), NOW)
        assertEquals(listOf(2L, 3L, 1L), plan.upNextBottom.map { it.episodeId })
    }

    @Test fun disabledAndBrokenRulesAreSkipped() {
        val plan = AutoAddRules.plan(
            listOf(news.copy(enabled = false), short),
            listOf(ep(10, podcast = 7, minutes = 15)),
            NOW,
            playlistExists = { false },
        )
        assertTrue(plan.placements.isEmpty())
    }

    @Test fun playedEpisodesDoNotMatchDefaultRule() {
        val plan = AutoAddRules.plan(listOf(everything), listOf(ep(1, played = true)), NOW)
        assertTrue(plan.placements.isEmpty())
    }

    @Test fun preview() {
        val eps = listOf(ep(1, podcast = 7, daysAgo = 4), ep(2, podcast = 7, daysAgo = 1), ep(3, podcast = 8))
        assertEquals(listOf(2L, 1L), AutoAddRules.preview(news, eps, NOW))
    }
}

class ExpiryAndTrimTest {
    @Test fun expiresAt() {
        assertEquals(10 * DAY, Expiry.expiresAt(7 * DAY, 3))
        assertNull(Expiry.expiresAt(7 * DAY, null))
        assertNull(Expiry.expiresAt(7 * DAY, 0))
        assertNull(Expiry.expiresAt(0, 3))
    }

    @Test fun expiredSkipsStartedAndCurrent() {
        val entries = listOf(
            ExpiringEntry(1, NOW - 1, 0),
            ExpiringEntry(2, NOW - 1, 5_000),
            ExpiringEntry(3, NOW + 1, 0),
            ExpiringEntry(4, null, 0),
            ExpiringEntry(5, NOW - 1, 0),
        )
        assertEquals(listOf(1L), Expiry.expired(entries, NOW, currentId = 5))
    }

    @Test fun trimIntro() {
        assertEquals(45_000L, Trim.startPosition(0, 45))
        assertEquals(120_000L, Trim.startPosition(120_000, 45))
        assertEquals(10L, Trim.startPosition(10, null))
    }

    @Test fun trimOutro() {
        assertFalse(Trim.inOutro(3_000_000, 3_600_000, 60))
        assertTrue(Trim.inOutro(3_540_000, 3_600_000, 60))
        assertFalse(Trim.inOutro(3_590_000, 3_600_000, null))
        assertFalse(Trim.inOutro(3_590_000, 0, 60))
        assertFalse(Trim.inOutro(50_000, 100_000, 60)) // outro longer than half the episode
    }
}
