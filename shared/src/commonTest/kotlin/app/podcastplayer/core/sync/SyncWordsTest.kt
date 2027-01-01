package app.podcastplayer.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncWordsTest {
    private val now = 100_000_000L
    private fun line(s: PhoneSyncState) = SyncWords.phone(s, now) { "at 2:41 PM" }

    @Test
    fun thePhonesLine() {
        assertEquals("Checking with the PC", line(PhoneSyncState()))
        assertEquals("In step with the PC · just now", line(PhoneSyncState(lookedAt = now - 9_000, pcHeardAt = now - 200_000)))
        assertEquals("In step with the PC · at 2:41 PM", line(PhoneSyncState(lookedAt = now - 90_000, pcHeardAt = now - 200_000)))
        assertEquals("PC last heard from at 2:41 PM", line(PhoneSyncState(lookedAt = now, pcHeardAt = now - 21 * 60_000)))
        assertEquals("Can't reach Dropbox. Changes wait here. Tap to try again.", line(PhoneSyncState(lookedAt = 5, pcHeardAt = 5, problem = SyncWords.NO_DROPBOX)))
        assertEquals("Syncing with the PC", line(PhoneSyncState(problem = SyncWords.NO_DROPBOX, busy = true)))
    }

    @Test
    fun whatThePcDid() {
        fun words(a: String, b: String) = UpNextNews.between(a.map { "$it" }, b.map { "$it" })?.words
        assertNull(words("abc", "abc"))
        assertEquals("1 episode added on the PC", words("abc", "axbc"))
        assertEquals("2 episodes removed on the PC", words("abc", "b"))
        assertEquals("1 episode added and 1 removed on the PC", words("abc", "abx"))
        assertEquals("New order from the PC", words("abc", "cab"))
        assertEquals("3 episodes added on the PC", (UpNextNews(added = 1) + UpNextNews(added = 2)).words)
    }

    @Test
    fun whatThePhoneHasNotSeen() {
        fun phone(vararg k: String, seen: Long) = SyncSnapshot(device = SyncFiles.DEVICE_PHONE, writtenAt = 1, upNext = k.toList(), seenUpNextAt = seen)
        val mine = listOf("a", "b", "c")
        assertEquals(1, SyncWords.waiting(mine, 50, phone("a", "b", seen = 40)))
        assertEquals(0, SyncWords.waiting(mine, 50, phone("c", "a", "b", seen = 40)))
        assertEquals(3, SyncWords.waiting(mine, 50, phone("a", "x", seen = 40)))
        assertNull(SyncWords.waiting(mine, 50, phone("a", "b", "c", seen = 40)))
        // It has seen the list, and left one out.
        assertNull(SyncWords.waiting(mine, 50, phone("a", "b", seen = 50)))
        assertNull(SyncWords.waiting(mine, 50, null))
    }
}
