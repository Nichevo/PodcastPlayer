package app.podcastplayer.core.feed

import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.Rfc822Date
import app.podcastplayer.core.xml.XmlElement
import app.podcastplayer.core.xml.XmlParser

/**
 * Parses RSS 2.0 podcast feeds, including the iTunes, content, Podlove Simple
 * Chapters and Podcasting 2.0 namespaces. Namespace prefixes are matched by
 * their usual spelling, plus a lookup of the declared prefix for the
 * Podcasting 2.0 namespace, since some hosts use a different prefix.
 */
object RssParser {

    private const val PODCAST_NS = "https://podcastindex.org/namespace/1.0"
    private const val ITUNES_NS = "http://www.itunes.com/dtds/podcast-1.0.dtd"

    fun parse(feedUrl: String, xml: String): ParsedPodcast {
        // Items are parsed as each one closes and then dropped, so a feed with thousands of
        // episodes never sits in memory as one big tree.
        val episodes = ArrayList<ParsedEpisode>()
        var itemNs: Prefixes? = null
        val rss = XmlParser.parse(xml) { element, parentName, rootAttributes ->
            if (element.name != "item" || parentName.substringAfter(':') != "channel") return@parse false
            val prefixes = itemNs ?: prefixesOf(rootAttributes).also { itemNs = it }
            parseItem(element, prefixes)?.let(episodes::add)
            true
        }
        val channel = rss.childLocal("channel") ?: if (rss.localName == "channel") rss else
            throw FeedException("Not an RSS feed: root element <${rss.name}>")

        val ns = prefixesOf(rss.attributes)

        val image = channel.child("${ns.itunes}:image")?.attr("href")?.trim()
            ?: channel.child("image")?.childText("url")

        val categories = channel.childrenNamed("${ns.itunes}:category").flatMap { cat ->
            listOfNotNull(cat.attr("text")) + cat.childrenNamed("${ns.itunes}:category").mapNotNull { it.attr("text") }
        }.distinct()

        val podroll = channel.childrenNamed("${ns.podcast}:podroll").flatMap { it.childrenNamed("${ns.podcast}:remoteItem") }
            .filter { (it.attr("medium") ?: "podcast") == "podcast" }
            .mapNotNull { r ->
                val guid = r.attr("feedGuid")?.trim()?.ifEmpty { null }
                val url = r.attr("feedUrl")?.trim()?.takeIf { it.startsWith("http") }
                if (guid == null && url == null) null else RemoteItem(guid, url, r.attr("title")?.trim()?.ifEmpty { null } ?: r.text.trim().ifEmpty { null })
            }.distinct()

        return ParsedPodcast(
            feedUrl = feedUrl,
            title = channel.childText("title") ?: feedUrl,
            author = channel.childText("${ns.itunes}:author") ?: channel.childText("author")
                ?: channel.childText("managingEditor"),
            description = channel.childText("${ns.itunes}:summary") ?: channel.childText("description"),
            link = channel.childText("link"),
            imageUrl = image,
            language = channel.childText("language"),
            categories = categories,
            podcastGuid = channel.childText("${ns.podcast}:guid"),
            newFeedUrl = channel.childText("${ns.itunes}:new-feed-url"),
            podroll = podroll,
            episodes = episodes,
        )
    }

    private data class Prefixes(val podcast: String, val itunes: String)

    private fun prefixesOf(rootAttributes: Map<String, String>) = Prefixes(
        podcast = prefixFor(rootAttributes, PODCAST_NS) ?: "podcast",
        itunes = prefixFor(rootAttributes, ITUNES_NS) ?: "itunes",
    )

    private fun prefixFor(rootAttributes: Map<String, String>, namespace: String): String? =
        rootAttributes.entries.firstOrNull { (k, v) ->
            k.startsWith("xmlns:") && v.trimEnd('/') == namespace.trimEnd('/')
        }?.key?.removePrefix("xmlns:")

    private val mediaExtensions = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "wav", "flac", "mp4", "m4v", "mov", "webm")

    /** Audio or video, by what the feed says it is or by the file's name. */
    private fun playable(media: XmlElement): Boolean {
        val type = media.attr("type")?.trim()?.lowercase().orEmpty()
        return type.startsWith("audio") || type.startsWith("video") || media.attr("medium")?.lowercase() in setOf("audio", "video") ||
            media.attr("url")?.substringBefore('?')?.substringAfterLast('.')?.trim()?.lowercase() in mediaExtensions
    }

    private fun picture(media: XmlElement): Boolean = media.attr("type")?.trim()?.startsWith("image", ignoreCase = true) == true

    private fun parseItem(item: XmlElement, ns: Prefixes): ParsedEpisode? {
        // Blogs with a podcast in them also attach pictures, sometimes before the audio.
        val enclosures = item.childrenNamed("enclosure").filter { !it.attr("url").isNullOrBlank() }
        val enclosure = enclosures.firstOrNull(::playable) ?: enclosures.firstOrNull { !picture(it) }
        val audioUrl = enclosure?.attr("url")?.trim()
            ?: item.childrenNamed("media:content").firstOrNull { !it.attr("url").isNullOrBlank() && playable(it) }?.attr("url")?.trim()
            ?: return null

        val guid = item.childText("guid") ?: audioUrl
        val title = item.childText("title") ?: item.childText("${ns.itunes}:title") ?: "Untitled episode"
        val notes = item.childText("content:encoded")
            ?: item.childText("description")
            ?: item.childText("${ns.itunes}:summary")

        val transcripts = item.childrenNamed("${ns.podcast}:transcript").mapNotNull { t ->
            val url = t.attr("url") ?: return@mapNotNull null
            TranscriptLink(url = url, type = t.attr("type") ?: "", language = t.attr("language"), rel = t.attr("rel"))
        }

        val inlineChapters = item.child("psc:chapters")?.childrenNamed("psc:chapter")?.mapNotNull { c ->
            val start = c.attr("start")?.let { Durations.parseToSeconds(it) } ?: return@mapNotNull null
            Chapter(
                startSeconds = start,
                title = c.attr("title") ?: "",
                imageUrl = c.attr("image"),
                url = c.attr("href"),
            )
        }.orEmpty()

        val persons = item.childrenNamed("${ns.podcast}:person").map { p ->
            Person(name = p.text.trim(), role = p.attr("role"), href = p.attr("href"), imageUrl = p.attr("img"))
        }.filter { it.name.isNotEmpty() }

        return ParsedEpisode(
            guid = guid,
            title = title,
            audioUrl = audioUrl,
            mimeType = enclosure?.attr("type"),
            sizeBytes = enclosure?.attr("length")?.trim()?.toLongOrNull()?.takeIf { it > 0 },
            publishedAtMillis = item.childText("pubDate")?.let { Rfc822Date.parseMillis(it) },
            durationSeconds = item.childText("${ns.itunes}:duration")
                ?.let { Durations.parseToSeconds(it) }?.toLong()?.takeIf { it > 0 },
            showNotesHtml = notes,
            link = item.childText("link"),
            imageUrl = item.child("${ns.itunes}:image")?.attr("href"),
            season = item.childText("${ns.itunes}:season")?.toIntOrNull()
                ?: item.childText("${ns.podcast}:season")?.toIntOrNull(),
            episodeNumber = item.childText("${ns.itunes}:episode")?.toIntOrNull()
                ?: item.childText("${ns.podcast}:episode")?.toDoubleOrNull()?.toInt(),
            episodeType = item.childText("${ns.itunes}:episodeType"),
            explicit = item.childText("${ns.itunes}:explicit")?.lowercase() in setOf("yes", "true", "explicit"),
            transcripts = transcripts,
            chaptersUrl = item.child("${ns.podcast}:chapters")?.attr("url"),
            inlineChapters = inlineChapters,
            persons = persons,
        )
    }
}

class FeedException(message: String) : Exception(message)
