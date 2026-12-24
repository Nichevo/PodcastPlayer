package app.podcastplayer.core

import app.podcastplayer.core.transcript.PartialTranscript
import app.podcastplayer.core.transcript.TranscribePlan
import app.podcastplayer.core.transcript.TranscribePlan.Candidate
import app.podcastplayer.core.transcript.TranscribePlan.Have
import app.podcastplayer.core.transcript.TranscribePlan.Need
import app.podcastplayer.core.transcript.TranscribePlan.Tier
import app.podcastplayer.core.transcript.TranscriptSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranscribePlanTest {
    @Test fun upNextThenUsualShowsAndNothingElse() {
        val downloaded = listOf(
            Candidate(1, podcastId = 10, publishedAt = 100, played = false), // usual, older
            Candidate(2, podcastId = 20, publishedAt = 500, played = false), // not usual, newest
            Candidate(3, podcastId = 10, publishedAt = 300, played = false), // usual, newer
            Candidate(4, podcastId = 10, publishedAt = 400, played = true),  // played: skipped
            Candidate(5, podcastId = 30, publishedAt = 200, played = false), // in Up Next
        )
        val plan = TranscribePlan.order(upNext = listOf(5, 9), downloaded = downloaded, usualShows = setOf(10))
        assertEquals(listOf(5L, 9L, 3L, 1L), plan.map { it.episodeId })
        assertEquals(listOf(Tier.UP_NEXT, Tier.UP_NEXT, Tier.USUAL, Tier.USUAL), plan.map { it.tier })

        val all = TranscribePlan.order(listOf(5, 9), downloaded, setOf(10), includeOthers = true)
        assertEquals(listOf(5L, 9L, 3L, 1L, 2L), all.map { it.episodeId })
        assertEquals(Tier.OTHER, all.last().tier)
    }

    @Test fun unknownUsualShowsMeansUpNextOnly() {
        val plan = TranscribePlan.order(listOf(7), listOf(Candidate(1, 10, 1, false), Candidate(2, 20, 2, false)), null)
        assertEquals(listOf(7L), plan.map { it.episodeId })
    }

    @Test fun onlyTheNewestRecentEpisodesOfEachUsualShow() {
        val downloaded = (1L..5L).map { Candidate(it, podcastId = 10, publishedAt = it * 100, played = false) } +
            Candidate(6, podcastId = 20, publishedAt = 250, played = false) +
            Candidate(7, podcastId = 20, publishedAt = 50, played = false)
        val plan = TranscribePlan.order(emptyList(), downloaded, setOf(10, 20), perShow = 2, sinceMs = 100)
        assertEquals(listOf(5L, 4L, 6L), plan.map { it.episodeId })
    }

    @Test fun publisherTranscriptIsRedoneForAdsOnlyWhereItMatters() {
        fun need(have: Have, tier: Tier, findAds: Boolean = true, autoSkip: Boolean = false, feed: Boolean = true) =
            TranscribePlan.need(have, tier, feedAvailable = feed, fetchFeed = true, findAds = findAds, autoSkip = autoSkip)

        assertEquals(Need.FEED_FIRST, need(Have.NOTHING, Tier.UP_NEXT))
        assertEquals(Need.TRANSCRIBE, need(Have.NOTHING, Tier.UP_NEXT, feed = false))
        assertEquals(Need.UPGRADE, need(Have.FEED, Tier.UP_NEXT))
        assertEquals(Need.UPGRADE, need(Have.FEED, Tier.USUAL))
        assertEquals(Need.NONE, need(Have.FEED, Tier.OTHER))
        assertEquals(Need.UPGRADE, need(Have.FEED, Tier.OTHER, autoSkip = true))
        assertEquals(Need.NONE, need(Have.FEED, Tier.UP_NEXT, findAds = false))
        assertEquals(Need.TRANSCRIBE, need(Have.FEED_FAILED, Tier.OTHER))
        assertEquals(Need.NONE, need(Have.ON_DEVICE, Tier.UP_NEXT))
        assertEquals(Need.NONE, need(Have.ON_DEVICE_FAILED, Tier.UP_NEXT))
    }

    @Test
    fun aDeletedTranscriptIsNotMadeAgain() {
        for (tier in Tier.entries) {
            assertEquals(Need.NONE, TranscribePlan.need(Have.DELETED, tier, feedAvailable = true, fetchFeed = true, findAds = true, autoSkip = true))
        }
    }

    @Test
    fun unfinishedWorkIsOnlyResumedOnTheSameFile() {
        val p = PartialTranscript("base.en", 60_000, emptyList(), audioBytes = 1000)
        assertTrue(p.fits("base.en", 1000))
        assertFalse(p.fits("base.en", 1001))
        assertFalse(p.fits("small.en", 1000))
        // Saved by an older version, which didn't record the size.
        assertTrue(p.copy(audioBytes = 0).fits("base.en", 1001))
    }

    @Test
    fun aTranscriptOfAnEarlierDownloadNoLongerMatchesTheFile() {
        assertFalse(TranscriptSource.matchesFile(TranscriptSource.OTHER_COPY))
        assertTrue(TranscriptSource.matchesFile(TranscriptSource.PC))
    }
}
