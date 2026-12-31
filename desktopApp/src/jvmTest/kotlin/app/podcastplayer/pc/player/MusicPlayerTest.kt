package app.podcastplayer.pc.player

import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongBuilder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** What's done to a song's sound, and which folders are looked through for which kind. */
class MusicPlayerTest {
    @Test
    fun loudnessAndFades() {
        assertEquals(emptyList(), MusicPlayer.filters(200_000, 0, 0.0, fadeIn = false, fadeOut = false))
        assertEquals(listOf("volume=-6.50dB"), MusicPlayer.filters(200_000, 0, -6.5, fadeIn = false, fadeOut = false))
        assertEquals(listOf("volume=3.00dB", "alimiter=limit=0.95:level=disabled:latency=1", "afade=t=in:d=1.5", "afade=t=out:st=197.00:d=3"), MusicPlayer.filters(200_000, 0, 3.0, fadeIn = true, fadeOut = true))
        // Started in the middle, the end comes sooner, and there's nothing to fade in.
        assertEquals(listOf("afade=t=out:st=97.00:d=3"), MusicPlayer.filters(200_000, 100_000, 0.0, fadeIn = true, fadeOut = true))
    }

    @Test
    fun anAlbumThatRunsOnIsntBlended() {
        fun song(album: String, track: Int, disc: Int = 0) = Song("$album$disc$track", "t", albumId = album, track = track, disc = disc)
        assertEquals(Join.NONE, MusicPlayer.how(song("a", 1), song("a", 2), Join.BLEND))
        assertEquals(Join.NONE, MusicPlayer.how(song("a", 9, 1), song("a", 1, 2), Join.BLEND))
        assertEquals(Join.BLEND, MusicPlayer.how(song("a", 1), song("a", 3), Join.BLEND))
        assertEquals(Join.BLEND, MusicPlayer.how(song("a", 1), song("b", 2), Join.BLEND))
        assertEquals(Join.PAUSE, MusicPlayer.how(song("a", 1), song("a", 2), Join.PAUSE))
    }

    @Test
    fun musicFoldersAreLeftOutOfTheBooks() {
        val dir = Files.createTempDirectory("media").toFile()
        try {
            listOf("Books/tale.mp3", "Music/Album/1.mp3", "Music/Album/2.flac", "Music/bought.m4p", "Music/book.m4b").forEach { dir.resolve(it).apply { parentFile.mkdirs(); writeText("x") } }
            val music = dir.resolve("Music")
            assertEquals(listOf("tale.mp3"), BookScan.files(dir, skip = setOf(music.path)).audio.map { it.name })
            val songs = BookScan.files(music, kinds = SongBuilder.AUDIO, lockedKinds = SongBuilder.LOCKED)
            assertEquals(setOf("1.mp3", "2.flac"), songs.audio.map { it.name }.toSet())
            assertEquals(1, songs.locked)
        } finally {
            dir.deleteRecursively()
        }
    }
}
