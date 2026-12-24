package app.podcastplayer.core.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SearchResult(
    val title: String,
    val author: String?,
    val feedUrl: String,
    val imageUrl: String?,
)

/** Decoders for the two free search APIs: Apple's iTunes Search and Podcast Index. */
object SearchDecoders {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Serializable private data class ItunesResponse(val results: List<ItunesItem> = emptyList())
    @Serializable private data class ItunesItem(
        val collectionId: Long? = null,
        val collectionName: String? = null,
        val artistName: String? = null,
        val feedUrl: String? = null,
        val artworkUrl600: String? = null,
        val artworkUrl100: String? = null,
    )

    @Serializable private data class PiResponse(val feeds: List<PiFeed> = emptyList())
    @Serializable private data class PiSingle(val feed: PiFeed? = null)
    @Serializable private data class PiFeed(
        val title: String? = null,
        val author: String? = null,
        val url: String? = null,
        val image: String? = null,
        val artwork: String? = null,
        @SerialName("dead") val dead: Int = 0,
    )

    fun itunes(body: String): List<SearchResult> =
        json.decodeFromString<ItunesResponse>(body).results.mapNotNull { i ->
            val url = i.feedUrl ?: return@mapNotNull null
            SearchResult(i.collectionName ?: url, i.artistName, url, i.artworkUrl600 ?: i.artworkUrl100)
        }.distinctBy { it.feedUrl } // one feed can be listed twice, and lists are keyed by it

    /** Apple results paired with Apple's id for each show. */
    fun itunesWithIds(body: String): List<Pair<Long, SearchResult>> =
        json.decodeFromString<ItunesResponse>(body).results.mapNotNull { i ->
            val url = i.feedUrl ?: return@mapNotNull null
            val id = i.collectionId ?: return@mapNotNull null
            id to SearchResult(i.collectionName ?: url, i.artistName, url, i.artworkUrl600 ?: i.artworkUrl100)
        }

    fun podcastIndex(body: String): List<SearchResult> =
        json.decodeFromString<PiResponse>(body).feeds.filter { it.dead == 0 }.mapNotNull { f ->
            val url = f.url ?: return@mapNotNull null
            SearchResult(f.title ?: url, f.author, url, f.artwork?.ifEmpty { null } ?: f.image?.ifEmpty { null })
        }.distinctBy { it.feedUrl }

    /** Podcast Index's single-show answer (podcasts/byguid, podcasts/byfeedurl). */
    fun podcastIndexOne(body: String): SearchResult? =
        json.decodeFromString<PiSingle>(body).feed?.takeIf { it.dead == 0 }?.let { f ->
            val url = f.url ?: return null
            SearchResult(f.title ?: url, f.author, url, f.artwork?.ifEmpty { null } ?: f.image?.ifEmpty { null })
        }
}
