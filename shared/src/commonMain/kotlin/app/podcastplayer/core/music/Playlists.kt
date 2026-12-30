package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import kotlinx.serialization.Serializable

enum class SongSort(val label: String) {
    TITLE("Song"), ARTIST("Artist"), ALBUM("Album"), GENRE("Genre"), YEAR("Year"), LENGTH("Length"), PLAYS("Plays"),
    ADDED("Added"), HEARD("Last played");

    /** Numbers and dates are first shown with the most on top. */
    val downFirst: Boolean get() = this == YEAR || this == PLAYS || this == ADDED || this == HEARD
}

private const val DAY = 86_400_000L

enum class Played(val label: String, internal val said: String) {
    NEVER("Never", "never played"), NOT_LATELY("Not in 3 months", "not in 3 months"), NOT_IN_A_YEAR("Not in a year", "not in a year"), OFTEN("Often (10 or more)", "played often");

    fun fits(p: SongPlays?, now: Long): Boolean = when (this) {
        NEVER -> p == null || p.count == 0
        NOT_LATELY -> p != null && p.count > 0 && now - p.lastAt > 90 * DAY
        NOT_IN_A_YEAR -> p != null && p.count > 0 && now - p.lastAt > 365 * DAY
        OFTEN -> p != null && p.count >= 10
    }
}

enum class Added(val label: String, private val days: Int) {
    MONTH("In the last month", 31), YEAR("In the last year", 365);

    fun fits(at: Long, now: Long): Boolean = at > 0 && now - at <= days * DAY
}

enum class SongFacet(val label: String) { GENRE("Genre"), YEARS("Years"), PLAYED("Played"), ADDED("Added") }

data class SongOption(val key: String, val label: String, val count: Int, val on: Boolean)

/** Which songs, in what order: the Songs page as it's set, and what a playlist that fills itself goes by. */
@Serializable
data class SongRule(
    val words: String = "",
    /** By facet name: the ticked keys. Within a facet any will do, between facets all must fit. */
    val picked: Map<SongFacet, Set<String>> = emptyMap(),
    val sort: SongSort = SongSort.TITLE,
    val down: Boolean = false,
    /** At most this many, from the top of the order. */
    val limit: Int? = null,
) {
    /** In words: "Folk or Jazz · 2010s · Never played or not in 3 months · at most 50". */
    val label: String get() = (
        listOfNotNull(words.trim().ifBlank { null }?.let { "\"$it\"" }) + SongFacet.entries.mapNotNull { f ->
            val on = picked[f].orEmpty()
            when (f) {
                SongFacet.GENRE -> on.map { if (it == NONE) "no genre" else it.replaceFirstChar { c -> c.uppercase() } }
                SongFacet.YEARS -> on.sorted().map { if (it == NONE) "no year" else "${it}s" }
                SongFacet.PLAYED -> Played.entries.filter { it.name in on }.map { it.said }
                SongFacet.ADDED -> Added.entries.filter { it.name in on }.map { "added " + it.label.lowercase() }
            }.joinToString(" or ").ifEmpty { null }
        } + listOfNotNull(limit?.let { "at most $it" })
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }.ifEmpty { "All your music" }

    val filtering: Boolean get() = words.isNotBlank() || picked.isNotEmpty()

    fun toggle(f: SongFacet, key: String): SongRule {
        val now = picked[f].orEmpty().let { if (key in it) it - key else it + key }
        return copy(picked = if (now.isEmpty()) picked - f else picked + (f to now))
    }

    /** A click on a column: by it, or the other way round. */
    fun sortBy(s: SongSort): SongRule = if (s == sort) copy(down = !down) else copy(sort = s, down = s.downFirst)

    private fun keys(f: SongFacet, s: Song, p: SongPlays?, now: Long): List<String> = when (f) {
        SongFacet.GENRE -> s.genres.map { it.lowercase() }.ifEmpty { listOf(NONE) }
        SongFacet.YEARS -> listOf(s.year?.let { "${it / 10 * 10}" } ?: NONE)
        SongFacet.PLAYED -> Played.entries.filter { it.fits(p, now) }.map { it.name }
        SongFacet.ADDED -> Added.entries.filter { it.fits(s.addedAt, now) }.map { it.name }
    }

    private fun fits(s: Song, p: SongPlays?, now: Long, except: SongFacet? = null): Boolean =
        picked.all { (f, on) -> f == except || keys(f, s, p, now).any { it in on } }

    private fun found(songs: List<Song>): List<Song> {
        val want = BookText.plain(words).split(' ').filter { it.isNotEmpty() }
        return if (want.isEmpty()) songs else songs.filter { s -> want.all { it in s.find } }
    }

    fun apply(songs: List<Song>, plays: Map<String, SongPlays>, now: Long): List<Song> {
        val list = sorted(found(songs).filter { fits(it, plays[it.id], now) }, plays)
        return if (limit != null) list.take(limit) else list
    }

    fun sorted(songs: List<Song>, plays: Map<String, SongPlays>): List<Song> {
        val by: Comparator<Song> = when (sort) {
            SongSort.TITLE -> compareBy { it.byTitle }
            SongSort.ARTIST -> compareBy { it.byArtist }
            SongSort.ALBUM -> compareBy { it.byAlbum }
            SongSort.GENRE -> compareBy { it.genres.firstOrNull()?.lowercase().orEmpty() }
            SongSort.YEAR -> compareBy { it.year ?: 0 }
            SongSort.LENGTH -> compareBy { it.durationMs }
            SongSort.PLAYS -> compareBy { plays[it.id]?.count ?: 0 }
            SongSort.ADDED -> compareBy { it.addedAt }
            SongSort.HEARD -> compareBy { plays[it.id]?.lastAt ?: 0L }
        }
        // What's the same stays in album order, whichever way the list goes.
        return songs.sortedWith((if (down) by.reversed() else by).thenBy { it.byArtist }.thenBy { it.byAlbum }.then(Songs.ALBUM_ORDER))
    }

    /** What can be ticked, with how many songs each would give with the other filters as they are. */
    fun options(songs: List<Song>, plays: Map<String, SongPlays>, now: Long): Map<SongFacet, List<SongOption>> {
        val found = found(songs)
        return SongFacet.entries.associateWith { f ->
            val on = picked[f].orEmpty()
            val counts = HashMap<String, Int>()
            val names = HashMap<String, String>()
            // Genres are in the order of how many songs they have in all: ticking one doesn't move the others about.
            val whole = HashMap<String, Int>()
            for (s in found) {
                if (f == SongFacet.GENRE) for (g in s.genres) { names.getOrPut(g.lowercase()) { g }; whole[g.lowercase()] = (whole[g.lowercase()] ?: 0) + 1 }
                if (fits(s, plays[s.id], now, except = f)) for (k in keys(f, s, plays[s.id], now)) counts[k] = (counts[k] ?: 0) + 1
            }
            fun option(key: String, label: String) = SongOption(key, label, counts[key] ?: 0, key in on)
            when (f) {
                SongFacet.GENRE -> (counts.keys + on - NONE).sortedWith(compareBy({ -(whole[it] ?: 0) }, { it })).map { option(it, names[it] ?: it) } + option(NONE, "No genre")
                SongFacet.YEARS -> (counts.keys + on - NONE).sortedDescending().map { option(it, "${it}s") } + option(NONE, "No year")
                SongFacet.PLAYED -> Played.entries.map { option(it.name, it.label) }
                SongFacet.ADDED -> Added.entries.map { option(it.name, it.label) }
            }.filter { it.count > 0 || it.on }
        }
    }

    companion object { const val NONE = "-" }
}

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    /** The songs, in order, when it was made by hand. */
    val songs: List<String> = emptyList(),
    /** When set, it fills itself. */
    val rule: SongRule? = null,
    val changedAt: Long = 0,
) {
    val fillsItself: Boolean get() = rule != null

    /** A song that isn't there now (its drive is off) keeps its place in the list, and isn't shown. */
    fun songs(all: Map<String, Song>, plays: Map<String, SongPlays>, now: Long): List<Song> =
        rule?.apply(all.values.toList(), plays, now) ?: songs.mapNotNull { all[it] }

    /** A song is in a list once. */
    fun with(ids: List<String>): Playlist = copy(songs = (songs + ids).distinct())

    fun without(ids: Set<String>): Playlist = copy(songs = songs - ids)

    /** Moves [ids] together one place up ([step] -1) or down (1), or to the top or the end with a large one. */
    fun moved(ids: Set<String>, step: Int): Playlist {
        val mine = songs.filter { it in ids }
        if (mine.isEmpty() || step == 0) return this
        val rest = songs - ids
        val first = songs.indexOf(mine.first())
        val at = if (step < 0) first + step else songs.take(songs.indexOf(mine.last()) + 1).count { it !in ids } + step
        return at.coerceIn(0, rest.size).let { copy(songs = rest.take(it) + mine + rest.drop(it)) }
    }

    companion object {
        /** The ones that are there to begin with. */
        fun first(now: Long): List<Playlist> = listOf(
            Playlist("not-heard-lately", "Not heard lately", rule = SongRule(picked = mapOf(SongFacet.PLAYED to setOf(Played.NEVER.name, Played.NOT_LATELY.name)), sort = SongSort.HEARD, limit = 50), changedAt = now),
            Playlist("added-this-year", "Added in the last year", rule = SongRule(picked = mapOf(SongFacet.ADDED to setOf(Added.YEAR.name)), sort = SongSort.ADDED, down = true), changedAt = now),
        )
    }
}

/** Playlist files from other players (.m3u, .m3u8). */
object M3u {
    class Line(val path: String, val title: String?)

    fun parse(text: String): List<Line> {
        var title: String? = null
        return text.removePrefix("\uFEFF").lines().mapNotNull { raw ->
            val l = raw.trim()
            when {
                l.startsWith("#EXTINF", ignoreCase = true) -> { title = l.substringAfter(',', "").trim().ifBlank { null }; null }
                l.isEmpty() || l.startsWith("#") -> null
                else -> Line(l, title).also { title = null }
            }
        }
    }

    /**
     * The songs a file names, in order. [places] has each song's file, as "D:/Music/a/b.mp3" and the like.
     * A list from another PC names other drives: then the last parts of the place have to do, or "Artist - Title".
     */
    fun match(lines: List<Line>, songs: List<Song>, places: Map<String, String>): List<String?> {
        fun tidy(p: String) = p.replace('\\', '/').removePrefix("./").lowercase()
        fun end(p: String, n: Int) = tidy(p).split('/').takeLast(n).joinToString("/")
        // Only what fits a single song counts.
        fun <T> single(key: (Pair<String, String>) -> T): Map<T, String> = places.toList().groupBy(key).filterValues { it.size == 1 }.mapValues { it.value.first().first }
        val whole = single { tidy(it.second) }
        val three = single { end(it.second, 3) }
        val two = single { end(it.second, 2) }
        val one = single { end(it.second, 1) }
        val named = songs.groupBy { BookText.plain(it.artist + " " + it.title) }
        return lines.map { l -> whole[tidy(l.path)] ?: three[end(l.path, 3)] ?: two[end(l.path, 2)] ?: one[end(l.path, 1)] ?: l.title?.let { named[BookText.plain(it)] }?.firstOrNull()?.id }
    }
}
