package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.export.ExportManifest
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A song, as its file describes it. */
@Serializable
data class Song(
    /** The same after the file is moved, and for a second copy of it. */
    val id: String,
    val title: String,
    /** Empty when nothing says who it's by. */
    val artist: String = "",
    val album: String = "",
    /** Who the album is by, when that's said apart from the song's artist. */
    val albumArtist: String = "",
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val disc: Int = 0,
    val track: Int = 0,
    val durationMs: Long = 0,
    val bytes: Long = 0,
    val addedAt: Long = 0,
    /** Songs of one album share this; a song without an album has its own. Also names its picture. */
    val albumId: String = id,
    /** How much louder or softer to play it, as its file says (ReplayGain), in dB. */
    val gainDb: Double? = null,
    /** Beats a minute. */
    val bpm: Double? = null,
    /** How many people on ListenBrainz played it, and its place among its artist's songs there: 1 is the most played. Null when that isn't known. */
    val listeners: Int? = null,
    val rank: Int? = null,
) {
    /** 1 to 100; null for a song nobody there has played. */
    val popularity: Int? get() = Popularity.of(listeners)
    /** What a search looks through. */
    val find: String by lazy { BookText.plain(listOf(title, artist, album, albumArtist, genres.joinToString(" "), year?.toString().orEmpty()).joinToString(" ")) }
    internal val byTitle: String by lazy { MusicText.order(title) }
    internal val byArtist: String by lazy { MusicText.order(artist) }
    internal val byAlbum: String by lazy { MusicText.order(album) }
    /** Its genres and the big groups they're in, as the filters know them. */
    internal val genreKeys: Set<String> by lazy { if (genres.isEmpty()) setOf(SongRule.NONE) else genres.flatMapTo(HashSet()) { listOf(Genres.plain(it), Genres.family(it).key) } }
    /** The artist it's listed under: a guest on someone's album is under the album's artist. */
    val under: String get() = albumArtist.takeIf { it.isNotBlank() && !MusicText.various(it) } ?: artist
}

/** How often a song was played, and when last. */
@Serializable
data class SongPlays(
    val count: Int = 0,
    val lastAt: Long = 0,
    /** How many stars it has, 0 to 5. Filled in from [SharedMusic.stars], for the filters: it isn't written down here. */
    @Transient val stars: Int = 0,
)

data class Album(val id: String, val title: String, val artist: String, val year: Int?, val songs: List<Song>)

/** Songs that belong together under a name: an artist's, or a genre's. */
data class SongGroup(val name: String, val songs: List<Song>) {
    val albums: Int by lazy { songs.filter { it.album.isNotBlank() }.distinctBy { it.albumId }.size }
}

object MusicText {
    /** What names are sorted by: "The Low Tides" is under L. */
    fun order(s: String): String = BookText.plain(s).let { p -> listOf("the ", "a ", "an ").firstOrNull { p.startsWith(it) && p.length > it.length }?.let { p.removePrefix(it) } ?: p }

    fun various(s: String): Boolean = BookText.plain(s) in setOf("various artists", "various", "va", "compilation")
}

/** Makes songs from what their files say, and from the names of the files and folders when they say little. */
object SongBuilder {
    /** What the PC's ffmpeg plays. .m4b is left to the audiobooks. */
    val AUDIO = setOf("mp3", "m4a", "flac", "ogg", "oga", "opus", "wav", "wma", "aac", "aif", "aiff", "ape", "wv", "mpc")
    /** Bought with copy protection: can't be played here. */
    val LOCKED = setOf("m4p")
    /** The tags that are used, so the rest needn't be kept. */
    val TAGS = setOf("title", "artist", "album", "album_artist", "albumartist", "album artist", "genre", "date", "year", "tyer", "originaldate", "originalyear", "track", "tracknumber", "disc", "discnumber", "compilation", "replaygain_track_gain", "r128_track_gain", "bpm", "tbpm", "tbp", "tmpo")

    /** "03 - ", "2-03. ", "03 ". A bare number is a track only with a zero in front, or a low one: "99 Lamps" is a title. */
    private val LEAD = Regex("""^(?:(\d{1,2})[-.])?(?:(\d{1,3})\s*[-.)_]\s*|(0\d|1\d|2\d)\s+)(?=\S)""")
    private val DISC = Regex("""(?i)^(?:cd|dis[ck])\s*[-_ ]?\s*(\d{1,2})\b.*""")

    /** [path] is the file's place below the chosen folder, with "/" between the parts. */
    fun build(path: String, tags: Map<String, String>, durationMs: Long, bytes: Long, addedAt: Long): Song {
        fun tag(vararg names: String) = names.firstNotNullOfOrNull { tags[it]?.trim()?.ifBlank { null } }
        val parts = path.split('/')
        val file = parts.last().substringBeforeLast('.').replace('_', ' ').trim()
        val folders = parts.dropLast(1)
        val inDisc = folders.lastOrNull()?.let { DISC.matchEntire(it) }?.groupValues?.get(1)?.toIntOrNull()
        val home = if (inDisc != null) folders.dropLast(1) else folders
        val lead = LEAD.find(file)
        val said = tag("title")
        // "03 - Artist - Title" without tags.
        val named = if (lead != null) file.substring(lead.range.last + 1) else file
        val two = if (said == null && tag("artist") == null) named.split(" - ", limit = 2).takeIf { it.size == 2 && it.all { p -> p.isNotBlank() } } else null
        // Artist/Album/song, the way most music folders are laid out.
        val title = said ?: two?.get(1)?.trim() ?: named.ifBlank { file }
        val artist = tag("artist") ?: two?.get(0)?.trim() ?: if (home.size >= 2) home[home.size - 2] else ""
        val album = tag("album") ?: if (said == null && home.size >= 2) home.last() else ""
        val albumArtist = tag("album_artist", "albumartist", "album artist").orEmpty()
        val disc = number(tag("disc", "discnumber")) ?: inDisc ?: lead?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val track = number(tag("track", "tracknumber")) ?: lead?.groupValues?.let { it[2].ifEmpty { it[3] } }?.toIntOrNull() ?: 0
        val id = ExportManifest.hash(listOf(artist, album, title, disc, track, durationMs / 2000).joinToString("\n").lowercase())
        // Without an album artist, songs of one album are the ones in one folder: on a mixed album each has its own artist.
        val albumId = if (album.isBlank()) id else ExportManifest.hash("album\n" + album.lowercase() + "\n" + albumArtist.lowercase().ifBlank { home.joinToString("/").ifBlank { artist }.lowercase() })
        return Song(
            id = id, title = plain(title), artist = plain(artist), album = plain(album), albumArtist = plain(albumArtist),
            genres = tag("genre")?.let(Genres::split).orEmpty(),
            year = tag("originalyear", "originaldate", "date", "year", "tyer")?.let { Regex("""\b(1[89]\d\d|20\d\d)""").find(it) }?.value?.toIntOrNull(),
            disc = disc, track = track, durationMs = durationMs, bytes = bytes, addedAt = addedAt, albumId = albumId, gainDb = gain(tags),
            bpm = tag("bpm", "tbpm", "tbp", "tmpo")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in Tempo.RANGE },
        )
    }

    /** Some programs wrote a web page's "&amp;" into the tags. The id goes by what's in the file, so it doesn't change. */
    private fun plain(s: String): String = if ('&' !in s) s else s.replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun number(s: String?): Int? = s?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it in 1..999 }

    /** ReplayGain is measured against -18 LUFS, Opus files' own figure (in 1/256 dB) against -23. */
    private fun gain(tags: Map<String, String>): Double? =
        tags["replaygain_track_gain"]?.let { Regex("""[-+]?\d+(\.\d+)?""").find(it) }?.value?.toDoubleOrNull()?.let { it + (Loudness.TARGET + 18) }
            ?: tags["r128_track_gain"]?.trim()?.toDoubleOrNull()?.let { it / 256 + (Loudness.TARGET + 23) }
}

/** Songs are mastered much louder than people talking: they're played at about a podcast's loudness. */
object Loudness {
    /** What podcasts are usually made at, in LUFS. */
    const val TARGET = -16.0

    /** The change in dB for a song measured at [lufs]. Quiet ones aren't pushed up far, or their noise comes with them. */
    fun gain(lufs: Double): Double = limit(TARGET - lufs)

    fun limit(db: Double): Double = if (db.isNaN()) 0.0 else db.coerceIn(-20.0, 6.0)
}

object Songs {
    /** An album in its own order. */
    val ALBUM_ORDER: Comparator<Song> = compareBy<Song>({ it.disc }, { it.track }, { it.byTitle })

    fun albums(songs: List<Song>): List<Album> = songs.filter { it.album.isNotBlank() }.groupBy { it.albumId }.map { (id, list) ->
        val artists = list.map { it.artist }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        val by = list.firstNotNullOfOrNull { it.albumArtist.ifBlank { null } } ?: if (artists.size > 1) "Various artists" else artists.firstOrNull().orEmpty()
        Album(id, list.first().album, by, list.mapNotNull { it.year }.maxOrNull(), list.sortedWith(ALBUM_ORDER))
    }.sortedWith(compareBy({ MusicText.order(it.title) }, { MusicText.order(it.artist) }))

    /** Artists by name, each with the songs album by album, the newest album first. */
    fun artists(songs: List<Song>): List<SongGroup> = songs.groupBy { BookText.plain(it.under) }.map { (_, list) ->
        SongGroup(list.first().under, byAlbum(list))
    }.sortedWith(compareBy({ it.name.isBlank() }, { MusicText.order(it.name) }))

    /** "Pop-Rock" and "Pop Rock" are one genre. */
    fun genres(songs: List<Song>): List<SongGroup> =
        songs.flatMap { s -> s.genres.ifEmpty { listOf("") }.map { it to s } }.groupBy({ BookText.plain(it.first) }, { it }).values
            .map { list -> SongGroup(list.first().first, byArtist(list.map { it.second }.distinct())) }
            .sortedWith(compareBy({ it.name.isBlank() }, { it.name.lowercase() }))

    internal fun byArtist(songs: List<Song>): List<Song> = songs.sortedWith(compareBy({ it.byArtist }, { it.byAlbum }, { it.disc }, { it.track }, { it.byTitle }))

    private fun byAlbum(songs: List<Song>): List<Song> = songs.groupBy { it.albumId }.values.map { it.sortedWith(ALBUM_ORDER) }
        .sortedWith(compareBy({ it.first().album.isBlank() }, { -(it.first().year ?: 0) }, { it.first().byAlbum })).flatten()
}
