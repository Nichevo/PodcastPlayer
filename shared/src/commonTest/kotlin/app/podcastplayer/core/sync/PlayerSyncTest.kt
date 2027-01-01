package app.podcastplayer.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlayerSyncTest {
    private fun ep(key: String, pos: Long = 0, played: Boolean = false, at: Long = 0) =
        SyncEpisode(key = key, feedUrl = "f", guid = key, title = key, positionMs = pos, played = played, updatedAt = at)

    @Test
    fun stampUsesDeviceTimeUnlessStateChangedWithoutIt() {
        val published = ep("a", pos = 1000, at = 500)
        // First time: the device's own time.
        assertEquals(300, PlayerSync.stamp(ep("a", 10), 300, null, 9999))
        // Same state: keeps the published time.
        assertEquals(500, PlayerSync.stamp(ep("a", 1000), 100, published, 9999))
        // Played further: the device's newer time.
        assertEquals(800, PlayerSync.stamp(ep("a", 5000), 800, published, 9999))
        // Marked unplayed (state changed, no newer time): now.
        assertEquals(9999, PlayerSync.stamp(ep("a", 0), 400, published, 9999))
    }

    @Test
    fun upNextStamp() {
        assertEquals(50, PlayerSync.upNextStamp(listOf("a"), null, 0, 50))
        assertEquals(10, PlayerSync.upNextStamp(listOf("a", "b"), listOf("a", "b"), 10, 50))
        assertEquals(50, PlayerSync.upNextStamp(listOf("b", "a"), listOf("a", "b"), 10, 50))
    }

    @Test
    fun appliesOnlyNewerDifferentStates() {
        val local = mapOf("a" to ep("a", 100, at = 10), "b" to ep("b", 100, at = 30), "c" to ep("c", 100, at = 10))
        val remote = listOf(
            ep("a", 900, at = 20), // newer and different: take
            ep("b", 900, at = 20), // older: keep ours
            ep("c", 100, at = 40), // newer but same: nothing to do
            ep("d", 50, at = 5), // unknown here: take
        )
        assertEquals(listOf("a", "d"), PlayerSync.toApply(remote) { local[it] }.map { it.key })
    }

    @Test
    fun upNextAndEvents() {
        val remote = SyncSnapshot(
            device = SyncFiles.DEVICE_PC, writtenAt = 1, upNextUpdatedAt = 100,
            events = listOf(SyncEvent("a", "PAUSE", 30, 0), SyncEvent("a", "PLAY", 10, 0), SyncEvent("a", "SEEK", 20, 0)),
        )
        assertTrue(PlayerSync.takeUpNext(remote, 50))
        assertFalse(PlayerSync.takeUpNext(remote, 100))
        assertFalse(PlayerSync.takeUpNext(null, 0))
        assertEquals(listOf(20L, 30L), PlayerSync.newEvents(remote, 10).map { it.atMillis })
        val many = List(PlayerSync.MAX_EVENTS + 5) { SyncEvent("a", "PLAY", it.toLong(), 0) }
        assertEquals(5L, PlayerSync.trimEvents(many).first().atMillis)
    }

    @Test
    fun episodesUpNextFirstThenRecent() {
        val all = listOf(ep("x", at = 5), ep("q2", at = 1), ep("y", at = 9), ep("q1", at = 2))
        assertEquals(listOf("q1", "q2", "y", "x"), PlayerSync.pickEpisodes(all, listOf("q1", "q2", "missing")).map { it.key })
    }

    @Test
    fun snapshotRoundTrip() {
        val s = SyncSnapshot(
            device = SyncFiles.DEVICE_PHONE, writtenAt = 7, podcasts = listOf(SyncPodcast("f", "Show", speed = 2f)),
            upNext = listOf("a"), upNextUpdatedAt = 3, episodes = listOf(ep("a", 10, at = 2)), defaultSpeed = 2f,
        )
        val back = SyncSnapshot.parse(s.toJson())
        assertNotNull(back)
        assertEquals(s, back)
        assertEquals(null, SyncSnapshot.parse("nonsense"))
    }

    @Test
    fun mergeKeepsTheOtherDevicesAdditions() {
        // PC added "x" after "b"; the phone then moved "c" to the top, so its list is newer.
        val phone = listOf("c", "a", "b")
        val pc = listOf("a", "b", "x", "c")
        assertEquals(listOf("c", "a", "b", "x"), PlayerSync.mergeUpNext(phone, pc, otherBase = listOf("a", "b", "c")))
    }

    @Test
    fun mergeKeepsTheOtherDevicesRemovals() {
        val merged = PlayerSync.mergeUpNext(listOf("b", "a", "c"), listOf("a", "c"), otherBase = listOf("a", "b", "c"))
        assertEquals(listOf("a", "c"), merged)
    }

    @Test
    fun mergeWithNoOtherChangeIsTheWinner() {
        assertEquals(listOf("b", "a"), PlayerSync.mergeUpNext(listOf("b", "a"), listOf("a", "b"), otherBase = listOf("a", "b")))
        assertEquals(listOf("b", "a"), PlayerSync.mergeUpNext(listOf("b", "a"), listOf("z"), otherBase = null))
    }

    @Test
    fun mergeAddsAtTheTopWhenNothingCameBefore() {
        assertEquals(listOf("n", "a"), PlayerSync.mergeUpNext(listOf("a"), listOf("n", "a"), otherBase = listOf("a")))
    }

    @Test
    fun mergeKeepsTheOtherDevicesMoves() {
        val base = listOf("a", "b", "c", "d")
        // The PC moved "d" to the top; then the phone's rules added "n" at the end.
        assertEquals(listOf("d", "a", "b", "c", "n"), PlayerSync.mergeUpNext(base + "n", listOf("d", "a", "b", "c"), base, base))
        // The PC moved "a" to the end; the phone finished "b".
        assertEquals(listOf("c", "d", "a"), PlayerSync.mergeUpNext(listOf("a", "c", "d"), listOf("b", "c", "d", "a"), base, base))
        // Neighbours swapped.
        assertEquals(listOf("b", "a", "c", "d", "n"), PlayerSync.mergeUpNext(base + "n", listOf("b", "a", "c", "d"), base, base))
    }

    @Test
    fun anEpisodeMovedOnBothStaysWhereTheWinnerHasIt() {
        val base = listOf("a", "b", "c", "d")
        assertEquals(listOf("d", "a", "b", "c"), PlayerSync.mergeUpNext(listOf("d", "a", "b", "c"), listOf("a", "d", "b", "c"), base, base))
        // Different ones moved: both moves are kept.
        assertEquals(listOf("d", "b", "c", "a"), PlayerSync.mergeUpNext(listOf("d", "a", "b", "c"), listOf("b", "c", "d", "a"), base, base))
    }

    @Test
    fun anOrderTakenOverIsNoMoveOfItsOwn() {
        // The phone moved "c" up and published it; the PC took that over. Then the phone moved "c" down again.
        val published = listOf("c", "a", "b")
        assertEquals(listOf("a", "b", "c"), PlayerSync.mergeUpNext(listOf("a", "b", "c"), published, listOf("a", "b", "c", "x"), published))
    }

    @Test
    fun aRemovedEpisodeDoesNotComeBackThroughAMove() {
        val base = listOf("a", "b", "c")
        assertEquals(listOf("a", "b"), PlayerSync.mergeUpNext(listOf("a", "b"), listOf("c", "a", "b"), base, base))
    }

    @Test
    fun aChangeKeepsTheTimeItWasMade() {
        assertEquals(40, PlayerSync.changeTime(40, lastSyncAt = 30, now = 50))
        assertEquals(50, PlayerSync.changeTime(20, lastSyncAt = 30, now = 50))
        assertEquals(50, PlayerSync.changeTime(90, lastSyncAt = 30, now = 50))
    }

    @Test
    fun oneShowChangeThatFailsDoesNotHoldUpTheRest() {
        val bad = PodcastChange("https://example.com/bad", at = 10, subscribe = true)
        val good = PodcastChange("https://example.com/good", autoAdd = true, at = 20)
        val pc = SyncSnapshot(device = SyncFiles.DEVICE_PC, writtenAt = 30, podcastChanges = listOf(good, bad))
        assertEquals(listOf(bad, good), PlayerSync.dueChanges(pc, 0, emptySet()))
        // Applied out of order: the older one is still due.
        assertEquals(listOf(bad), PlayerSync.dueChanges(pc, 0, setOf(PlayerSync.changeId(good))))
        assertEquals(listOf(good), PlayerSync.dueChanges(pc, 10, emptySet()))
        assertEquals(emptyList(), PlayerSync.dueChanges(null, 0, emptySet()))
    }
}
