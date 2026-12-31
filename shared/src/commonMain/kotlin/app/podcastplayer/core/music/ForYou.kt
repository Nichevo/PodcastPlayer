package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.ln

/** A mix that's made from your own music. */
data class Mix(val kind: Kind, val songs: List<Song>) {
    enum class Kind(val title: String, val about: String) {
        LIKE_STARS("More like your 5 stars", "new every day"),
        NOT_HEARD("Not heard in a while", "You liked these, and haven't played them for 3 months"),
        GEMS("Lesser known gems", "From artists you play a lot");
    }
}

/**
 * Picks songs from your own music, by the stars you gave, what you play, and how alike songs are: their artist, genres,
 * beat and year. On one day it always picks the same, so a mix doesn't change under your hands.
 */
class ForYou(
    /** All the music: what's liked is in here. */
    private val songs: List<Song>,
    private val plays: Map<String, SongPlays>,
    /** Songs that stay out of random mixes. */
    private val never: Set<String>,
    private val now: Long,
    /** The day it is, counted from anywhere. */
    private val day: Long,
) {
    /** What's compared of a song. */
    private class Traits(s: Song) {
        val artist = ListenBrainz.artist(s)
        val genres = s.genres.mapTo(HashSet()) { Genres.plain(it) }
        val families = s.genres.mapTo(HashSet()) { Genres.family(it) }.apply { remove(GenreFamily.OTHER) }
        val bpm = s.bpm
        val year = s.year
    }

    private val traits = HashMap<String, Traits>()
    private fun of(s: Song) = traits.getOrPut(s.id) { Traits(s) }

    /** 1 is a favourite, below 0 is one that's not liked. */
    private fun liking(s: Song): Double = plays[s.id].let { p ->
        when (p?.stars ?: 0) { 5 -> 1.0; 4 -> 0.75; 3 -> 0.25; 2 -> -0.5; 1 -> -1.0; else -> minOf(p?.count ?: 0, 10) * 0.06 }
    }

    private val liked: List<Song> by lazy { songs.filter { liking(it) >= LIKED }.sortedByDescending { liking(it) } }

    /** Each artist, by how much their songs are liked. */
    private val artists: Map<String, Double> by lazy {
        val out = HashMap<String, Double>()
        for (s in songs) liking(s).let { l -> if (l != 0.0) of(s).artist.takeIf { it.isNotEmpty() }?.let { a -> out[a] = (out[a] ?: 0.0) + l } }
        out
    }

    /** 0 to 1. */
    private fun alike(a: Traits, b: Traits): Double {
        val same = a.genres.count { it in b.genres }
        val genre = if (a.genres.isEmpty() || b.genres.isEmpty()) 0.0 else same.toDouble() / minOf(a.genres.size, b.genres.size)
        val family = if (a.families.any { it in b.families }) 1.0 else 0.0
        val beat = if (a.bpm == null || b.bpm == null) 0.0 else (1 - listOf(b.bpm, b.bpm * 2, b.bpm / 2).minOf { abs(it - a.bpm) } / 20).coerceAtLeast(0.0)
        val year = if (a.year == null || b.year == null) 0.0 else (1 - abs(a.year - b.year) / 15.0).coerceAtLeast(0.0)
        return (if (a.artist.isNotEmpty() && a.artist == b.artist) 0.3 else 0.0) + 0.3 * genre + 0.15 * family + 0.15 * beat + 0.1 * year
    }

    /** 0 to 1, the same all day for a song. */
    private fun chance(id: String, salt: Any = day): Double = (mixed("$salt/$id") and 0xFFFFFF) / 16_777_216.0

    private fun may(s: Song): Boolean = s.id !in never && (plays[s.id]?.stars ?: 0) !in 1..2 && s.durationMs in 75_000..720_000 && s.genreKeys.none { it in SPOKEN }

    private fun fresh(s: Song, days: Int): Boolean = (plays[s.id]?.lastAt ?: 0) < now - days * DAY

    /** The best of a list, not too many by one artist. */
    private fun some(list: List<Song>, each: Int, most: Int): List<Song> {
        val by = HashMap<String, Int>()
        return list.filter { s -> of(s).artist.let { a -> a.isEmpty() || (by[a] ?: 0).also { by[a] = it + 1 } < each } }.take(most)
    }

    /** Songs like the ones with the most stars, or like the most played ones while there are few of those. */
    fun likeStars(from: List<Song> = songs): List<Song> {
        // A few dozen say it: comparing with every song that's liked would take long.
        val seeds = liked.sortedByDescending { liking(it) * (0.5 + chance(it.id)) }.take(40)
        if (seeds.isEmpty()) return emptyList()
        val them = seeds.map(::of)
        val all = from.filter { may(it) && plays[it.id]?.stars != 5 }
        val list = all.filter { fresh(it, 7) }.ifEmpty { all }
        val score = list.associateWith { s ->
            val t = of(s)
            // Like several of them is better than much like one.
            val near = DoubleArray(3)
            for (x in them) alike(t, x).let { a -> if (a > near[0]) { near[2] = near[1]; near[1] = near[0]; near[0] = a } else if (a > near[1]) { near[2] = near[1]; near[1] = a } else if (a > near[2]) near[2] = a }
            near.average() * (0.6 + 0.8 * chance(s.id))
        }
        return some(list.filter { score.getValue(it) > 0.1 }.sortedByDescending { score.getValue(it) }, 2, MOST)
    }

    /** Songs that were liked and not played for three months. */
    fun notHeard(from: List<Song> = songs): List<Song> =
        some(from.filter { may(it) && liking(it) >= LIKED && fresh(it, 90) }.sortedByDescending { chance(it.id) }, 3, MOST)

    /** Songs few people know, by artists that are liked, which weren't played much. */
    fun gems(from: List<Song> = songs): List<Song> {
        fun score(s: Song) = ln(1 + (artists[of(s).artist] ?: 0.0)) * (1 - (s.popularity ?: 0) / 100.0) * (0.4 + chance(s.id))
        return some(
            from.filter { s -> may(s) && s.popularity.let { it != null && Popularity.known(it) == Popularity.Known.LESS } && (plays[s.id]?.count ?: 0) <= 2 && (artists[of(s).artist] ?: 0.0) >= LIKED }.sortedByDescending(::score),
            2, MOST,
        )
    }

    /** The mixes there are enough songs for. */
    fun mixes(from: List<Song> = songs): List<Mix> = listOf(Mix(Mix.Kind.LIKE_STARS, likeStars(from)), Mix(Mix.Kind.NOT_HEARD, notHeard(from)), Mix(Mix.Kind.GEMS, gems(from))).filter { it.songs.size >= FEWEST }

    /** A mix that starts with [song] and goes on with songs like it. Another one each time. */
    fun moreLike(song: Song, from: List<Song> = songs): List<Song> {
        val t = of(song)
        val score = from.filter { it.id != song.id && may(it) }.associateWith { s -> alike(t, of(s)) * (0.85 + 0.3 * chance(s.id, now)) + 0.05 * liking(s) }
        return listOf(song) + some(score.keys.filter { score.getValue(it) > 0.15 }.sortedByDescending { score.getValue(it) }, 4, 29)
    }

    /** The artists that are liked, most of all first, each with a song of theirs to say why. */
    fun likedArtists(): List<LikedArtist> = liked.groupBy { of(it).artist }.filterKeys { it.isNotEmpty() && (artists[it] ?: 0.0) >= LIKED }
        .map { (a, l) -> LikedArtist(a, ListenBrainz.names(l.first().under).first(), artists.getValue(a), l.firstOrNull { plays[it.id]?.stars == 5 }?.title?.let(LrcLib::bare)) }.sortedByDescending { it.liking }

    companion object {
        private const val DAY = 86_400_000L
        private const val LIKED = 0.3
        const val FEWEST = 5
        const val MOST = 25
        /** Old podcasts among the songs aren't music. */
        private val SPOKEN = setOf(GenreFamily.SPOKEN.key, "podcast", "podcasts", "audiobook", "audiobooks", "speech")

        internal fun mixed(s: String): Int {
            var h = s.fold(1_125_899_907) { a, c -> a * 31 + c.code }
            h = (h xor (h ushr 16)) * -2_048_144_789
            h = (h xor (h ushr 13)) * -1_028_477_387
            return h xor (h ushr 16)
        }
    }
}

data class LikedArtist(val key: String, val name: String, val liking: Double, /** A song of theirs with 5 stars. */ val favourite: String?)

/** What was said of a song that isn't in the music. */
@Serializable
data class Want(val title: String, val artist: String, /** True: it's wanted. False: not for me. Null: that was taken back. */ val want: Boolean? = null, val at: Long = 0) {
    val said: String get() = if (artist.isBlank()) title else "$artist - $title"
}

/** A song that isn't in the music and might be liked. */
@Serializable
data class NewSong(
    val title: String,
    val artist: String,
    /** "Fans of The Low Tides play this a lot". */
    val why: String = "",
    val listeners: Int? = null,
    /** Half a minute of it, its picture and its page, all at Apple. The sound is only streamed, never kept. */
    val preview: String? = null,
    val cover: String? = null,
    val link: String? = null,
    @Transient val score: Double = 0.0,
) {
    val key: String get() = key(title, artist)
    val popularity: Int? get() = Popularity.of(listeners)

    companion object { fun key(title: String, artist: String) = MusicText.order(ListenBrainz.names(artist).firstOrNull().orEmpty()) + "/" + ListenBrainz.title(title) }
}

/** Finds songs that aren't in the music. */
object NewSongs {
    /** Versions of songs, rather than songs. */
    private val VERSION = Regex("""\b(live|remix|mix|karaoke|instrumental|demo|acoustic|cover|interlude|intro|outro|skit|commentary|session|take \d+|reprise)\b""", RegexOption.IGNORE_CASE)

    /** What's in the music, by [NewSong.key], also under the names of guests' hosts. */
    fun owned(songs: List<Song>): Set<String> = songs.flatMapTo(HashSet()) { listOf(NewSong.key(it.title, it.artist), NewSong.key(it.title, it.under)) }

    /**
     * What could be suggested today, the best first. [top] has the best known songs of artists by [LikedArtist.key];
     * [near] the artists that are like them, with theirs.
     */
    fun pick(
        liked: List<LikedArtist>, songs: List<Song>, top: (String) -> List<ListenBrainz.Heard>, near: (String) -> List<Pair<String, List<ListenBrainz.Heard>>>,
        wants: Map<String, Want>, day: Long,
    ): List<NewSong> {
        val owned = owned(songs)
        val count = songs.groupingBy { ListenBrainz.artist(it) }.eachCount()
        val found = LinkedHashMap<String, NewSong>()
        fun add(h: ListenBrainz.Heard, artist: String, why: String, weight: Double) {
            val s = NewSong(h.title, artist, why, h.listeners)
            val key = s.key
            if (key in owned || wants[key]?.want != null || VERSION.containsMatchIn(h.title) || h.listeners < 20) return
            val score = weight * (0.4 + 0.6 * (ForYou.mixed("$day/$key") and 0xFFFF) / 65_536.0) * (0.5 + (s.popularity ?: 0) / 200.0)
            if (score > (found[key]?.score ?: 0.0)) found[key] = s.copy(score = score)
        }
        for (a in liked) {
            val w = 1 + ln(1 + a.liking)
            val n = count[a.key] ?: 0
            val why = a.favourite?.let { "You gave $it 5 stars" } ?: "You have $n ${if (n == 1) "song" else "songs"} by ${a.name}, not this one"
            top(a.key).take(12).forEach { add(it, a.name, why, w) }
            for ((name, best) in near(a.key)) {
                // An artist there's a lot of already isn't news.
                if ((count[MusicText.order(name)] ?: 0) == 0) best.take(3).forEach { add(it, name, "Fans of ${a.name} play this a lot", w * 1.1) }
            }
        }
        val by = HashMap<String, Int>()
        return found.values.sortedByDescending { it.score }.filter { s -> MusicText.order(s.artist).let { a -> (by[a] ?: 0).also { by[a] = it + 1 } < 2 } }
    }

    /** The songs that are wanted and still aren't there, the newest first. */
    fun wanted(wants: Map<String, Want>, songs: List<Song>): List<Pair<String, Want>> {
        if (wants.values.none { it.want == true }) return emptyList()
        val owned = owned(songs)
        return wants.filter { (k, w) -> w.want == true && k !in owned }.toList().sortedByDescending { it.second.at }
    }

    /** Apple's search for half a minute of a song. Its terms: stream it only, say it's from iTunes, and link to its page. */
    fun appleUrl(title: String, artist: String, country: String): String =
        "https://itunes.apple.com/search?media=music&entity=song&limit=10&country=${country.lowercase()}&term=" + web("$artist $title")

    /** The song with what Apple has of it, or as it was when it isn't there. Throws if it isn't an answer. */
    fun apple(json: String, s: NewSong): NewSong {
        val list = SyncFiles.json.parseToJsonElement(json).jsonObject["results"] as? JsonArray ?: throw IllegalArgumentException("No answer")
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") }
        val title = ListenBrainz.title(s.title)
        val by = BookText.plain(s.artist)
        val hit = list.filterIsInstance<JsonObject>().firstOrNull { r ->
            fun said(k: String) = (r[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            ListenBrainz.title(said("trackName")) == title && " ${BookText.plain(said("artistName"))} ".contains(" $by ") && r.text("previewUrl") != null
        } ?: return s
        return s.copy(preview = hit.text("previewUrl"), cover = hit.text("artworkUrl100"), link = hit.text("trackViewUrl"))
    }
}
