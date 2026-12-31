package app.podcastplayer.core

import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicPc
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongQueue
import kotlin.test.Test
import kotlin.test.assertEquals

/** A song whose tags were put right keeps what's known about it, under its new id. */
class SongMovesTest {
    private val to = mapOf("old" to "new")

    @Test
    fun movedTwiceAndBack() {
        assertEquals(mapOf("a" to "c", "b" to "c"), SongMoves.add(mapOf("a" to "b"), mapOf("b" to "c")))
        assertEquals(mapOf("b" to "a"), SongMoves.add(mapOf("a" to "b"), mapOf("b" to "a")))
    }

    @Test
    fun playsAndDaysAddUp() {
        // The phone played it under both ids before it knew.
        assertEquals(mapOf("new" to SongPlays(5, 20), "x" to SongPlays(1, 1)), SongMoves.plays(mapOf("old" to SongPlays(3, 10), "x" to SongPlays(1, 1), "new" to SongPlays(2, 20)), to))
        val days = listOf(MusicDay(7, "old", ms = 100, plays = 1, betweenMs = 40), MusicDay(7, "new", ms = 50, plays = 1), MusicDay(8, "old", ms = 5))
        assertEquals(listOf(MusicDay(7, "new", ms = 150, plays = 2, betweenMs = 40), MusicDay(8, "new", ms = 5)), SongMoves.days(days, to))
        assertEquals(SongMoves.days(days, to), SongMoves.days(SongMoves.days(days, to), to))
    }

    @Test
    fun playlistsWishesAndQueue() {
        val s = SongMoves.shared(
            SharedMusic(listOf(Playlist("p", "P", listOf("x", "old", "new"), changedAt = 5)), wishes = mapOf("song:old" to BookWish(true, 9), "song:new" to BookWish(false, 3), "list:old" to BookWish(true, 1)), never = mapOf("old" to BookWish(true, 2))), to,
        )
        assertEquals(listOf("x", "new"), s.playlists.single().songs)
        assertEquals(5, s.playlists.single().changedAt)
        assertEquals(mapOf("song:new" to BookWish(true, 9), "list:old" to BookWish(true, 1)), s.wishes)
        assertEquals(setOf("new"), s.never.keys)
        assertEquals(SongQueue(listOf("x", "new"), listOf("new", "x"), 1), SongMoves.queue(SongQueue(listOf("x", "old"), listOf("old", "x"), 1), to))
        assertEquals(GapState(setOf("new"), "new", mapOf("e" to listOf("new")), mapOf("f" to listOf("x", "new"))), SongMoves.gap(GapState(setOf("old"), "old", mapOf("e" to listOf("old")), mapOf("f" to listOf("x", "old"))), to))
        assertEquals(to, MusicPc.parse(MusicPc(moved = to).toJson())?.moved)
    }
}
