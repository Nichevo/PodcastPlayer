package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.math.roundToInt

enum class SongSort(val label: String) {
    TITLE("Song"), ARTIST("Artist"), ALBUM("Album"), GENRE("Genre"), YEAR("Year"), LENGTH("Length"), PLAYS("Plays"),
    ADDED("Added"), HEARD("Last played"), BPM("BPM"), STARS("Stars"), POPULARITY("Popularity");

    /** Numbers and dates are first shown with the most on top. */
    val downFirst: Boolean get() = this == YEAR || this == PLAYS || this == ADDED || this == HEARD || this == STARS || this == POPULARITY
}

/** How fast a song is, in beats a minute. */
enum class Speed(val label: String, internal val said: String, private val from: Int, private val below: Int) {
    SLOW("Slow (under 90)", "slow", 0, 90), MEDIUM("Medium (90 to 119)", "medium speed", 90, 120), FAST("Fast (120 to 149)", "fast", 120, 150), FASTEST("Very fast (150 and up)", "very fast", 150, 1_000);

    /** As it's shown: 119.6 is 120. */
    fun fits(bpm: Double): Boolean = bpm.roundToInt() in from until below
}

/**
 * Songs to walk or run to: those between two speeds, in beats a minute. It's one of the keys under [SongFacet.SPEED],
 * so an app from before it was there passes it on unharmed.
 */
data class Beat(val from: Int, val to: Int, /** One at 60 fits a walk at 120 too, and one at 170 a stroll at 85. */ val doubles: Boolean = true) {
    val key: String get() = "$from-$to" + if (doubles) "x2" else ""
    val said: String get() = "$from to $to BPM"

    /** The speed it's walked at: its own, twice that or half; null when none of them fits. */
    fun of(bpm: Double?): Double? = if (bpm == null) null else (if (doubles) listOf(bpm, bpm * 2, bpm / 2) else listOf(bpm)).firstOrNull { it.roundToInt() in from..to }

    companion object {
        private val KEY = Regex("""(\d{1,3})-(\d{1,3})(x2)?""")
        fun of(key: String): Beat? = KEY.matchEntire(key)?.groupValues?.let { (_, a, b, x) -> Beat(a.toInt(), b.toInt(), x.isNotEmpty()) }
    }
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

enum class SongFacet(val label: String) { GENRE("Genre"), SPEED("Speed (BPM)"), YEARS("Years"), PLAYED("Played"), ADDED("Added"), STARRED("Stars"), KNOWN("Popularity") }

data class SongOption(val key: String, val label: String, val count: Int, val on: Boolean, /** The big group it's in: a genre under "Rock". */ val under: String? = null)

/** Which songs, in what order: the Songs page as it's set, and what a playlist that fills itself goes by. */
@Serializable(with = SongRuleFile::class)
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
                SongFacet.GENRE -> on.map { if (it == NONE) "no genre" else GenreFamily.of(it)?.label ?: it.replaceFirstChar { c -> c.uppercase() } }
                SongFacet.YEARS -> on.sorted().map { if (it == NONE) "no year" else "${it}s" }
                SongFacet.PLAYED -> Played.entries.filter { it.name in on }.map { it.said }
                SongFacet.ADDED -> Added.entries.filter { it.name in on }.map { "added " + it.label.lowercase() }
                SongFacet.STARRED -> if (STARRED in on) listOf("starred") else on.sortedDescending().map { if (it == "1") "1 star" else "$it stars" }
                SongFacet.KNOWN -> Popularity.Known.entries.filter { it.name in on }.map { it.label.lowercase() } + listOfNotNull("no popularity".takeIf { NONE in on })
                SongFacet.SPEED -> Speed.entries.filter { it.name in on }.map { it.said } + on.mapNotNull { Beat.of(it)?.said } + listOfNotNull("no BPM".takeIf { NONE in on })
            }.joinToString(" or ").ifEmpty { null }
        } + listOfNotNull(limit?.let { "at most $it" })
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }.ifEmpty { "All your music" }

    /** The speeds it asks for, when it was made by beat. */
    val beat: Beat? get() = picked[SongFacet.SPEED]?.firstNotNullOfOrNull(Beat::of)

    val filtering: Boolean get() = words.isNotBlank() || picked.isNotEmpty()

    /**
     * The ticked keys, as songs have them. A playlist from before genres were split still has "pop, rock" for one:
     * that's now either of the two.
     */
    private val wanted: Map<SongFacet, Set<String>> by lazy {
        picked.mapValues { (f, on) -> if (f != SongFacet.GENRE) on else on.flatMapTo(HashSet()) { if (it == NONE || GenreFamily.of(it) != null) listOf(it) else Genres.split(it).map(Genres::plain) } }
    }

    fun toggle(f: SongFacet, key: String): SongRule {
        val on = picked[f].orEmpty()
        val now = when {
            f == SongFacet.GENRE -> toggleGenre(on, key)
            key in on -> on - key
            // Any stars, or only some numbers of them: not both.
            f == SongFacet.STARRED -> if (key == STARRED) setOf(key) else on - STARRED + key
            else -> on + key
        }
        return copy(picked = if (now.isEmpty()) picked - f else picked + (f to now))
    }

    /** A big group stands for all that's in it. Ticking one of its genres instead leaves only that. */
    private fun toggleGenre(on: Set<String>, key: String): Set<String> {
        fun same(k: String) = k == key || GenreFamily.of(k).let { it != null && it == GenreFamily.of(key) } || GenreFamily.of(k) == null && GenreFamily.of(key) == null && k != NONE && key != NONE && Genres.plain(k) == Genres.plain(key)
        if (on.any(::same)) return on.filterNotTo(LinkedHashSet(), ::same)
        val group = GenreFamily.of(key)
        return when {
            key == NONE -> on
            group != null -> on.filterTo(LinkedHashSet()) { it == NONE || GenreFamily.of(it) != null || Genres.family(it) != group }
            else -> on - Genres.family(key).key
        } + key
    }

    /** A click on a column: by it, or the other way round. */
    fun sortBy(s: SongSort): SongRule = if (s == sort) copy(down = !down) else copy(sort = s, down = s.downFirst)

    private fun keys(f: SongFacet, s: Song, p: SongPlays?, now: Long): Collection<String> = when (f) {
        SongFacet.GENRE -> s.genreKeys
        SongFacet.YEARS -> listOf(s.year?.let { "${it / 10 * 10}" } ?: NONE)
        SongFacet.PLAYED -> Played.entries.filter { it.fits(p, now) }.map { it.name }
        SongFacet.ADDED -> Added.entries.filter { it.fits(s.addedAt, now) }.map { it.name }
        SongFacet.STARRED -> if (p != null && p.stars > 0) listOf(STARRED, "${p.stars}") else emptyList()
        SongFacet.KNOWN -> listOf(s.popularity?.let { Popularity.known(it).name } ?: NONE)
        SongFacet.SPEED -> listOf(s.bpm?.let { b -> Speed.entries.first { it.fits(b) }.name } ?: NONE)
    }

    private fun fits(s: Song, p: SongPlays?, now: Long, except: SongFacet? = null): Boolean =
        wanted.all { (f, on) -> f == except || keys(f, s, p, now).any { it in on } || f == SongFacet.SPEED && beats.any { it.of(s.bpm) != null } }

    private val beats: List<Beat> by lazy { picked[SongFacet.SPEED].orEmpty().mapNotNull(Beat::of) }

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
            SongSort.STARS -> compareBy { plays[it.id]?.stars ?: 0 }
            SongSort.POPULARITY -> compareBy { s -> s.listeners?.takeIf { it > 0 } ?: if (down) -1 else Int.MAX_VALUE }
            // The ones that aren't measured are at the end either way.
            SongSort.BPM -> compareBy { s -> beats.firstNotNullOfOrNull { it.of(s.bpm) } ?: s.bpm ?: if (down) 0.0 else 1_000.0 }
        }
        // What's the same stays in album order, whichever way the list goes.
        return songs.sortedWith((if (down) by.reversed() else by).thenBy { it.byArtist }.thenBy { it.byAlbum }.then(Songs.ALBUM_ORDER))
    }

    /** What can be ticked, with how many songs each would give with the other filters as they are. */
    fun options(songs: List<Song>, plays: Map<String, SongPlays>, now: Long): Map<SongFacet, List<SongOption>> {
        val found = found(songs)
        return SongFacet.entries.associateWith { f ->
            val on = wanted[f].orEmpty()
            val counts = HashMap<String, Int>()
            val names = HashMap<String, String>()
            // Genres are in the order of how many songs they have in all: ticking one doesn't move the others about.
            val whole = HashMap<String, Int>()
            for (s in found) {
                if (f == SongFacet.GENRE) { for (g in s.genres) names.getOrPut(Genres.plain(g)) { g }; for (k in s.genreKeys) whole[k] = (whole[k] ?: 0) + 1 }
                if (fits(s, plays[s.id], now, except = f)) for (k in keys(f, s, plays[s.id], now)) counts[k] = (counts[k] ?: 0) + 1
            }
            fun option(key: String, label: String) = SongOption(key, label, counts[key] ?: 0, key in on)
            when (f) {
                SongFacet.GENRE -> genreOptions(counts, whole, names, on)
                SongFacet.YEARS -> (counts.keys + on - NONE).sortedDescending().map { option(it, "${it}s") } + option(NONE, "No year")
                SongFacet.PLAYED -> Played.entries.map { option(it.name, it.label) }
                SongFacet.ADDED -> Added.entries.map { option(it.name, it.label) }
                SongFacet.STARRED -> listOf(option(STARRED, "Any stars")) + (5 downTo 1).map { option("$it", "★".repeat(it)) }
                SongFacet.KNOWN -> Popularity.Known.entries.map { option(it.name, it.label) } + option(NONE, "No number")
                SongFacet.SPEED -> beats.map { b -> SongOption(b.key, b.said, found.count { fits(it, plays[it.id], now, except = f) && b.of(it.bpm) != null }, true) } + Speed.entries.map { option(it.name, it.label) } + option(NONE, "Not measured")
            }.filter { it.count > 0 || it.on }
        }
    }

    /** The big groups, each followed by what's in it. Where there's only one genre in a group, that stands for it. */
    private fun genreOptions(counts: Map<String, Int>, whole: Map<String, Int>, names: Map<String, String>, on: Set<String>): List<SongOption> {
        val inside = (counts.keys + on).filter { it != NONE && GenreFamily.of(it) == null }.groupBy(Genres::family)
        val groups = inside.keys + on.mapNotNull(GenreFamily::of)
        return groups.sortedWith(compareBy({ it == GenreFamily.OTHER }, { -(whole[it.key] ?: 0) }, { it.label })).flatMap { g ->
            val some = inside[g].orEmpty().sortedWith(compareBy({ -(whole[it] ?: 0) }, { it }))
            // As many as the group has in all the music, not only in what the other filters leave.
            val alone = names.keys.filter { Genres.family(it) == g }.singleOrNull()
            fun option(k: String, label: String, under: String?) = SongOption(k, label, counts[k] ?: 0, k in on || under == null && g.key in on, under)
            if (alone != null) listOf(option(alone, names.getValue(alone), null))
            else listOf(SongOption(g.key, g.label, counts[g.key] ?: 0, g.key in on)) + some.map { option(it, Genres.label(names[it] ?: it, g), g.key) }
        } + SongOption(NONE, "No genre", counts[NONE] ?: 0, NONE in on)
    }

    companion object {
        const val NONE = "-"
        /** Under [SongFacet.STARRED]: any number of stars. The other things to tick there are "1" to "5". */
        const val STARRED = "YES"
    }
}

/**
 * How a rule is written down. An app from before a filter or an order was there can't read a name it doesn't know,
 * and then none of the playlists: what came later is kept apart, where such an app passes over it.
 */
internal object SongRuleFile : KSerializer<SongRule> {
    @Serializable
    private class Written(
        val words: String = "", val picked: Map<String, Set<String>> = emptyMap(), val sort: String = SongSort.TITLE.name, val down: Boolean = false, val limit: Int? = null,
        val alsoPicked: Map<String, Set<String>> = emptyMap(), val sortNow: String? = null,
    )

    private val LATER = setOf(SongFacet.SPEED.name, SongFacet.STARRED.name, SongFacet.KNOWN.name, SongSort.BPM.name, SongSort.STARS.name, SongSort.POPULARITY.name)
    override val descriptor: SerialDescriptor get() = Written.serializer().descriptor

    override fun serialize(encoder: Encoder, value: SongRule) {
        val picked = value.picked.mapKeys { it.key.name }
        val later = value.sort.name in LATER
        encoder.encodeSerializableValue(Written.serializer(), Written(
            value.words, picked - LATER, if (later) SongSort.TITLE.name else value.sort.name, value.down, value.limit, picked.filterKeys { it in LATER }, value.sort.name.takeIf { later },
        ))
    }

    override fun deserialize(decoder: Decoder): SongRule {
        val w = decoder.decodeSerializableValue(Written.serializer())
        val picked = (w.picked + w.alsoPicked).mapNotNull { (k, v) -> SongFacet.entries.firstOrNull { it.name == k }?.let { it to v } }.toMap()
        return SongRule(w.words, picked, SongSort.entries.firstOrNull { it.name == (w.sortNow ?: w.sort) } ?: SongSort.TITLE, w.down, w.limit)
    }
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
        /** The playlist of the songs with a star. It has the same id on both devices, whichever made it. */
        const val STARRED = "starred"
        fun starred(now: Long) = Playlist(STARRED, "Starred", rule = SongRule(picked = mapOf(SongFacet.STARRED to setOf(SongRule.STARRED))), changedAt = now)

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
