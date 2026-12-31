package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText

/** One file of a song that's there more than once, and how good it is. */
data class SongCopy(val song: Song, /** The end of the file's name: "flac". */ val ext: String) {
    val kbps: Int get() = if (song.durationMs > 0) (song.bytes * 8 / song.durationMs).toInt() else 0
    /** An .m4a can be either: Apple's lossless kind takes far more room than AAC ever does. */
    val lossless: Boolean get() = ext in LOSSLESS || ext == "m4a" && kbps > 500
    /** About what an MP3 of the same quality would have. */
    internal val worth: Double get() = if (lossless) 10_000.0 else kbps * when (ext) { "opus" -> 1.8; "m4a", "aac", "ogg", "oga", "mpc" -> 1.3; else -> 1.0 }

    /** "Lossless FLAC", "MP3 320". The picture inside makes a file a little bigger than its sound. */
    val label: String get() {
        val name = when (ext) { "m4a", "aac" -> if (lossless) "ALAC" else "AAC"; "ogg", "oga" -> "OGG"; "opus" -> "Opus"; "aif", "aiff" -> "AIFF"; else -> ext.uppercase() }
        if (lossless) return "Lossless $name"
        val usual = RATES.minBy { kotlin.math.abs(it - kbps) }
        return if (kbps <= 0) name else "$name ${if (kotlin.math.abs(usual - kbps) <= usual * 0.08) usual else kbps}"
    }

    private companion object {
        val LOSSLESS = setOf("flac", "wav", "aif", "aiff", "ape", "wv")
        val RATES = listOf(64, 96, 128, 160, 192, 224, 256, 320)
    }
}

/** The copies of one song, the best first. */
data class SongTwice(val copies: List<SongCopy>) {
    /** The same whatever order they're in. */
    val ids: Set<String> get() = copies.mapTo(LinkedHashSet()) { it.song.id }
}

/**
 * Finds songs that are there more than once: on an album and on a best-of, or as two files of different quality. What's
 * said to be another version (live, a remix, acoustic) isn't a copy, and neither is one that's longer or shorter.
 */
object SongCopies {
    /** Words after a title that say nothing about the recording. */
    private val SAME = Regex("""(?i)\s*(?:[(\[]\s*(?:$SAID)[^)\]]*[)\]]|\s-\s*(?:$SAID).*$)""")
    private const val SAID = """(?:\d{4}\s+)?(?:digital(?:ly)?\s+)?remaster(?:ed)?|album version|original version|feat\.?\s|ft\.?\s|featuring\s"""
    private val OTHER = setOf("live", "unplugged", "acoustic", "remix", "mix", "demo", "karaoke", "instrumental", "session", "sessions", "concert", "edit", "extended", "rehearsal", "outtake", "alternate", "version", "cover", "tribute", "commentary")
    private val BEST_OF = Regex("""(?i)\b(best of|greatest|hits|collection|anthology|essential|gold|various|now that's|soundtrack|compilation)\b""")
    private const val CLOSE_MS = 3_000L

    /** [apart]: groups that were said not to be the same song. A copy that's new to one is asked about again. */
    fun find(all: List<SongCopy>, apart: Collection<Set<String>> = emptyList()): List<SongTwice> =
        all.filter { it.song.artist.isNotBlank() && it.song.title.isNotBlank() && it.song.durationMs > 0 }.groupBy(::key).values.filter { it.size > 1 }.flatMap(::together)
            .filter { list -> list.size > 1 }.map { SongTwice(it.sortedWith(BEST)) }.filter { t -> apart.none { it.containsAll(t.ids) } }
            .sortedWith(compareBy({ it.copies[0].song.byArtist }, { it.copies[0].song.byTitle }))

    private fun key(c: SongCopy): String {
        val title = BookText.plain(c.song.title.replace(SAME, "").ifBlank { c.song.title })
        val artist = MusicText.order(c.song.artist.replace(SAME, "").ifBlank { c.song.artist })
        val words = (BookText.plain(c.song.title.replace(SAME, "")) + " " + BookText.plain(c.song.album)).split(' ').filter { it in OTHER }.toSortedSet()
        return "$artist\n$title\n$words"
    }

    /** Those that are as long as each other, give or take a few seconds. */
    private fun together(list: List<SongCopy>): List<List<SongCopy>> {
        val out = ArrayList<ArrayList<SongCopy>>()
        for (c in list.sortedBy { it.song.durationMs }) {
            val last = out.lastOrNull()
            if (last != null && c.song.durationMs - last[0].song.durationMs <= CLOSE_MS) last += c else out += arrayListOf(c)
        }
        return out
    }

    private val BEST: Comparator<SongCopy> = compareByDescending<SongCopy> { it.worth }.thenBy { it.song.album.isBlank() }.thenBy { MusicText.various(it.song.albumArtist) || BEST_OF.containsMatchIn(it.song.album) }
        .thenBy { it.song.year ?: Int.MAX_VALUE }.thenBy { it.song.id }

    /** Hidden copies after another look through the folders, and which songs' plays and stars go where for it. */
    data class Settled(val hidden: Map<String, String>, val moves: Map<String, String>)

    /**
     * [hidden] goes from each hidden copy to the song that was kept. [now]: every song there is, hidden or not. [renamed]: ids that
     * changed with the files' tags. When the kept one is gone, a copy that was hidden takes its place.
     */
    fun settle(hidden: Map<String, String>, renamed: Map<String, String>, now: Set<String>): Settled {
        val moves = HashMap(renamed)
        val out = LinkedHashMap<String, String>()
        for ((was, to) in hidden.entries.map { it.value to it.key }.groupBy({ it.first }, { it.second })) {
            val kept = renamed[was] ?: was
            val copies = to.map { renamed[it] ?: it }.filter { it in now && it != kept }.distinct()
            // What a hidden copy was called before still means the one that was kept.
            for (c in to) if (c in renamed) moves[c] = kept
            if (kept in now) copies.forEach { out[it] = kept }
            else copies.firstOrNull()?.let { first ->
                moves[was] = first
                for (c in to) if (c in renamed) moves[c] = first
                copies.drop(1).forEach { out[it] = first }
            }
        }
        return Settled(out, moves.filter { (a, b) -> a != b })
    }
}
