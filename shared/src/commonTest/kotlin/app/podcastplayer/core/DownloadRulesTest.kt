package app.podcastplayer.core

import app.podcastplayer.core.download.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadRulesTest {
    private val s = DownloadSettings()

    @Test fun wifiOnlyWaitsOnCellular() =
        assertEquals(DownloadDecision.WAIT_FOR_WIFI, DownloadRules.decide(s, null, Network.CELLULAR, true, false))

    @Test fun getNowOverridesOnCellular() =
        assertEquals(DownloadDecision.NOW, DownloadRules.decide(s, null, Network.CELLULAR, false, userOverride = true))

    @Test fun podcastOverrideAllowsCellular() = assertEquals(
        DownloadDecision.NOW,
        DownloadRules.decide(s, PodcastDownloadOverrides(network = NetworkPolicy.WIFI_AND_CELLULAR), Network.CELLULAR, true, false),
    )

    @Test fun chargingRequirement() = assertEquals(
        DownloadDecision.WAIT_FOR_CHARGING,
        DownloadRules.decide(s.copy(requireCharging = true), null, Network.WIFI, false, false),
    )

    @Test fun pausedBlocksAutoDownloadsOnWifi() = assertEquals(
        DownloadDecision.PAUSED,
        DownloadRules.decide(s.copy(autoPausedUntil = 5_000), null, Network.WIFI, true, false, nowMillis = 1_000),
    )

    @Test fun getNowWorksWhilePaused() = assertEquals(
        DownloadDecision.NOW,
        DownloadRules.decide(s.copy(autoPausedUntil = DownloadSettings.PAUSED_UNTIL_TURNED_ON), null, Network.WIFI, true, userOverride = true, nowMillis = 1_000),
    )

    @Test fun timedPauseEnds() {
        val paused = s.copy(autoPausedUntil = 5_000)
        assertTrue(paused.autoPaused(4_999))
        assertFalse(paused.autoPaused(5_000))
        assertFalse(s.autoPaused(1_000))
        assertTrue(s.copy(autoPausedUntil = DownloadSettings.PAUSED_UNTIL_TURNED_ON).autoPaused(Long.MAX_VALUE - 1))
        assertEquals(DownloadDecision.NOW, DownloadRules.decide(paused, null, Network.WIFI, true, false, nowMillis = 6_000))
    }

    private val mb = 1024L * 1024

    private fun ep(id: Long, podcast: Long, day: Long, bytes: Long = 0, played: Boolean = false, fav: Boolean = false) =
        StoredEpisode(id, podcast, day * 86_400_000, bytes, played, inUpNext = false, favourite = fav, lastPlayedAtMillis = null)

    @Test fun keepsLatestThreePlusQueue() {
        val eps = (1L..6L).map { ep(it, 1, it) } + ep(10, 2, 1)
        val plan = StoragePlanner.plan(eps, s, { 3 }, { it == 1L }, upNextOrder = listOf(10L, 1L))
        assertEquals(listOf(10L, 1L, 6L, 5L, 4L), plan.toDownload)
        assertTrue(plan.toDelete.isEmpty())
    }

    @Test fun aDownloadTheListenerDeletedStaysDeleted() {
        val eps = listOf(
            ep(1, 1, 1),
            ep(2, 1, 2),
            ep(3, 1, 3).copy(removed = true),
            ep(4, 2, 4).copy(removed = true),
            ep(5, 3, 5).copy(removed = true, inPlaylist = true),
        )
        // One of the show's two newest, one in Up Next and one in a playlist. No older episode takes their place.
        val plan = StoragePlanner.plan(eps, s, { 2 }, { it == 1L }, upNextOrder = listOf(4L))
        assertEquals(listOf(2L), plan.toDownload)
    }

    @Test fun deletesPlayedButNeverQueuedOrFavourite() {
        val eps = listOf(
            ep(1, 1, 1, bytes = 50 * mb, played = true),
            ep(2, 1, 2, bytes = 50 * mb, played = true),
            ep(3, 1, 3, bytes = 50 * mb, played = true, fav = true),
        )
        val plan = StoragePlanner.plan(eps, s, { 3 }, { true }, upNextOrder = listOf(2L))
        assertEquals(listOf(1L), plan.toDelete)
    }

    @Test fun capMakesRoomFromUnwantedFiles() {
        val settings = s.copy(storageCapBytes = 150 * mb, deleteAfterPlayed = false)
        val eps = listOf(
            ep(1, 1, 1, bytes = 50 * mb, played = true),
            ep(2, 1, 2, bytes = 50 * mb),
            ep(3, 2, 3, bytes = 50 * mb),
            ep(4, 3, 10),
        )
        val plan = StoragePlanner.plan(eps, settings, { 1 }, { true }, upNextOrder = emptyList())
        assertEquals(listOf(4L), plan.toDownload)
        assertEquals(listOf(1L), plan.toDelete)
        assertFalse(2L in plan.toDelete)
    }

    @Test fun cleaningUpGetsUnderALoweredCap() {
        val settings = s.copy(storageCapBytes = 100 * mb, deleteAfterPlayed = false)
        val eps = listOf(
            ep(1, 1, 1, bytes = 50 * mb),
            ep(2, 1, 2, bytes = 50 * mb, played = true),
            ep(3, 1, 3, bytes = 50 * mb),
            ep(4, 1, 4, bytes = 50 * mb),
        )
        fun plan(enforce: Boolean) = StoragePlanner.plan(eps, settings, { 1 }, { true }, upNextOrder = listOf(1L), enforceCap = enforce)
        // Played first, then the oldest unplayed one outside the rules; Up Next and the latest stay.
        assertEquals(listOf(2L, 3L), plan(true).toDelete)
        // By itself, nothing goes until the room is needed.
        assertTrue(plan(false).toDelete.isEmpty())
    }

    @Test fun playlistEpisodesComeAfterLatestAndAreKept() {
        val eps = listOf(
            ep(1, 1, 1).copy(inPlaylist = true),
            ep(2, 1, 2, bytes = 50 * mb, played = false).copy(inPlaylist = true),
            ep(3, 1, 5),
        )
        val plan = StoragePlanner.plan(eps, s, { 1 }, { true }, upNextOrder = emptyList())
        assertEquals(listOf(3L, 1L), plan.toDownload)
        assertTrue(plan.toDelete.isEmpty())
    }
}
