package app.podcastplayer.core

import app.podcastplayer.core.music.Added
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.music.GapEvery
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.Gaps
import app.podcastplayer.core.music.M3u
import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.music.MusicCatalogue
import app.podcastplayer.core.music.MusicDays
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.MusicSync
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.MusicStats
import app.podcastplayer.core.music.Played
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongBuilder
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.music.Songs
import app.podcastplayer.core.stats.PeriodKind
import app.podcastplayer.core.stats.Periods
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Songs, playlists and the music between podcasts. All songs are made up. */
class MusicTest {
    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun song(path: String, vararg tags: Pair<String, String>, ms: Long = 200_000, added: Long = 0) = SongBuilder.build(path, tags.toMap(), ms, 1, added)

    @Test
    fun marksFromAWebPageAreRead() {
        val s = song("a.mp3", "title" to "Salt &amp; Smoke", "artist" to "Finch & Vane", "album" to "It&#39;s &quot;Late&quot;")
        assertEquals(listOf("Salt & Smoke", "Finch & Vane", "It's \"Late\""), listOf(s.title, s.artist, s.album))
        assertEquals("&lt;", song("a.mp3", "title" to "&amp;lt;").title)
    }

    @Test
    fun tagsMakeASong() {
        val s = song("x/y.mp3", "title" to "Paper Lanterns", "artist" to "The Low Tides", "album" to "Harbour Songs", "genre" to "Indie; Folk", "date" to "2019-05-03", "track" to "3/12", "disc" to "1/2", "replaygain_track_gain" to "-7.50 dB")
        assertEquals(listOf("Paper Lanterns", "The Low Tides", "Harbour Songs"), listOf(s.title, s.artist, s.album))
        assertEquals(listOf("Indie", "Folk"), s.genres)
        assertEquals(listOf(2019, 1, 3), listOf(s.year, s.disc, s.track))
        assertEquals(-5.5, s.gainDb)
    }

    @Test
    fun namesOfFilesAndFoldersHelpOut() {
        val a = song("Mara Quill/Night Lines/CD 2/04 - Slow Train North.mp3")
        assertEquals(listOf("Slow Train North", "Mara Quill", "Night Lines", 2, 4), listOf(a.title, a.artist, a.album, a.disc, a.track))
        val b = song("Mixed/07. Ines Adair - Kitchen_Radio.mp3")
        assertEquals(listOf("Kitchen Radio", "Ines Adair", ""), listOf(b.title, b.artist, b.album))
        assertEquals("99 Lamps" to 0, song("99 Lamps.mp3").let { it.title to it.track })
        assertEquals("Lamps" to 9, song("09 Lamps.mp3").let { it.title to it.track })
        assertEquals("1979", song("1979.mp3").title)
    }

    @Test
    fun theSameSongElsewhereIsTheSame() {
        val tags = arrayOf("title" to "Boxes", "artist" to "Orla Finch", "album" to "Departures")
        assertEquals(song("a/b.mp3", *tags).id, song("c/d.flac", *tags, ms = 200_400).id)
        assertNotEquals(song("a/b.mp3", *tags).id, song("a/b.mp3", *tags, ms = 260_000).id)
    }

    @Test
    fun albumsStayTogether() {
        val mixed = listOf(
            song("Hits/1.mp3", "title" to "A", "artist" to "One", "album" to "Hits", "track" to "2"),
            song("Hits/2.mp3", "title" to "B", "artist" to "Two", "album" to "Hits", "track" to "1"),
            song("Other/1.mp3", "title" to "C", "artist" to "Three", "album" to "Hits"),
        )
        val albums = Songs.albums(mixed)
        assertEquals(listOf(listOf("C"), listOf("B", "A")), albums.map { a -> a.songs.map { it.title } }.sortedBy { it.size })
        assertEquals("Various artists", albums.first { it.songs.size == 2 }.artist)
        val guest = song("q/1.mp3", "title" to "D", "artist" to "One feat. Two", "album_artist" to "One", "album" to "Z")
        assertEquals(listOf("One", "Three", "Two"), Songs.artists(mixed + guest).map { it.name })
        assertEquals(listOf("No"), Songs.genres(mixed).map { it.name.ifBlank { "No" } })
    }

    private val some = listOf(
        song("1.mp3", "title" to "The Ferry", "artist" to "B", "genre" to "Folk", "date" to "2019", added = now - 10 * day),
        song("2.mp3", "title" to "Boxes", "artist" to "A", "genre" to "Indie", "date" to "2021", added = now - 700 * day),
        song("3.mp3", "title" to "Coins", "artist" to "The A", "genre" to "folk", "date" to "2015", added = now - 200 * day),
        song("4.mp3", "title" to "Dust", "artist" to "C", added = now - 700 * day),
    )
    private val plays = mapOf(some[0].id to SongPlays(12, now - day), some[1].id to SongPlays(1, now - 100 * day))
    private fun SongRule.titles() = apply(some, plays, now).map { it.title }

    @Test
    fun filtersAndOrder() {
        assertEquals(listOf("Boxes", "Coins", "Dust", "The Ferry"), SongRule().titles())
        assertEquals(listOf("Coins", "The Ferry"), SongRule().toggle(SongFacet.GENRE, "folk").titles())
        assertEquals(listOf("Coins"), SongRule().toggle(SongFacet.GENRE, "folk").toggle(SongFacet.PLAYED, Played.NEVER.name).titles())
        assertEquals(listOf("The Ferry", "Boxes"), SongRule(sort = SongSort.PLAYS, down = true, limit = 2).titles())
        assertEquals(listOf("Coins"), SongRule(words = "FOLK coi").titles())
        assertEquals(listOf("Boxes", "Coins", "Dust"), Playlist.first(now)[0].rule!!.titles().sorted())
        assertEquals(listOf("The Ferry", "Coins"), Playlist.first(now)[1].rule!!.titles())
        assertEquals("Folk · Added in the last year · At most 5".lowercase(), SongRule(limit = 5).toggle(SongFacet.GENRE, "folk").toggle(SongFacet.ADDED, Added.YEAR.name).label.lowercase())
    }

    @Test
    fun countsAreForTheOtherFilters() {
        val o = SongRule().toggle(SongFacet.GENRE, "folk").options(some, plays, now)
        assertEquals(listOf("Folk" to 2, "Indie" to 1, "No genre" to 1), o.getValue(SongFacet.GENRE).map { it.label to it.count })
        assertEquals(listOf("2010s" to 2), o.getValue(SongFacet.YEARS).map { it.label to it.count })
    }

    @Test
    fun songsMoveTogether() {
        val p = Playlist("p", "P", listOf("a", "b", "c", "d", "e"))
        assertEquals("bacde", p.moved(setOf("b"), -1).songs.joinToString(""))
        assertEquals("acbde", p.moved(setOf("b"), 1).songs.joinToString(""))
        assertEquals("bdace", p.moved(setOf("b", "d"), -1).songs.joinToString(""))
        assertEquals("acebd", p.moved(setOf("b", "d"), 1).songs.joinToString(""))
        assertEquals("eabcd", p.moved(setOf("e"), -100).songs.joinToString(""))
        assertEquals(p, p.moved(setOf("a"), -1))
        assertEquals("abcdef", p.with(listOf("a", "f")).songs.joinToString(""))
    }

    @Test
    fun playlistFiles() {
        val lines = M3u.parse("\uFEFF#EXTM3U\r\n#EXTINF:200,B - The Ferry\r\nE:\\Old\\ferry.mp3\r\n\r\n2.mp3\r\nD:\\Music\\3.mp3\r\ngone.mp3")
        val places = some.associate { it.id to "D:\\Music\\${some.indexOf(it) + 1}.mp3" }
        assertEquals(listOf(some[0].id, some[1].id, some[2].id, null), M3u.match(lines, some, places))
    }

    @Test
    fun statsOfTheirOwn() {
        var days = MusicDays.add(emptyList(), 20_000, some[0].id, 60_000, 0, between = false)
        days = MusicDays.add(days, 20_000, some[0].id, 40_000, 1, between = true)
        days = MusicDays.add(days, 20_001, some[2].id, 30_000, 1, between = false)
        days = MusicDays.add(days, 20_001, "gone", 10_000, 0, between = false)
        assertEquals(3, days.size)
        val r = MusicStats.report(days, some.associateBy { it.id }, Periods.of(PeriodKind.ALL, 0, 20_002))
        assertEquals(listOf(140_000L, 40_000L), listOf(r.ms, r.betweenMs))
        assertEquals(listOf(2, 3, 2), listOf(r.plays, r.different, r.daysListened))
        assertEquals(listOf("The Ferry", "Coins", "A song that's no longer here"), r.songs.map { it.name })
        // "Folk" and "folk" are one genre.
        assertEquals(listOf(130_000L), r.genres.map { it.ms })
        assertEquals(listOf(0L, 140_000L), MusicStats.months(days, 20_002, 2).map { it.listenedMs })
    }

    @Test
    fun aGenreWrittenTwoWaysIsOne() {
        val g = Songs.genres(listOf(Song("1", "A", genres = listOf("Pop-Rock")), Song("2", "B", genres = listOf("Pop Rock", "Pop/Rock")), Song("3", "C", genres = listOf("Pop"))))
        assertEquals(listOf("Pop" to 1, "Pop-Rock" to 2), g.map { it.name to it.songs.size })
    }

    // ---------- With the phone ----------

    @Test
    fun theNewerWordCounts() {
        val a = Playlist("a", "Walks", listOf("1"), changedAt = 10)
        val b = Playlist("b", "Work", listOf("2"), changedAt = 10)
        val pc = SharedMusic(listOf(a, b), wishes = mapOf("song:1" to BookWish(true, 5)))
        val phone = SharedMusic(listOf(b.copy(name = "Quiet work", changedAt = 20), Playlist("c", "New", changedAt = 5)), gone = mapOf("a" to 15), wishes = mapOf("song:1" to BookWish(false, 6)))
        for (both in listOf(pc.with(phone), phone.with(pc))) {
            assertEquals(setOf("Quiet work", "New"), both.playlists.map { it.name }.toSet())
            assertEquals(false, both.wishes["song:1"]?.onPhone)
        }
        // Put back after it was removed: it's there again.
        assertEquals(3, pc.copy(playlists = listOf(a.copy(changedAt = 30), b)).with(phone).playlists.size)
        assertEquals(pc, pc.with(pc))
    }

    @Test
    fun whatShouldBeOnThePhone() {
        val all = some.associateBy { it.id }
        val ids = some.map { it.id }
        fun wanted(vararg w: Pair<String, BookWish>) = SharedMusic(listOf(Playlist("a", "A", ids.take(2))), wishes = mapOf(*w)).onPhone(all, emptyMap(), 0)
        val list = MusicFiles.listKey("a")
        assertEquals(emptySet(), wanted())
        assertEquals(ids.take(2).toSet(), wanted(list to BookWish(true, 5)))
        assertEquals(ids.take(3).toSet(), wanted(list to BookWish(true, 5), MusicFiles.songKey(ids[2]) to BookWish(true, 1)))
        // Taken off by hand, and then the playlist is sent again.
        assertEquals(setOf(ids[1]), wanted(list to BookWish(true, 5), MusicFiles.songKey(ids[0]) to BookWish(false, 6)))
        assertEquals(ids.take(2).toSet(), wanted(list to BookWish(true, 7), MusicFiles.songKey(ids[0]) to BookWish(false, 6)))
        assertEquals(setOf(ids[0]), wanted(list to BookWish(false, 7), MusicFiles.songKey(ids[0]) to BookWish(true, 1)))
    }

    @Test
    fun theListOfSongsSurvivesTheTrip() {
        val c = MusicCatalogue(songs = some, covers = setOf(some[0].albumId))
        assertEquals(c, MusicCatalogue.parse(c.toJson()))
        assertEquals(mapOf("x" to SongPlays(5, 9)), MusicSync.plays(mapOf("x" to SongPlays(2, 9)), mapOf("x" to SongPlays(3, 4))))
        assertTrue(MusicSync.asIs("mp3", null, 8_000_000, 240_000))
        assertTrue(MusicSync.asIs("m4a", "aac", 8_000_000, 240_000))
        assertTrue(!MusicSync.asIs("m4a", "alac", 8_000_000, 240_000))
        assertTrue(!MusicSync.asIs("flac", null, 30_000_000, 240_000))
        assertTrue(!MusicSync.asIs("wma", null, 4_000_000, 240_000))
    }

    // ---------- Between podcasts ----------

    private val pool = (1..10).map { song("$it.mp3", "title" to "S$it", "artist" to "A${it % 3}") }
    private val stops = (1..6).map { Gaps.Stop("e$it", 30 * 60_000) }

    @Test
    fun randomMixGivesEveryoneATurn() {
        val b = Between(on = true)
        val (gaps, state) = Gaps.plan(stops, b, GapState(), pool, emptyList(), Random(1))
        // Not after the last one: nothing follows it.
        assertEquals(listOf("e1", "e2", "e3", "e4", "e5"), gaps.keys.toList())
        assertEquals(10, gaps.values.flatMap { it.songs }.toSet().size)
        // Asked again, or with the episodes in another order, the songs stay with their episode.
        assertEquals(gaps to state, Gaps.plan(stops, b, state, pool, emptyList(), Random(2)))
        val turned = Gaps.plan(listOf(stops[1], stops[0]) + stops.drop(2), b, state, pool, emptyList(), Random(3)).first
        assertEquals(gaps["e1"], turned["e1"])
        // A song that's gone is replaced.
        val first = gaps.getValue("e1").songs[0]
        val less = Gaps.plan(stops, b, state, pool.filter { it.id != first }, emptyList(), Random(4)).first
        assertTrue(first !in less.values.flatMap { it.songs })
    }

    @Test
    fun aSmallMixStillPlays() {
        val gaps = Gaps.plan(stops, Between(on = true, songs = 3), GapState(), pool.take(2), emptyList(), Random(1)).first
        assertTrue(gaps.values.all { it.songs.size == 2 })
        assertTrue(Gaps.plan(stops, Between(on = true), GapState(), emptyList(), emptyList(), Random(1)).first.isEmpty())
    }

    @Test
    fun setSongsGoOnWhereTheyStopped() {
        val b = Between(on = true, inOrder = true, songs = 2)
        val list = pool.take(3)
        val ids = list.map { it.id }
        val (gaps, s0) = Gaps.plan(stops, b, GapState(), emptyList(), list, Random(1))
        assertEquals(listOf(ids[0], ids[1]), gaps["e1"]?.songs)
        assertEquals(listOf(ids[2], ids[0]), gaps["e2"]?.songs)
        // Only the first was heard: the second comes next.
        val s = Gaps.heard(Gaps.ended(s0, "e1", 0, gaps["e1"]), ids[0], b, list)
        assertEquals(listOf(ids[1], ids[2]), Gaps.plan(stops.drop(1), b, s, emptyList(), list, Random(1)).first["e2"]?.songs)
    }

    @Test
    fun howOften() {
        assertEquals(listOf("e2", "e4"), Gaps.plan(stops, Between(on = true, every = GapEvery.SECOND), GapState(), pool, emptyList(), Random(1)).first.keys.toList())
        assertEquals(listOf("e1", "e3", "e5"), Gaps.plan(stops, Between(on = true, every = GapEvery.HOUR), GapState(listenedMs = 40 * 60_000), pool, emptyList(), Random(1)).first.keys.toList())
        // Songs of 3:20: three make ten minutes.
        assertEquals(3, Gaps.plan(stops, Between(on = true, minutes = 10), GapState(), pool, emptyList(), Random(1)).first["e1"]?.songs?.size)
    }

    @Test
    fun whatWasChosenByHandGoesFirst() {
        val hand = GapState(byHand = mapOf("e1" to emptyList(), "e2" to listOf("x"), "gone" to listOf("y")))
        val (gaps, s) = Gaps.plan(stops, Between(on = true), hand, pool, emptyList(), Random(1))
        assertEquals(Gap(emptyList(), true), gaps["e1"])
        assertEquals(Gap(listOf("x"), true), gaps["e2"])
        assertEquals(setOf("e1", "e2"), s.byHand.keys)
        // Also when music between podcasts is off, and after the last episode.
        assertEquals(listOf("e2"), Gaps.plan(stops.take(2), Between(), GapState(byHand = mapOf("e2" to listOf("x"))), pool, emptyList(), Random(1)).first.keys.toList())
    }

    @Test
    fun theSwitchOnAPlaylist() {
        val on = Between().use("p", true)
        assertTrue(on.on && on.uses("p") && !on.uses("q"))
        assertEquals(setOf("p", "q"), on.use("q", true).from)
        // The last one off is off, not all the music.
        assertTrue(!on.use("p", false).on)
        assertEquals("q", Between(on = true, inOrder = true, list = "p").use("q", true).list)
        assertEquals("Random mix, 2 songs after every episode", on.label)
    }
}
