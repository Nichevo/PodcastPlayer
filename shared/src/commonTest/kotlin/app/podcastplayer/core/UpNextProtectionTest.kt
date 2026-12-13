package app.podcastplayer.core

import app.podcastplayer.core.download.DownloadSettings
import app.podcastplayer.core.download.StoragePlanner
import app.podcastplayer.core.download.StoredEpisode
import app.podcastplayer.core.library.EpisodeFilter
import app.podcastplayer.core.library.EpisodeFilters
import app.podcastplayer.core.library.EpisodeState
import app.podcastplayer.core.rules.ExpiringEntry
import app.podcastplayer.core.rules.Expiry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Downloads of episodes in Up Next must survive every cleanup the storage planner does. */
class UpNextProtectionTest {
    private val mb = 1024L * 1024
    private val day = 86_400_000L
    private val s = DownloadSettings()

    private fun ep(id: Long, podcast: Long = 1, d: Long = id, bytes: Long = 50 * mb, played: Boolean = false, inUpNext: Boolean = false) =
        StoredEpisode(id, podcast, d * day, bytes, played, inUpNext = inUpNext, favourite = false, lastPlayedAtMillis = null)

    @Test fun playedEpisodeInUpNextIsNotDeletedAfterPlaying() {
        val eps = listOf(ep(1, played = true), ep(2, played = true))
        val plan = StoragePlanner.plan(eps, s.copy(deleteAfterPlayed = true), { 3 }, { true }, upNextOrder = listOf(1L))
        assertEquals(listOf(2L), plan.toDelete)
    }

    @Test fun olderThanKeepLatestIsKeptWhenInUpNext() {
        // Keep latest 1: episode 1 is old and would normally be fair game under the cap.
        val eps = listOf(ep(1), ep(2), ep(3, d = 10, bytes = 0))
        val plan = StoragePlanner.plan(eps, s.copy(storageCapBytes = 100 * mb), { 1 }, { true }, upNextOrder = listOf(1L))
        assertFalse(1L in plan.toDelete)
        assertTrue(2L in plan.toDelete)
    }

    @Test fun podcastWithoutAutoDownloadKeepsUpNextFiles() {
        val eps = listOf(ep(1, podcast = 7), ep(2, podcast = 7, played = true))
        val plan = StoragePlanner.plan(eps, s.copy(storageCapBytes = 60 * mb), { 3 }, { false }, upNextOrder = listOf(1L, 2L))
        assertTrue(plan.toDelete.isEmpty())
    }

    @Test fun fullCapNeverEvictsUpNext() {
        // Everything on disk is in Up Next and the cap is already exceeded; a new release wants room.
        val eps = (1L..5L).map { ep(it, played = it % 2 == 0L) } + ep(9, podcast = 2, bytes = 0)
        val plan = StoragePlanner.plan(eps, s.copy(storageCapBytes = 100 * mb), { 1 }, { true }, upNextOrder = (1L..5L).toList())
        assertTrue(plan.toDelete.isEmpty())
        assertFalse(9L in plan.toDownload)
    }

    @Test fun inUpNextFlagProtectsEvenWithoutOrder() {
        val eps = listOf(ep(1, played = true, inUpNext = true), ep(2, played = true))
        val plan = StoragePlanner.plan(eps, s, { 3 }, { true }, upNextOrder = emptyList())
        assertEquals(listOf(2L), plan.toDelete)
    }

    @Test fun upNextEpisodesAlwaysGetDownloadedEvenOverCap() {
        val eps = listOf(ep(1, bytes = 0), ep(2, bytes = 0))
        val plan = StoragePlanner.plan(eps, s.copy(storageCapBytes = 10 * mb), { 0 }, { true }, upNextOrder = listOf(2L, 1L))
        assertEquals(listOf(2L, 1L), plan.toDownload)
    }

    @Test fun noExpiryUnlessARuleSetOne() {
        // Up Next entries added by hand or by a rule without "expire after" have no expiry date.
        val entries = listOf(ExpiringEntry(1, expiresAtMillis = null, positionMs = 0))
        assertTrue(Expiry.expired(entries, nowMillis = Long.MAX_VALUE / 2, currentId = null).isEmpty())
        assertEquals(null, Expiry.expiresAt(1_000, null))
    }

    @Test fun hasTranscriptFilter() {
        val with = EpisodeState(played = false, positionMs = 0, favourite = false, downloaded = false, hasTranscript = true)
        val without = with.copy(hasTranscript = false)
        assertTrue(EpisodeFilters.matches(EpisodeFilter.HAS_TRANSCRIPT, with))
        assertFalse(EpisodeFilters.matches(EpisodeFilter.HAS_TRANSCRIPT, without))
    }
}
