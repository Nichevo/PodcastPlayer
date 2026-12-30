package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesFound
import app.podcastplayer.core.books.SeriesWatch
import app.podcastplayer.core.books.ShopBook
import app.podcastplayer.core.books.ShopTitle
import app.podcastplayer.core.books.WatchRow
import app.podcastplayer.core.books.WatchedSeries
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** Something to tell about a series you're waiting for. */
data class WatchNews(val series: String, val text: String)

/** Looks once a day in Audible's public catalogue for the next book of the series you're waiting for. */
class SeriesWatcher(private val file: File = File(AppFiles.dir, "series-watch.json"), private val shop: ShopCatalogue = ShopCatalogue()) {
    @Serializable
    private data class Kept(val found: Map<String, SeriesFound> = emptyMap(), /** What was told about each series: see [SeriesWatch.news]. */ val told: Map<String, Map<String, String>> = emptyMap())

    private var kept = runCatching { SyncFiles.json.decodeFromString(Kept.serializer(), file.readText()) }.getOrDefault(Kept())
    private val _found = MutableStateFlow(kept.found)
    val found: StateFlow<Map<String, SeriesFound>> = _found

    /** For a notification. */
    val news = MutableSharedFlow<WatchNews>(extraBufferCapacity = 50, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Synchronized
    private fun keep(next: Kept) {
        if (next == kept) return
        AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Kept.serializer(), next))
        kept = next
        _found.value = next.found
    }

    /** Looks up the ones that weren't looked up in the last day. False if the catalogue couldn't be reached. */
    fun refresh(watched: List<WatchedSeries>, books: List<LibraryBook>, today: String, now: Long = System.currentTimeMillis()): Boolean {
        val keys = watched.map { it.key }.toSet()
        // One you stop waiting for is forgotten, so it starts anew if you change your mind.
        keep(kept.copy(found = kept.found.filterKeys { it in keys }, told = kept.told.filterKeys { it in keys }))
        var well = true
        for (w in watched) {
            if (now - (kept.found[w.key]?.at ?: 0) < DAY) continue
            val f = runCatching { look(w, books, today, now) }.getOrNull()
            if (f == null) well = false else keep(kept.copy(found = kept.found + (w.key to f)))
        }
        return well
    }

    /** Tells what's new in [rows], each thing once. */
    fun tell(rows: List<WatchRow>, today: String) {
        for (r in rows) {
            if (!r.asked) continue
            val (texts, told) = SeriesWatch.news(r, kept.told[r.series.key], today)
            keep(kept.copy(told = kept.told + (r.series.key to told)))
            texts.forEach { news.tryEmit(WatchNews(r.series.title, it)) }
        }
    }

    private fun look(w: WatchedSeries, books: List<LibraryBook>, today: String, now: Long): SeriesFound {
        val mine = books.filter { b -> b.series?.let(BookText::series) == w.key }
        val old = kept.found[w.key]
        val ref = (w.id ?: old?.id)?.let { SeriesFinder.Ref(it, old?.title?.ifEmpty { null } ?: w.title) } ?: find(w, mine)
        val all = ref?.let { shop.members(it.id) }.orEmpty()
        val titles = mine.map { BookText.sortKey(it.title) }.toSet()
        // The language your own books are in; the catalogue has the translations too.
        val language = all.filter { BookText.sortKey(it.title) in titles }.ifEmpty { null }?.groupingBy { it.language }?.eachCount()?.maxByOrNull { it.value }?.key ?: "english"
        val by = w.author.ifBlank { all.groupingBy { it.author }.eachCount().maxByOrNull { it.value }?.key.orEmpty() }
        val newest = if (by.isBlank()) emptyList() else shop.by(by, 0).filterNotNull()
        // A new book can be in the author's list before it's in the series' own.
        val late = newest.filter { b -> ref != null && b.inSeries?.substringBeforeLast(", book ") == ref.title && all.none { it.asin == b.asin } }
            .map { it.copy(part = it.inSeries!!.substringAfterLast(", book ", "").ifEmpty { null }) }
        val list = Series.tidy(all + late, language, mine.flatMap { it.audio }.mapNotNull { it.asin }.toSet()).ifEmpty { old?.books.orEmpty() }
        val inSeries = list.map { BookText.sortKey(it.title) }.toSet()
        val also = Series.tidy(newest.map { it.copy(part = null) }, language).filter { it.releasedOn > today && BookText.sortKey(it.title) !in inSeries && it.asin !in late.map(ShopBook::asin) }
        return SeriesFound(ref?.id, ref?.title.orEmpty(), list, also, now)
    }

    /** Which series of the catalogue [w] is: asked by your own books of it, then by its name. */
    private fun find(w: WatchedSeries, mine: List<LibraryBook>): SeriesFinder.Ref? {
        fun best(l: List<SeriesFinder.Ref>) = l.filter { SeriesWatch.fits(w.title, it.title) > 0 }.maxByOrNull { SeriesWatch.fits(w.title, it.title) * 2 + if (it.part != null) 1 else 0 }
        var other: SeriesFinder.Ref? = null
        for (b in mine.sortedBy { it.audio.isEmpty() }.take(4)) {
            val asin = b.audio.firstNotNullOfOrNull { it.asin }
            val p = (if (asin != null) shop.products(listOf(asin), "series,product_attrs").firstOrNull() else shop.named(ShopTitle.of(b.title).title, b.author)) ?: continue
            val refs = shop.series(p)
            best(refs)?.let { return it }
            // Under another name, but with your book in the same place.
            if (other == null) other = refs.firstOrNull { it.part != null && it.part == b.seriesPart }
        }
        if (other != null) return other
        return best(shop.search("${w.title} ${w.author}".trim()).filter { w.author.isBlank() || BookText.surname(shop.author(it)) == BookText.surname(w.author) }.flatMap(shop::series))
    }

    /** Series that fit what's typed, a name or an author. */
    fun search(words: String): List<WatchedSeries> = shop.search(words).flatMap { p -> shop.series(p).filter { it.part != null }.map { it to shop.author(p) } }
        .groupBy { it.first.id }.values.sortedWith(compareByDescending<List<Pair<SeriesFinder.Ref, String>>> { l -> SeriesWatch.fits(words, l[0].first.title) }.thenByDescending { it.size })
        .map { l -> WatchedSeries(l[0].first.title, l[0].second, id = l[0].first.id) }.distinctBy { it.key }.take(6)

    private companion object { const val DAY = 20 * 3_600_000L }
}
