package app.podcastplayer.core.feed

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Parser for the Podcasting 2.0 JSON chapters format. */
object ChaptersJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    private data class Doc(val chapters: List<Item> = emptyList())

    @Serializable
    private data class Item(
        val startTime: Double = 0.0,
        val title: String? = null,
        @SerialName("img") val image: String? = null,
        val url: String? = null,
        val toc: Boolean = true,
    )

    fun parse(text: String): List<Chapter> =
        json.decodeFromString<Doc>(text).chapters
            .map { Chapter(it.startTime, it.title ?: "", it.image, it.url, it.toc) }
            .sortedBy { it.startSeconds }
}
