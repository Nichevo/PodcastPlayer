package app.podcastplayer.data

import app.podcastplayer.core.discovery.AppleCharts
import app.podcastplayer.core.discovery.AppleGenres
import app.podcastplayer.core.discovery.DiscoverKind
import app.podcastplayer.core.discovery.DiscoverRow
import app.podcastplayer.core.discovery.GenreShare
import app.podcastplayer.core.discovery.GuestSearch
import app.podcastplayer.core.discovery.PodcastIndexAuth
import app.podcastplayer.core.discovery.Recommendations
import app.podcastplayer.core.discovery.SearchDecoders
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.discovery.ShowInterest
import app.podcastplayer.core.discovery.Suggestion
import app.podcastplayer.core.discovery.Taste
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.feed.RemoteItem
import app.podcastplayer.core.feed.RssParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.Locale

/**
 * Builds the Discover page from free sources only: shows that your most-listened shows recommend
 * in their feeds (podcast:podroll), Apple's free top charts for the genres you spend most time on,
 * and podcasts hosted by guests of episodes you heard.
 */
class Discovery(private val repo: Repository) {

    data class Page(
        val taste: List<GenreShare>,
        val rows: List<DiscoverRow>,
        /** Sources that couldn't be reached. */
        val failed: List<String>,
    )

    suspend fun load(
        interest: Map<Long, ShowInterest>,
        shows: List<PodcastEntity>,
        /** Episodes heard, most telling first (starred, clipped, finished…). */
        heardEpisodeIds: List<Long>,
    ): Page = coroutineScope {
        val meta = repo.discover.meta.value
        val listened = interest.mapValues { it.value.recentListenedMs }
        val taste = Taste.genres(listened, meta.mapValues { it.value.categories })
        val failed = java.util.Collections.synchronizedList(mutableListOf<String>())

        val podroll = async {
            runCatching { podroll(shows, listened, meta.mapValues { it.value.podroll }) }
                .onFailure { failed += "recommendations in feeds" }.getOrDefault(emptyList())
        }
        val charts = taste.filter { AppleGenres.idOf(it.genre) != null }.take(3).map { g ->
            async {
                runCatching { chart(g.genre) }.onFailure { failed += "Apple charts" }.getOrNull()
            }
        }
        val guests = async {
            runCatching { guestShows(heardEpisodeIds) }.onFailure { failed += "guest search" }.getOrDefault(emptyList())
        }

        val rows = buildList {
            add(DiscoverRow(DiscoverKind.PODROLL, "Recommended by your favourite shows", podroll.await()))
            charts.awaitAll().filterNotNull().forEach(::add)
            add(DiscoverRow(DiscoverKind.GUEST, "Guests you heard host these", guests.await()))
        }
        Page(
            taste = taste,
            rows = Recommendations.tidy(rows, shows.map { it.feedUrl }, repo.discover.choices.value.dismissed),
            failed = failed.distinct(),
        )
    }

    /** The show's feed, for the preview on Discover. */
    suspend fun preview(feedUrl: String): ParsedPodcast = withContext(Dispatchers.IO) {
        RssParser.parse(feedUrl, Http.getFeed(feedUrl)!!.text)
    }

    private suspend fun podroll(
        shows: List<PodcastEntity>,
        listened: Map<Long, Long>,
        podrolls: Map<Long, List<RemoteItem>>,
    ): List<Suggestion> = coroutineScope {
        val byId = shows.associateBy { it.id }
        // Recommendations from the shows you spend most time with; at most 24 looked up.
        val picks = podrolls.filterKeys { it in byId }.entries
            .sortedByDescending { listened[it.key] ?: 0 }
            .flatMap { (id, items) -> items.map { it to byId.getValue(id).title } }
            .take(24)
        val weight = shows.associate { it.title to (listened[it.id] ?: 0) }
        val gate = Semaphore(4)
        val resolved = picks.map { (item, by) ->
            async { gate.withPermit { runCatching { resolve(item) }.getOrNull()?.let { it to by } } }
        }.awaitAll().filterNotNull()
        Recommendations.podroll(resolved) { weight[it] ?: 0 }
    }

    /** A podroll entry as a show: from its feed when it names one, otherwise by guid through Podcast Index. */
    private suspend fun resolve(item: RemoteItem): SearchResult? {
        item.feedUrl?.let { url ->
            val p = RssParser.parse(url, Http.getFeed(url)!!.text)
            return SearchResult(p.title, p.author, url, p.imageUrl)
        }
        val guid = item.feedGuid ?: return null
        val s = repo.settings.current()
        if (s.podcastIndexKey.isBlank() || s.podcastIndexSecret.isBlank()) return null
        val headers = PodcastIndexAuth.headers(s.podcastIndexKey, s.podcastIndexSecret, System.currentTimeMillis() / 1000, Http.userAgent)
        val body = Http.getText("https://api.podcastindex.org/api/1.0/podcasts/byguid?guid=${URLEncoder.encode(guid, "UTF-8")}", headers)
        return SearchDecoders.podcastIndexOne(body)
    }

    private suspend fun chart(genre: String): DiscoverRow? {
        val id = AppleGenres.idOf(genre) ?: return null
        val country = Locale.getDefault().country.lowercase().ifBlank { "us" }
        var entries = AppleCharts.decode(Http.getText(AppleCharts.url(country, id)))
        if (entries.isEmpty() && country != "us") entries = AppleCharts.decode(Http.getText(AppleCharts.url("us", id)))
        if (entries.isEmpty()) return null
        val rank = entries.withIndex().associate { (i, e) -> e.appleId to i + 1 }
        // The chart has no feed addresses; one lookup fills them in.
        val body = Http.getText(AppleCharts.lookupUrl(entries.map { it.appleId }))
        val found = SearchDecoders.itunesWithIds(body)
        val items = found.mapNotNull { (appleId, r) -> rank[appleId]?.let { it to r } }
            .sortedBy { it.first }
            .map { (n, r) -> Suggestion(r, "#$n in $genre") }
        return DiscoverRow(DiscoverKind.CHART, "Top in $genre", items)
    }

    /** Podcasts hosted by people who were guests on episodes you heard. */
    private suspend fun guestShows(heardEpisodeIds: List<Long>): List<Suggestion> = coroutineScope {
        val eps = withContext(Dispatchers.IO) { heardEpisodeIds.take(400).chunked(500).flatMap { repo.db.episodes().getAll(it) } }
        val podcastTitles = withContext(Dispatchers.IO) { repo.db.podcasts().all().associate { it.id to it.title } }
        val order = heardEpisodeIds.withIndex().associate { it.value to it.index }
        // Each guest once, most telling episode first.
        val guests = eps.sortedBy { order[it.id] ?: Int.MAX_VALUE }
            // Only people tagged as guests: podcast:person's role defaults to host.
            .flatMap { e -> repo.persons(e).filter { it.role?.lowercase() == "guest" }.map { it.name to e.podcastId } }
            .distinctBy { GuestSearch.normalize(it.first) }
            .take(8)
        val gate = Semaphore(3)
        guests.map { (name, podcastId) ->
            async {
                gate.withPermit {
                    runCatching {
                        val q = URLEncoder.encode(name, "UTF-8")
                        val found = SearchDecoders.itunes(Http.getText("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=10&term=$q"))
                        val n = GuestSearch.normalize(name)
                        found.filter { r -> GuestSearch.normalize(r.author.orEmpty()).contains(n) || GuestSearch.normalize(r.title).contains(n) }
                            .take(2)
                            .map { Suggestion(it, "$name was on ${podcastTitles[podcastId] ?: "a show you heard"}") }
                    }.getOrDefault(emptyList())
                }
            }
        }.awaitAll().flatten()
    }
}
