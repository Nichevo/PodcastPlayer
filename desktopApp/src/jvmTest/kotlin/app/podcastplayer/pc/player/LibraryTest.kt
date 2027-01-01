package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.sync.SyncSnapshot
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryTest {
    private fun ep(k: String, played: Boolean = false) =
        SyncEpisode(key = k, feedUrl = "https://example.com/feed", guid = k, title = k, positionMs = if (played) 900 else 0, played = played, updatedAt = 5)

    private fun library(data: LibraryData): Library {
        val f = File.createTempFile("library", ".json").apply { deleteOnExit() }
        f.writeText(SyncFiles.json.encodeToString(LibraryData.serializer(), data))
        return Library(f)
    }

    @Test
    fun aPlayedEpisodeAddedToUpNextIsToHearAgain() {
        val lib = library(LibraryData(episodes = mapOf("a" to ep("a", played = true))))
        lib.addToUpNext(ep("a"), next = false)
        val a = lib.episode("a")!!
        assertEquals(listOf("a"), lib.data.value.upNext)
        assertFalse(a.played)
        assertEquals(0, a.positionMs)
        assertTrue(a.updatedAt > 5)
    }

    @Test
    fun playNextGoesAfterWhatThePhoneIsPlaying() {
        val eps = listOf("a", "b", "x").associateWith { ep(it) }
        val phone = SyncSnapshot(device = SyncFiles.DEVICE_PHONE, writtenAt = 1, nowPlaying = "a")
        val lib = library(LibraryData(phone = phone, episodes = eps, upNext = listOf("a", "b")))
        lib.addToUpNext(ep("x"), next = true)
        assertEquals(listOf("a", "x", "b"), lib.data.value.upNext)
        // What plays here counts first.
        lib.setNowPlaying("b")
        lib.addToUpNext(ep("x"), next = true)
        assertEquals(listOf("a", "b", "x"), lib.data.value.upNext)
    }
}
