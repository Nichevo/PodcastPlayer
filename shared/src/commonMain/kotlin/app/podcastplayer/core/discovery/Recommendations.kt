package app.podcastplayer.core.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Apple's podcast genres (the names feeds use in itunes:category) and their chart ids. */
object AppleGenres {
    val ids: Map<String, Int> = mapOf(
        "arts" to 1301,
        "business" to 1321,
        "comedy" to 1303,
        "education" to 1304,
        "fiction" to 1483,
        "government" to 1511,
        "health & fitness" to 1512,
        "history" to 1487,
        "kids & family" to 1305,
        "leisure" to 1502,
        "music" to 1310,
        "news" to 1489,
        "religion & spirituality" to 1314,
        "science" to 1533,
        "society & culture" to 1324,
        "sports" to 1545,
        "technology" to 1318,
        "true crime" to 1488,
        "tv & film" to 1309,
    )

    fun idOf(genre: String): Int? = ids[genre.trim().lowercase().replace(" and ", " & ")]
}

/** One entry of an Apple top-podcasts chart. */
data class ChartEntry(val appleId: Long, val title: String, val author: String?, val imageUrl: String?)

object AppleCharts {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The free chart feed: itunes.apple.com/{country}/rss/toppodcasts/limit=N/genre=ID/json */
    fun url(country: String, genreId: Int, limit: Int = 40) =
        "https://itunes.apple.com/${country.lowercase()}/rss/toppodcasts/limit=$limit/genre=$genreId/json"

    /** Lookup for several shows at once; the results carry feed URLs ([SearchDecoders.itunes] reads them). */
    fun lookupUrl(ids: List<Long>) = "https://itunes.apple.com/lookup?entity=podcast&id=${ids.joinToString(",")}"

    fun decode(body: String): List<ChartEntry> {
        val feed = json.parseToJsonElement(body).jsonObject["feed"]?.jsonObject ?: return emptyList()
        // One entry comes as an object, several as an array.
        val entries = when (val e = feed["entry"]) {
            is JsonArray -> e.toList()
            is JsonObject -> listOf(e)
            else -> emptyList()
        }
        return entries.mapNotNull { runCatching { entry(it.jsonObject) }.getOrNull() }
    }

    private fun label(e: JsonElement?): String? = (e as? JsonObject)?.get("label")?.jsonPrimitive?.content

    private fun entry(o: JsonObject): ChartEntry? {
        val id = o["id"]?.jsonObject?.get("attributes")?.jsonObject?.get("im:id")?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        val images = o["im:image"]?.let { runCatching { it.jsonArray }.getOrNull() }
        return ChartEntry(
            appleId = id,
            title = label(o["im:name"]) ?: return null,
            author = label(o["im:artist"]),
            imageUrl = images?.lastOrNull()?.let(::label),
        )
    }
}

/** A show suggested on Discover, with the reason it is there. */
data class Suggestion(val show: SearchResult, val reason: String)

enum class DiscoverKind { PODROLL, CHART, GUEST }

data class DiscoverRow(val kind: DiscoverKind, val title: String, val items: List<Suggestion>)

object Recommendations {
    /** Feed addresses compared loosely: scheme, "www.", case and a trailing slash don't matter. */
    fun feedKey(url: String): String =
        url.trim().lowercase().substringAfter("://").removePrefix("www.").trimEnd('/')

    /**
     * Drops shows already subscribed or turned down, and shows that an earlier row already
     * offers, so each show appears once on the page. Empty rows are dropped.
     */
    fun tidy(rows: List<DiscoverRow>, subscribed: Collection<String>, dismissed: Collection<String>, perRow: Int = 15): List<DiscoverRow> {
        val seen = HashSet<String>()
        subscribed.mapTo(seen, ::feedKey)
        dismissed.mapTo(seen, ::feedKey)
        val titles = HashSet<String>()
        return rows.mapNotNull { row ->
            // One at a time: a show that doesn't fit in this row can still be in a later one.
            val items = row.items.asSequence().filter { s ->
                val key = feedKey(s.show.feedUrl)
                key.isNotEmpty() && seen.add(key) && titles.add(s.show.title.lowercase())
            }.take(perRow).toList()
            if (items.isEmpty()) null else row.copy(items = items)
        }
    }

    /**
     * Merges podroll picks: a show recommended by several of your shows comes first, then by how
     * much you listen to the shows recommending it.
     */
    fun podroll(picks: List<Pair<SearchResult, String>>, weight: (String) -> Long): List<Suggestion> =
        picks.groupBy { feedKey(it.first.feedUrl) }.values
            .map { group -> group.first().first to group.map { it.second }.distinct() }
            .sortedWith(compareByDescending<Pair<SearchResult, List<String>>> { it.second.size }.thenByDescending { p -> p.second.sumOf(weight) })
            .map { (show, by) ->
                val first = by.maxBy(weight)
                Suggestion(show, if (by.size > 1) "Picked by $first + ${by.size - 1}" else "Picked by $first")
            }
}
