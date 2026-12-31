package app.podcastplayer.core.music

/**
 * A song's id comes from its tags, so one whose tags were put right gets another. What's known about it goes along,
 * on both devices: these take [to], from the old id to the new one.
 */
object SongMoves {
    /** What was known, with the ones that moved now. A song that moved twice goes straight to its last id. */
    fun add(known: Map<String, String>, now: Map<String, String>): Map<String, String> =
        (known.mapValues { (_, id) -> now[id] ?: id } + now).filter { (from, id) -> from != id }

    fun plays(plays: Map<String, SongPlays>, to: Map<String, String>): Map<String, SongPlays> =
        if (plays.keys.none { it in to }) plays else plays.entries.groupBy({ to[it.key] ?: it.key }, { it.value }).mapValues { (_, l) -> SongPlays(l.sumOf { it.count }, l.maxOf { it.lastAt }) }

    fun days(days: List<MusicDay>, to: Map<String, String>): List<MusicDay> =
        if (days.none { it.id in to }) days else days.map { d -> to[d.id]?.let { d.copy(id = it) } ?: d }.groupBy { it.day to it.id }.values
            .map { l -> l.reduce { a, b -> a.copy(ms = a.ms + b.ms, plays = a.plays + b.plays, betweenMs = a.betweenMs + b.betweenMs) } }

    /** Playlists keep the time they were changed at: nobody changed them. */
    fun shared(s: SharedMusic, to: Map<String, String>): SharedMusic = SharedMusic(
        s.playlists.map { p -> if (p.songs.none { it in to }) p else p.copy(songs = list(p.songs, to)) }, s.gone,
        newest(s.wishes) { k -> to[k.removePrefix(SONG)]?.takeIf { k.startsWith(SONG) }?.let(MusicFiles::songKey) ?: k }, newest(s.never) { to[it] ?: it }, newest(s.stars) { to[it] ?: it },
        if (s.mixes.keys.none { it in to }) s.mixes else s.mixes.entries.groupBy({ to[it.key] ?: it.key }, { it.value }).mapValues { (_, l) -> l.maxBy { it.at } },
        newest(s.parts) { k -> to[k.removePrefix(SONG)]?.takeIf { k.startsWith(SONG) }?.let(MusicFiles::songKey) ?: k },
        s.wants,
    )

    private fun newest(all: Map<String, app.podcastplayer.core.books.BookWish>, name: (String) -> String) =
        if (all.keys.all { name(it) == it }) all else all.entries.groupBy({ name(it.key) }, { it.value }).mapValues { (_, l) -> l.maxBy { it.at } }

    fun gap(g: GapState, to: Map<String, String>): GapState = g.copy(
        heard = g.heard.mapTo(LinkedHashSet()) { to[it] ?: it }, next = g.next?.let { to[it] ?: it },
        drawn = g.drawn.mapValues { list(it.value, to) }, byHand = g.byHand.mapValues { list(it.value, to) },
    )

    fun queue(q: SongQueue, to: Map<String, String>): SongQueue =
        if (q.ids.none { it in to }) q else list(q.ids, to).let { ids -> q.copy(ids = ids, unshuffled = q.unshuffled?.let { list(it, to) }, index = ids.indexOf(to[q.current] ?: q.current).coerceAtLeast(0)) }

    private fun list(ids: List<String>, to: Map<String, String>) = ids.map { to[it] ?: it }.distinct()

    private const val SONG = "song:"
}
