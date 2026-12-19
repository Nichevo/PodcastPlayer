package app.podcastplayer.pc.player

import app.podcastplayer.core.discovery.AppleCharts
import app.podcastplayer.core.discovery.AppleGenres
import app.podcastplayer.core.discovery.DiscoverKind
import app.podcastplayer.core.discovery.DiscoverRow
import app.podcastplayer.core.discovery.GenreShare
import app.podcastplayer.core.discovery.Recommendations
import app.podcastplayer.core.discovery.SearchDecoders
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.discovery.Suggestion
import app.podcastplayer.core.discovery.Taste
import app.podcastplayer.core.feed.RemoteItem
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URLEncoder
import java.util.Locale

data class DiscoverState(
    val taste: List<GenreShare> = emptyList(),
    val rows: List<DiscoverRow> = emptyList(),
    val failed: List<String> = emptyList(),
    val loading: Boolean = false,
    val loadedAt: Long = 0,
)

@Serializable
private data class DiscoverChoicesPc(val dismissed: Set<String> = emptySet())

/**
 * The PC's Discover page, from free sources only: shows your most-listened shows recommend in
 * their feeds (podcast:podroll) and Apple's top charts for the genres you listen to most.
 * Listening time comes from the phone's listening history ([StatsData]).
 */
class Discover(private val lib: Library, private val stats: StatsData) {
    private val _state = MutableStateFlow(DiscoverState())
    val state: StateFlow<DiscoverState> = _state
    private val file = File(AppFiles.dir, "discover.json")
    private var dismissed: Set<String> = runCatching {
        SyncFiles.json.decodeFromString(DiscoverChoicesPc.serializer(), file.readText()).dismissed
    }.getOrDefault(emptySet())

    /** Loads the page if it hasn't been loaded in the last six hours (or [force]). */
    fun load(scope: CoroutineScope, force: Boolean = false) {
        val s = _state.value
        if (s.loading || (!force && s.loadedAt > System.currentTimeMillis() - 6 * 60 * 60_000L)) return
        _state.value = s.copy(loading = true)
        scope.launch(Dispatchers.IO) {
            _state.value = runCatching { build() }.getOrElse { DiscoverState(failed = listOf(it.message ?: "Discover")) }
                .copy(loading = false, loadedAt = System.currentTimeMillis())
        }
    }

    /** "Not interested": the show never comes back. */
    fun dismiss(feedUrl: String) {
        dismissed = dismissed + feedUrl
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(DiscoverChoicesPc.serializer(), DiscoverChoicesPc(dismissed))) }
        _state.value = _state.value.let { s ->
            s.copy(rows = s.rows.map { r -> r.copy(items = r.items.filter { it.show.feedUrl != feedUrl }) }.filter { it.items.isNotEmpty() })
        }
    }

    /** Apple's podcast search. */
    fun search(query: String): List<SearchResult> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return SearchDecoders.itunes(Net.text("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=30&term=$q"))
    }

    private suspend fun build(): DiscoverState = coroutineScope {
        val shows = lib.data.value.podcasts
        val listened = listenedByFeed(stats.state.value, 90)
        // The shows you spend most time with (or all, without history), at most 20 feeds read.
        val top = shows.sortedByDescending { listened[it.feedUrl] ?: 0 }.take(20)
        val gate = Semaphore(4)
        val failed = java.util.Collections.synchronizedList(mutableListOf<String>())
        val feeds = top.map { p ->
            async { gate.withPermit { runCatching { Net.feed(p.feedUrl, keep = false) }.getOrNull()?.let { p to it } } }
        }.awaitAll().filterNotNull()

        val ids = feeds.withIndex().associate { (i, f) -> f.first.feedUrl to i.toLong() }
        val taste = Taste.genres(
            feeds.associate { (p, _) -> ids.getValue(p.feedUrl) to (listened[p.feedUrl] ?: 1L) },
            feeds.associate { (p, f) -> ids.getValue(p.feedUrl) to f.categories },
        )

        val podroll = async {
            runCatching {
                val picks = feeds.flatMap { (p, f) -> f.podroll.map { it to p.title } }.take(24)
                val weight = feeds.associate { (p, _) -> p.title to (listened[p.feedUrl] ?: 0L) }
                val resolved = picks.map { (item, by) ->
                    async { gate.withPermit { runCatching { resolve(item) }.getOrNull()?.let { it to by } } }
                }.awaitAll().filterNotNull()
                Recommendations.podroll(resolved) { weight[it] ?: 0 }
            }.onFailure { failed += "recommendations in feeds" }.getOrDefault(emptyList())
        }
        val genres = taste.filter { AppleGenres.idOf(it.genre) != null }.take(4)
        val charts = genres.map { g ->
            async { runCatching { chart(g.genre, AppleGenres.idOf(g.genre)!!) }.onFailure { failed += "Apple charts" }.getOrNull() }
        }
        val overall = async { runCatching { chart(null, 26) }.getOrNull() }

        val rows = buildList {
            add(DiscoverRow(DiscoverKind.PODROLL, "Recommended by your favourite shows", podroll.await()))
            charts.awaitAll().filterNotNull().forEach(::add)
            overall.await()?.let(::add)
        }
        DiscoverState(
            taste = taste,
            rows = Recommendations.tidy(rows, shows.map { it.feedUrl }, dismissed, perRow = 24),
            failed = failed.distinct(),
        )
    }

    private fun resolve(item: RemoteItem): SearchResult? {
        val url = item.feedUrl ?: return null
        val p = Net.feed(url, keep = false)
        return SearchResult(p.title, p.author, url, p.imageUrl)
    }

    private fun chart(genre: String?, id: Int): DiscoverRow? {
        val country = Locale.getDefault().country.lowercase().ifBlank { "us" }
        var entries = AppleCharts.decode(Net.text(AppleCharts.url(country, id)))
        if (entries.isEmpty() && country != "us") entries = AppleCharts.decode(Net.text(AppleCharts.url("us", id)))
        if (entries.isEmpty()) return null
        val rank = entries.withIndex().associate { (i, e) -> e.appleId to i + 1 }
        val found = SearchDecoders.itunesWithIds(Net.text(AppleCharts.lookupUrl(entries.map { it.appleId })))
        val label = genre ?: "all podcasts"
        val items = found.mapNotNull { (appleId, r) -> rank[appleId]?.let { it to r } }
            .sortedBy { it.first }
            .map { (n, r) -> Suggestion(r, "#$n in $label") }
        return DiscoverRow(DiscoverKind.CHART, if (genre == null) "Top podcasts" else "Top in $genre", items)
    }
}

/** Time listened per show (by feed address) over the last [days], from the phone's history. */
fun listenedByFeed(s: StatsState, days: Int): Map<String, Long> {
    val st = s.stats ?: return emptyMap()
    val feedById = s.infos.values.filter { it.podcastId != null && it.feedUrl.isNotBlank() }.associate { it.podcastId!! to it.feedUrl }
    return st.lastDays(days).podcasts.mapNotNull { p -> p.podcastId?.let(feedById::get)?.let { it to p.listenedMs } }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
}
