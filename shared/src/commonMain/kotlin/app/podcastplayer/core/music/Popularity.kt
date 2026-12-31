package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** How well known a song is, from how many people on ListenBrainz played it. */
object Popularity {
    /** The best known songs there are about here. */
    private const val MOST = 250_000.0
    private const val WELL = 60

    enum class Known(val label: String) { WELL("Well known"), LESS("Lesser known") }

    /** 1 to 100. Ten times as many people is a step up, not ten times the number: 1,000 people give about 41, 41,000 about 79. */
    fun of(listeners: Int?): Int? =
        if (listeners == null || listeners <= 0) null else ((ln(listeners.toDouble()) / ln(MOST)).coerceIn(0.0, 1.0).pow(1.5) * 100).roundToInt().coerceIn(1, 100)

    fun known(popularity: Int): Known = if (popularity >= WELL) Known.WELL else Known.LESS

    /** What the number stands for: "41,200 people on ListenBrainz played it. It is this artist's most played song." */
    fun said(s: Song): String? {
        val n = s.listeners?.takeIf { it > 0 } ?: return null
        val people = if (n == 1) "1 person" else "${n.toString().reversed().chunked(3).joinToString(",").reversed()} people"
        return "$people on ListenBrainz played it." + when (s.rank) {
            null -> ""
            1 -> " It is this artist's most played song."
            in 2..20 -> " It is number ${s.rank} of this artist's songs."
            else -> ""
        }
    }
}

/**
 * MusicBrainz and ListenBrainz, open databases of music and of what people play: what to ask them, and what they
 * answer. ListenBrainz wants the code of a (free) account with each question. Artists are found by name at the first; the second then has all songs of an artist.
 */
object ListenBrainz {
    const val SITE = "https://api.listenbrainz.org"
    const val NAMES = "https://musicbrainz.org"

    @Serializable
    data class Artist(val id: String = "", val name: String = "", val aliases: List<Alias> = emptyList())
    @Serializable
    data class Alias(val name: String = "")
    @Serializable
    private data class Found(val artists: List<Artist>? = null)

    @Serializable
    private data class Valid(val valid: Boolean = false)

    @Serializable
    private data class Row(
        @SerialName("recording_name") val title: String? = null,
        @SerialName("total_user_count") val listeners: Int? = null,
    )

    @Serializable
    private data class Near(@SerialName("similar_artist_name") val name: String? = null)

    /** A song, as far as people play it. */
    @Serializable
    data class Heard(val title: String, val listeners: Int)

    @Serializable
    data class Similar(val id: String, val name: String)

    /** One question can be about several. */
    fun findArtists(names: List<String>): String =
        "/ws/2/artist?fmt=json&limit=${if (names.size == 1) 10 else 100}&query=" + web(names.joinToString(" OR ") { "artist:\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" })
    fun songsOf(artist: String): String = "/1/popularity/top-recordings-for-artist/$artist"
    fun near(artist: String): String = "/1/lb-radio/artist/$artist?mode=easy&max_similar_artists=8&max_recordings_per_artist=1&pop_begin=0&pop_end=100"

    /** The artists of that very name, the likeliest first. Null when it isn't an answer. */
    fun artists(text: String, name: String): List<Artist>? {
        val all = runCatching { SyncFiles.json.decodeFromString(Found.serializer(), text) }.getOrNull()?.artists ?: return null
        val want = MusicText.order(name)
        return all.filter { MusicText.order(it.name) == want } + all.filter { a -> MusicText.order(a.name) != want && a.aliases.any { MusicText.order(it.name) == want } }
    }

    /** An artist's songs, the most played first. One that's there as several recordings counts as its best known. */
    fun songs(text: String): List<Heard>? = runCatching { SyncFiles.json.decodeFromString(ListSerializer(Row.serializer()), text) }.getOrNull()
        ?.filter { !it.title.isNullOrBlank() && (it.listeners ?: 0) > 0 }
        // The name most people know it by, rather than "... (2011 remaster)".
        ?.groupBy { title(it.title!!) }?.map { (_, l) -> l.maxBy { it.listeners!! }.let { Heard(LrcLib.bare(it.title!!), it.listeners!!) } }
        ?.sortedByDescending { it.listeners }

    /** Artists that are played by the same people. The one that was asked for is in the answer too. */
    fun similar(text: String, artist: String): List<Similar>? = runCatching { SyncFiles.json.decodeFromString(NEAR, text) }.getOrNull()
        ?.mapNotNull { (id, l) -> l.firstNotNullOfOrNull { it.name?.ifBlank { null } }?.let { Similar(id, it) } }?.filter { it.id != artist }

    /** Whether a code is one of theirs. */
    fun valid(text: String): Boolean = runCatching { SyncFiles.json.decodeFromString(Valid.serializer(), text) }.getOrNull()?.valid == true

    private val NEAR = MapSerializer(String.serializer(), ListSerializer(Near.serializer()))

    /** What a song is recognised by: "Song (2011 Remaster)" is "song". */
    fun title(s: String): String = BookText.plain(LrcLib.bare(s))

    /** The names an artist can be found by: "Tom feat. Ann" is Tom's, and "Tom & Ann" may be under Tom. */
    fun names(artist: String): List<String> {
        val main = artist.split(GUEST, limit = 2).first().trim().ifBlank { artist.trim() }
        return listOf(main, main.split(AND, limit = 2).first().trim()).filter { it.isNotBlank() }.distinct()
    }

    /** Songs by one artist share this. */
    fun artist(s: Song): String = MusicText.order(names(s.under).firstOrNull().orEmpty())

    private val GUEST = Regex("""\s+[(\[]?(?:feat\.?|ft\.?|featuring)\s+|\s*;\s*""", RegexOption.IGNORE_CASE)
    private val AND = Regex("""\s*,\s+|\s+&\s+|\s+(?:and|with|x|vs\.?)\s+|\s*/\s*""", RegexOption.IGNORE_CASE)
}

/** For an address: everything but plain letters and digits is written as numbers. */
internal fun web(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) append(c.toChar()) else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
    }
}
