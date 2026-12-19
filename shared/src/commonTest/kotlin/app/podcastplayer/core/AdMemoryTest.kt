package app.podcastplayer.core

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdMemory
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdMemoryTest {
    private fun line(startSec: Int, endSec: Int, text: String) = TranscriptSegment(startSec * 1000L, endSec * 1000L, text)

    // An ad read with no sponsor phrase the rules would catch on their own.
    private val adLines = listOf(
        "Tired of juggling a dozen tabs to plan one simple weekend away?",
        "Tidewise puts your tickets, rooms and tables in a single tidy timeline.",
        "Try it on your next trip and see how much calmer the planning feels.",
    )

    private val lastWeek = listOf(
        line(0, 20, "Welcome to the show, this week we are talking about lighthouses."),
        line(20, 30, adLines[0]),
        line(30, 40, adLines[1]),
        line(40, 50, adLines[2]),
        line(50, 80, "Right, lighthouses. The first ones were simply fires on hills."),
    )

    private val thisWeek = listOf(
        line(0, 25, "Welcome to the show, today it's all about canal locks and boats."),
        line(25, 60, "Locks raise and lower boats between stretches of water."),
        line(60, 70, "Tired of juggling a dozen tabs to plan one simple weekend away?"),
        line(70, 80, "Tidewise puts your tickets rooms and tables in a single tidy timeline"),
        line(80, 92, adLines[2]),
        line(92, 120, "So, back to canals. The oldest locks are in China."),
    )

    @Test fun spotsAnAdHeardInAnEarlierEpisode() {
        val memory = AdMemory()
        assertTrue(memory.learn(lastWeek, listOf(AdSegment(20_000, 50_000, AdDetector.SOURCE_AI, 0.9f))))
        val found = memory.find(thisWeek)
        assertEquals(1, found.size)
        assertEquals(60_000L, found[0].startMs)
        assertEquals(92_000L, found[0].endMs)
        assertEquals(AdDetector.SOURCE_KNOWN, found[0].source)
    }

    @Test fun doesNotLearnFromUnsureAdsOrTheShowsOwnWording() {
        val memory = AdMemory()
        // Not sure enough to learn from (a show's own plug, a weak rule-based match).
        memory.learn(lastWeek, listOf(AdSegment(20_000, 50_000, AdDetector.SOURCE_AI, 0.45f)))
        assertEquals(0, memory.size)
        // "Welcome to the show" wording is in an ad here, but also in normal talk: not learned.
        val episode = lastWeek + line(80, 95, "Welcome to the show, this week we are talking about lighthouses.")
        memory.learn(episode, listOf(AdSegment(0, 50_000, AdDetector.SOURCE_AI, 0.9f)))
        assertTrue(memory.find(listOf(line(0, 20, "Welcome to the show, this week we are talking about lighthouses."))).isEmpty())
    }

    @Test fun forgetsOldestWhenFull() {
        val memory = AdMemory(capacity = 5)
        memory.learn(lastWeek, listOf(AdSegment(20_000, 50_000, AdDetector.SOURCE_AI, 0.9f)))
        assertEquals(5, memory.size)
        val saved = memory.fingerprints()
        assertEquals(saved, AdMemory(saved, capacity = 5).fingerprints())
    }

    @Test fun aHandSkipPastAnAdTeachesIt() {
        val episode = listOf(
            line(0, 20, "Welcome to the show, this week we are talking about lighthouses."),
            line(20, 30, "This episode is brought to you by Tidewise."),
            line(30, 40, adLines[1]),
            line(40, 50, adLines[2]),
            line(50, 80, "Right, lighthouses. The first ones were simply fires on hills."),
        )
        val memory = AdMemory()
        // Skipping ordinary talk teaches nothing.
        assertEquals(null, memory.skippedAd(episode, 50_000, 80_000))
        // Skipping the sponsor read does, from its first ad-sounding line.
        val ad = memory.skippedAd(episode, 5_000, 52_000)
        assertEquals(20_000L, ad?.startMs)
        assertEquals(50_000L, ad?.endMs)
        assertTrue(memory.learn(episode, listOf(ad!!)))
        assertEquals(1, memory.find(thisWeek).size)

        // Going back into it un-teaches it.
        assertTrue(memory.forget(thisWeek, AdSegment(60_000, 92_000, AdDetector.SOURCE_KNOWN, 0.85f)))
        assertTrue(memory.find(thisWeek).isEmpty())
    }
}
