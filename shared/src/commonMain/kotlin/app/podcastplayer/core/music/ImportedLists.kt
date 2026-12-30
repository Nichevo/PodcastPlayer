package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Goodreads
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** A song on a list from a music service, whether it's in your own music or not. */
@Serializable
data class ListedSong(
    /** The service's own id for it ("spotify:track:..."), or its artist and title. */
    val key: String,
    val title: String,
    /** As the list has them: "Orla Finch, Tom Varley". */
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    /** Its tempo, when the list says. */
    val bpm: Double? = null,
    /** The song of yours that it turned out to be. It stays set when that's taken out of the playlist, so that it isn't put back. */
    val song: String? = null,
    /** Not wanted: left out of what you don't have. */
    val hidden: Boolean = false,
)

/** A list from a music service that a playlist was made from. Songs you get later go into the playlist by themselves. */
@Serializable
data class ImportedList(/** The name of the file it came from. */ val from: String, val songs: List<ListedSong>) {
    /** The ones that aren't in your music, in the list's order. */
    fun missing(all: Map<String, Song>): List<ListedSong> = songs.filter { !it.hidden && (it.song == null || it.song !in all) }

    fun set(key: String, block: (ListedSong) -> ListedSong) = copy(songs = songs.map { if (it.key == key) block(it) else it })

    /** The same list exported again: what was found or put aside stays so. */
    fun renewed(new: List<ListedSong>): ImportedList {
        val old = songs.associateBy { it.key }
        return copy(songs = new.map { n -> old[n.key]?.let { n.copy(song = it.song, hidden = it.hidden) } ?: n })
    }

    /**
     * Looks for the ones that aren't there yet, and puts what's found into [playlist], each after the one that comes
     * before it on the list. Songs that were put in or moved by hand stay as they are.
     */
    fun fill(playlist: List<String>, finder: SongFinder, all: Map<String, Song>): Pair<ImportedList, List<String>> = fill(playlist, all) { if (it.hidden) null else finder.find(it)?.id }

    /** [song] turns out to be the one with [key] on the list: it goes to its place in [playlist]. */
    fun chosen(key: String, song: String, playlist: List<String>, all: Map<String, Song>): Pair<ImportedList, List<String>> =
        set(key) { it.copy(song = null) }.fill(playlist, all) { if (it.key == key) song else null }

    private fun fill(playlist: List<String>, all: Map<String, Song>, find: (ListedSong) -> String?): Pair<ImportedList, List<String>> {
        val into = playlist.toMutableList()
        val there = playlist.toHashSet()
        var last: String? = null
        val now = songs.map { s ->
            val known = s.song?.takeIf { it in all }
            val id = known ?: find(s)
            if (id != null && known == null && there.add(id)) into.add(last?.let { into.indexOf(it) + 1 } ?: 0, id)
            if (id != null && id in there) last = id
            if (id == null || id == s.song) s else s.copy(song = id)
        }
        return copy(songs = now) to into
    }
}

/** Reads the lists that Exportify and the like make of Spotify playlists (.csv). */
object SongLists {
    /** Null if it isn't a list of songs. */
    fun parse(csv: String): List<ListedSong>? {
        val rows = Goodreads.rows(csv.removePrefix("\uFEFF"))
        val head = rows.firstOrNull()?.map { h -> h.lowercase().filter { it.isLetterOrDigit() } } ?: return null
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 } } ?: -1
        val title = col("trackname", "title", "track", "song", "songname", "name")
        val artist = col("artistnames", "artistname", "artists", "artist")
        if (title < 0 || artist < 0) return null
        val album = col("albumname", "album")
        val uri = col("trackuri", "spotifyuri", "uri", "spotifyid", "trackid")
        val length = col("durationms", "trackdurationms")
        val tempo = col("tempo", "bpm")
        fun List<String>.at(i: Int) = getOrNull(i)?.trim().orEmpty()
        return rows.drop(1).mapNotNull { r ->
            val t = r.at(title).ifEmpty { return@mapNotNull null }
            val by = r.at(artist).split(';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
            ListedSong(r.at(uri).ifEmpty { BookText.plain("$by $t") }, t, by, r.at(album), r.at(length).toLongOrNull() ?: 0, r.at(tempo).toDoubleOrNull()?.takeIf { it in Tempo.RANGE })
        }.distinctBy { it.key }
    }

    /** "liked_songs (2)" is "Liked songs". */
    fun name(file: String): String = file.replace('_', ' ').replace(Regex("""\s*\(\d+\)\s*$"""), "").trim().replaceFirstChar { it.uppercase() }.ifEmpty { "Spotify" }
}

/**
 * Finds a song in your music by its title and artist, however the two are written: "Song - 2011 Remaster" and
 * "Song (feat. Someone)" are "Song", but a live version, a remix or a cover by someone else isn't.
 */
class SongFinder(songs: List<Song>) {
    private class Name(/** The title in full, and without what's in brackets. */ val full: String, val short: String?, /** "live", "remix": what makes it another recording. */ val kind: Set<String>)
    private class Entry(val song: Song, val name: Name, val artists: List<String>)

    private val entries = songs.map { s -> Entry(s, name(s.title), listOf(s.artist, s.albumArtist).map(::artist).filter { it.isNotEmpty() }) }
    private val byTitle: Map<String, List<Entry>> = entries.flatMap { e -> setOfNotNull(e.name.full, e.name.short).map { it to e } }.groupBy({ it.first }, { it.second })

    fun find(s: ListedSong): Song? {
        val want = name(s.title)
        val whole = artist(s.artist)
        val each = s.artist.split(',').map(::artist).filter { it.isNotEmpty() }
        fun apart(e: Entry) = if (s.durationMs > 0 && e.song.durationMs > 0) abs(e.song.durationMs - s.durationMs) else null
        fun album(e: Entry) = s.album.isNotBlank() && BookText.plain(TAIL.replace(e.song.album, "")) == BookText.plain(TAIL.replace(s.album, ""))
        val fits = setOfNotNull(want.full, want.short).flatMap { byTitle[it].orEmpty() }.distinct().filter { e ->
            val near = apart(e)?.let { it <= 3_000 } == true
            // Without an artist in its file, the length has to say it's the same one.
            (if (e.artists.isEmpty()) near else e.artists.any { a -> has(a, whole) || each.any { has(a, it) } }) && (e.name.kind == want.kind || near)
        }
        return fits.minWithOrNull(compareBy({ it.name.full != want.full }, { it.name.kind != want.kind }, { !album(it) }, { apart(it) ?: 0L }))?.song
    }

    /** One name has the other in it, as whole words: "orla finch and tom varley" has "tom varley". */
    private fun has(a: String, b: String) = b.isNotEmpty() && (a == b || " $a ".contains(" $b ") || " $b ".contains(" $a "))

    private fun artist(s: String) = BookText.plain(s).removePrefix("the ").replace(" the ", " ")

    private fun name(title: String): Name {
        val parts = BRACKETS.findAll(title).map { it.value.trim('(', ')', '[', ']', ' ') }.toMutableList()
        var bare = BRACKETS.replace(title, " ")
        val tail = TAIL.find(bare)?.value
        if (tail != null) { parts += tail.substringAfter('-').trim(); bare = bare.removeSuffix(tail) }
        val kind = HashSet<String>()
        // What only says which release it's from goes; a part that's really of the title stays in the full one.
        val real = ArrayList<String>()
        for (p in parts) {
            val words = BookText.plain(p).split(' ')
            val kinds = KINDS.filter { it in words }
            when {
                kinds.isNotEmpty() -> kind += kinds
                words.firstOrNull() in GUESTS || words.any { it in RELEASE } -> {}
                else -> real += p
            }
        }
        val short = BookText.plain(GUEST.replace(bare, ""))
        // In the title's own order when nothing was left out: "(I Won't) Follow".
        val full = when { real.isEmpty() -> short; parts.size == real.size -> BookText.plain(GUEST.replace(title, "")); else -> BookText.plain(short + " " + real.joinToString(" ")) }
        // "Part 1" and "Part 2" are two songs.
        val numbered = real.any { p ->
            val words = BookText.plain(p).split(' ')
            // An "I" is only a one when it says so: "(Part I)", not "(I Won't)".
            words.any { w -> w.any { it.isDigit() } } || words.singleOrNull() in NUMBERS || words.last().let { it != "i" && it in NUMBERS } || words.zipWithNext().any { (a, b) -> a in PARTS && b in NUMBERS }
        }
        return Name(full.ifEmpty { BookText.plain(title) }, short.takeIf { it.isNotEmpty() && it != full && !numbered }, kind)
    }

    private companion object {
        val BRACKETS = Regex("""\([^()]*\)|\[[^\[\]]*]""")
        /** " - Remastered 2011" at the end. */
        val TAIL = Regex("""\s+[-–]\s+[^-–]*$|\s*[(\[](?=[^)\]]*(?i:remaster|deluxe|edition|expanded|bonus|soundtrack|version))[^)\]]*[)\]]\s*$""")
        val GUEST = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring)\s.*$""")
        val GUESTS = setOf("feat", "ft", "featuring", "with", "from")
        val KINDS = setOf("live", "acoustic", "remix", "instrumental", "karaoke", "demo", "unplugged", "reprise", "cover", "extended", "slowed", "sped", "mix", "orchestral", "piano", "rework", "vip")
        val RELEASE = setOf("remaster", "remastered", "mono", "stereo", "single", "album", "version", "edit", "radio", "deluxe", "bonus", "edition", "original", "explicit", "clean", "soundtrack", "anniversary")
        val PARTS = setOf("part", "pt", "vol", "volume", "chapter", "act", "movement", "no")
        val NUMBERS = setOf("i", "ii", "iii", "iv", "v", "one", "two", "three", "four")
    }
}
