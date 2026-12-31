package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Where a song's words came from. */
enum class LyricsFrom { FILE, LRCLIB, PASTED }

/** A song's words, as they're kept on the PC and sent to the phone. */
@Serializable
data class Lyrics(
    /** As they were found: with a time in front of each line ("[00:12.30]"), or plain. */
    val text: String,
    val from: LyricsFrom,
) {
    val lines: List<LyricLine> by lazy { Lrc.parse(text) }
    /** They follow the music. */
    val timed: Boolean by lazy { lines.any { it.atMs != null } }

    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): Lyrics? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }

        /** Null when there are no words in it. */
        fun of(text: String?, from: LyricsFrom): Lyrics? = text?.replace("\u0000", "")?.trim()?.take(MOST)?.let { Lyrics(it, from) }?.takeIf { l -> l.lines.any { it.text.isNotBlank() } }

        private const val MOST = 60_000
    }
}

/** One line; [atMs] is when it's sung, null when that isn't known. An empty one is a pause. */
data class LyricLine(val text: String, val atMs: Long? = null)

/** Words with times in front of the lines, the way .lrc files have them. */
object Lrc {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    /** "[ar:...]", "[offset:+500]" */
    private val ABOUT = Regex("""^\[([A-Za-z#]+):(.*)]$""")
    /** Times of single words, in some files. */
    private val WORD = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

    fun parse(text: String): List<LyricLine> {
        val rows = text.removePrefix("\uFEFF").lines().map { it.trim() }
        if (rows.none { TIME.matchesAt(it, 0) }) return tidy(rows.map { LyricLine(it) })
        var offset = 0L
        val out = ArrayList<LyricLine>()
        for (row in rows) {
            var at = 0
            val times = ArrayList<Long>()
            while (true) {
                val m = TIME.matchAt(row, at) ?: break
                val (min, sec, part) = m.destructured
                times += min.toLong() * 60_000 + sec.toLong() * 1000 + (part.padEnd(3, '0').toLongOrNull() ?: 0)
                at = m.range.last + 1
                while (at < row.length && row[at] == ' ') at++
            }
            if (times.isEmpty()) {
                ABOUT.matchEntire(row)?.let { m -> if (m.groupValues[1].equals("offset", ignoreCase = true)) offset = m.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0 }
                continue
            }
            val words = row.substring(at).replace(WORD, "").replace(Regex(" {2,}"), " ").trim()
            times.forEach { out += LyricLine(words, it) }
        }
        // A positive offset means the words come sooner.
        return tidy(out.map { it.copy(atMs = (it.atMs!! - offset).coerceAtLeast(0)) }.sortedBy { it.atMs })
    }

    /** No empty lines at the ends, and never two of them in a row. */
    private fun tidy(lines: List<LyricLine>): List<LyricLine> =
        lines.filterIndexed { i, l -> l.text.isNotEmpty() || i > 0 && lines[i - 1].text.isNotEmpty() }.let { l -> if (l.lastOrNull()?.text?.isEmpty() == true && l.last().atMs == null) l.dropLast(1) else l }

    /** The line that's sung at [ms]; -1 before the first, or when there are no times. */
    fun at(lines: List<LyricLine>, ms: Long): Int = lines.indexOfLast { it.atMs != null && it.atMs <= ms }
}

/** Finding the words that are in a song's own file. */
object LyricsTags {
    /** With times first. MP3 files have the language behind the name: "lyrics-eng". */
    fun of(tags: Map<String, String>): String? =
        tags.filterKeys { k -> NAMES.any { k == it || k.startsWith("$it-") } }.values.filter { it.isNotBlank() }.maxByOrNull { t -> if (Lrc.parse(t).any { it.atMs != null }) 1 else 0 }

    private val NAMES = listOf("syncedlyrics", "lyrics", "unsyncedlyrics", "unsynced lyrics", "uslt", "sylt")
}

/** LRCLIB (https://lrclib.net), a free database of lyrics: what to ask it, and what it answers. */
object LrcLib {
    const val SITE = "https://lrclib.net"

    @Serializable
    data class Hit(
        val id: Long = 0,
        val trackName: String? = null,
        val artistName: String? = null,
        val albumName: String? = null,
        /** In seconds. */
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    ) {
        /** Timed if there are such. */
        val lyrics: Lyrics? by lazy { Lyrics.of(syncedLyrics, LyricsFrom.LRCLIB)?.takeIf { it.timed } ?: Lyrics.of(plainLyrics, LyricsFrom.LRCLIB) }
    }

    /** Asks for this very song. It wants an artist. */
    fun exact(s: Song): String = "/api/get" + query("track_name" to s.title, "artist_name" to s.artist, "album_name" to s.album, "duration" to (s.durationMs / 1000).takeIf { it > 0 }?.toString().orEmpty())

    /** Asks for songs like it. */
    fun search(title: String, artist: String): String = "/api/search" + query("track_name" to title, "artist_name" to artist)

    private fun query(vararg parts: Pair<String, String>) = parts.filter { it.second.isNotBlank() }.joinToString("&", "?") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) append(c.toChar()) else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }

    fun one(text: String): Hit? = runCatching { SyncFiles.json.decodeFromString(Hit.serializer(), text) }.getOrNull()
    fun list(text: String): List<Hit> = runCatching { SyncFiles.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Hit.serializer()), text) }.getOrDefault(emptyList())

    /** "Song (2011 Remaster)" and "Song - Live" as they're looked for when the whole title gives nothing. */
    fun bare(title: String): String = title.replace(EXTRA, "").replace(BEHIND, "").trim().ifBlank { title }

    private val EXTRA = Regex("""\s*[(\[][^)\]]*(?:remaster|feat\.?|ft\.|version|edit|mono|stereo|bonus|deluxe|explicit)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val BEHIND = Regex("""\s+-\s+[^-]*(?:remaster|version|edit|mono|stereo|bonus)[^-]*$""", RegexOption.IGNORE_CASE)

    /** "The Low Tides" is in "The Low Tides feat. Tom" and in "Tom and The Low Tides". One word alone has to come first. */
    private fun within(small: String, big: String) = "$big ".startsWith("$small ") || ' ' in small && " $big ".contains(" $small ")

    /** The one of [hits] that's surely this song: its name, its artist and about its length. Timed ones go first. */
    fun pick(s: Song, hits: List<Hit>): Hit? {
        val title = BookText.plain(bare(s.title))
        val artists = listOf(s.artist, s.albumArtist).map { BookText.plain(it) }.filter { it.isNotBlank() }
        return hits.filter { h ->
            val by = BookText.plain(h.artistName.orEmpty())
            BookText.plain(bare(h.trackName.orEmpty())) == title && by.isNotBlank() && artists.any { within(by, it) || within(it, by) } &&
                (s.durationMs <= 0 || h.duration != null && abs(h.duration * 1000 - s.durationMs) <= 4_000) && (h.instrumental || h.lyrics != null)
        }.minWithOrNull(compareBy({ it.lyrics?.timed != true }, { abs((it.duration ?: 0.0) * 1000 - s.durationMs) }))
    }
}
