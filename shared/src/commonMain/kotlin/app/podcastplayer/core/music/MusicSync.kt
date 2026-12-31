package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

object MusicFiles {
    /** Every song the PC has, packed. The rest is small and changes often. */
    const val CATALOGUE = SyncFiles.FOLDER + "music.json.gz"
    const val PC = SyncFiles.FOLDER + "music-pc.json"
    const val PHONE = SyncFiles.FOLDER + "music-phone.json"

    /** Where the PC's server has a song, its words, and an album's picture. */
    fun song(id: String) = "/song/$id"
    fun lyrics(id: String) = "/lyrics/$id"
    fun cover(albumId: String) = "/album/$albumId"
    fun parts(id: String) = "/parts/$id"

    /** The names wishes go by. */
    fun songKey(id: String) = "song:$id"
    fun listKey(id: String) = "list:$id"
}

/** `sync/music.json.gz` */
@Serializable
data class MusicCatalogue(val v: Int = 1, val songs: List<Song> = emptyList(), /** Albums that have a picture. */ val covers: Set<String> = emptySet()) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): MusicCatalogue? = read(serializer(), text) }
}

/** A song as it goes to the phone: the file itself, or a smaller copy. */
@Serializable
data class SentSong(val bytes: Long, val ext: String, /** How much louder or softer it's played, in dB. */ val gainDb: Double = 0.0)

/** What both devices know and may change. */
@Serializable
data class SharedMusic(
    val playlists: List<Playlist> = emptyList(),
    /** Playlists that were removed, and when. */
    val gone: Map<String, Long> = emptyMap(),
    /** What should be on the phone: songs and playlists, by [MusicFiles.songKey] and [MusicFiles.listKey]. */
    val wishes: Map<String, BookWish> = emptyMap(),
    /** Songs that stay out of random mixes (true) or may be in them again (false), and since when. */
    val never: Map<String, BookWish> = emptyMap(),
    /** Songs that were given stars (true) or lost them again (false), when, and how many. */
    val stars: Map<String, BookWish> = emptyMap(),
    /** How loud the parts of a song are, where that isn't as it was made (or was put back to that), and since when. */
    val mixes: Map<String, PartsMix> = emptyMap(),
    /** Whose parts should be on the phone too, by the same keys as [wishes]. They only go along with the song itself. */
    val parts: Map<String, BookWish> = emptyMap(),
    /** Songs that aren't in the music: the ones that are wanted, and the ones that needn't be suggested again. By [NewSong.key]. */
    val wants: Map<String, Want> = emptyMap(),
) {
    /** The newer word on each thing. My playlists keep their order; ones that are new here come after them. */
    fun with(o: SharedMusic): SharedMusic {
        val gone = (gone.keys + o.gone.keys).associateWith { maxOf(gone[it] ?: 0, o.gone[it] ?: 0) }
        val theirs = o.playlists.associateBy { it.id }
        val all = playlists.map { p -> theirs[p.id]?.takeIf { newer(it, p) } ?: p } + o.playlists.filter { p -> playlists.none { it.id == p.id } }
        return SharedMusic(all.filter { (gone[it.id] ?: -1) < it.changedAt }, gone, newer(wishes, o.wishes), newer(never, o.never), newer(stars, o.stars),
            mixes + o.mixes.filter { (k, m) -> (mixes[k]?.at ?: -1) < m.at }, newer(parts, o.parts),
            wants + o.wants.filter { (k, w) -> (wants[k]?.at ?: -1) < w.at })
    }

    /** An app from before a filter was there loses it from a playlist: of two that are as old, the one with more filters is right. */
    private fun newer(a: Playlist, b: Playlist) = a.changedAt > b.changedAt || a.changedAt == b.changedAt && (a.rule?.picked?.size ?: 0) > (b.rule?.picked?.size ?: 0)

    private fun newer(a: Map<String, BookWish>, b: Map<String, BookWish>) = a + b.filter { (k, w) -> a[k].let { it == null || it.at < w.at || it.at == w.at && it.stars < w.stars } }

    /** The songs with stars, and how many each has: 1 to 5. A star from before there were five counts as all of them. */
    val given: Map<String, Int> by lazy { stars.filterValues { it.on }.mapValues { (_, w) -> if (w.stars in 1..5) w.stars else 5 } }

    val starred: Set<String> get() = given.keys

    /** [plays], with the stars in it. */
    fun withStars(plays: Map<String, SongPlays>): Map<String, SongPlays> =
        if (given.isEmpty()) plays else plays + given.mapValues { (id, n) -> (plays[id] ?: SongPlays()).copy(stars = n) }

    /** Gives each song its number of stars; 0 takes them off. The first stars make the playlist of them, unless it was removed before. */
    fun star(ids: Map<String, Int>, now: Long): SharedMusic = copy(
        stars = stars + ids.mapValues { (_, n) -> BookWish(n > 0, now, n.coerceIn(0, 5)) },
        playlists = if (ids.values.any { it > 0 } && Playlist.STARRED !in gone && playlists.none { it.id == Playlist.STARRED }) listOf(Playlist.starred(now)) + playlists else playlists,
    )

    /** What was said of a song that isn't in the music: true wanted, false not for me, null taken back. */
    fun want(s: NewSong, want: Boolean?, now: Long): SharedMusic = copy(wants = wants + (s.key to Want(s.title, s.artist, want, now)))

    fun keeps(list: String): Boolean = wishes[MusicFiles.listKey(list)]?.on == true

    private val BookWish.on: Boolean get() = onPhone

    /**
     * The songs that should be on the phone: those sent one by one, and those in a playlist that's kept there.
     * A song taken off by hand stays off, until it or a playlist it's in is sent later than that.
     */
    fun onPhone(songs: Map<String, Song>, plays: Map<String, SongPlays>, now: Long): Set<String> = chosen(wishes, songs, plays, now)

    /** Those of them whose parts should be there too. */
    fun partsOnPhone(songs: Map<String, Song>, plays: Map<String, SongPlays>, now: Long): Set<String> =
        if (parts.isEmpty()) emptySet() else chosen(parts, songs, plays, now) intersect onPhone(songs, plays, now)

    fun mix(id: String): PartsMix = mixes[id] ?: PartsMix.AS_MADE

    private fun chosen(wishes: Map<String, BookWish>, songs: Map<String, Song>, plays: Map<String, SongPlays>, now: Long): Set<String> {
        val out = LinkedHashSet<String>()
        for (p in playlists) {
            val w = wishes[MusicFiles.listKey(p.id)]?.takeIf { it.on } ?: continue
            for (s in p.songs(songs, plays, now)) if (wishes[MusicFiles.songKey(s.id)]?.let { it.on || it.at < w.at } != false) out += s.id
        }
        for ((k, w) in wishes) if (w.on && k.startsWith(SONG)) k.removePrefix(SONG).let { if (it in songs) out += it }
        return out
    }

    private companion object { const val SONG = "song:" }
}

/** `sync/music-pc.json` */
@Serializable
data class MusicPc(
    val v: Int = 1,
    val writtenAt: Long = 0,
    /** Changes when music.json.gz does. */
    val catalogue: String = "",
    val shared: SharedMusic = SharedMusic(),
    /** Songs that can be fetched now. */
    val ready: Map<String, SentSong> = emptyMap(),
    val server: BookServerInfo? = null,
    /** Playing on the PC. */
    val plays: Map<String, SongPlays> = emptyMap(),
    val days: List<MusicDay> = emptyList(),
    /** Songs whose tags were changed, from the id they had to the one they have: see [SongMoves]. */
    val moved: Map<String, String> = emptyMap(),
    /** Songs for the phone that have words, and a name for each that changes when the words do. */
    val lyrics: Map<String, String> = emptyMap(),
    /** Songs whose parts can be fetched now, and the songs that are split on the PC, so their parts can be asked for. */
    val parts: Map<String, SentParts> = emptyMap(),
    val split: Set<String> = emptySet(),
    /** Songs that aren't in the music and might be liked, the first ones first. */
    val news: List<NewSong> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): MusicPc? = read(serializer(), text) }
}

/** `sync/music-phone.json` */
@Serializable
data class MusicPhone(
    val v: Int = 1,
    val writtenAt: Long = 0,
    val shared: SharedMusic = SharedMusic(),
    /** Songs whose files are on the phone, and what they take. */
    val have: Set<String> = emptySet(),
    val usedBytes: Long = 0,
    /** Songs whose parts are on the phone. */
    val haveParts: Set<String> = emptySet(),
    val plays: Map<String, SongPlays> = emptyMap(),
    val days: List<MusicDay> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object { fun parse(text: String?): MusicPhone? = read(serializer(), text) }
}

private fun <T> read(s: KSerializer<T>, text: String?): T? = text?.let { runCatching { SyncFiles.json.decodeFromString(s, it) }.getOrNull() }

object MusicSync {
    /** Both devices' plays together. */
    fun plays(mine: Map<String, SongPlays>, theirs: Map<String, SongPlays>): Map<String, SongPlays> =
        if (theirs.isEmpty()) mine else (mine.keys + theirs.keys).associateWith { id ->
            val a = mine[id] ?: SongPlays()
            val b = theirs[id] ?: SongPlays()
            SongPlays(a.count + b.count, maxOf(a.lastAt, b.lastAt))
        }

    /** What the other device says now, with what it said before: one that was set up anew has forgotten. */
    fun keepPlays(old: Map<String, SongPlays>, new: Map<String, SongPlays>): Map<String, SongPlays> =
        old + new.filter { (id, p) -> (old[id]?.count ?: -1) < p.count }

    fun keepDays(old: List<MusicDay>, new: List<MusicDay>): List<MusicDay> =
        if (old == new) old else (old + new).groupBy { it.day to it.id }.values.map { same -> same.maxBy { it.ms } }.sortedWith(compareBy({ it.day }, { it.id }))

    /**
     * How a song goes to the phone. Files that are large because nothing was left out of them, and kinds the
     * phone's player doesn't know, go as a copy; [codec] is what's inside the file, if that was looked up.
     */
    fun asIs(ext: String, codec: String?, bytes: Long, durationMs: Long): Boolean = when (ext) {
        "mp3", "ogg", "oga", "opus", "aac" -> codec != "flac"
        "m4a" -> codec == "aac"
        else -> false
    } && (durationMs <= 0 || bytes * 8 / durationMs < 500)
}
