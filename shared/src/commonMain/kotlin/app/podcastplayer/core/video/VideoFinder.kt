package app.podcastplayer.core.video

import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.util.Rfc822Date
import app.podcastplayer.core.xml.XmlParser
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Where an episode's video comes from. */
@Serializable
data class VideoSource(
    /** [KIND_FILE] (a video file in the feed) or [KIND_YOUTUBE]. */
    val kind: String,
    /** The file's address, or the YouTube watch page. */
    val url: String,
    val youtubeId: String? = null,
    val title: String? = null,
    /** How it was found: "feed", "notes" or "channel". */
    val foundBy: String,
) {
    companion object {
        const val KIND_FILE = "file"
        const val KIND_YOUTUBE = "youtube"
        fun youtube(id: String, title: String?, foundBy: String) =
            VideoSource(KIND_YOUTUBE, "https://www.youtube.com/watch?v=$id", id, title, foundBy)
    }
}

/** One result of a YouTube search. */
data class SearchResult(val id: String, val title: String, val durationMs: Long?, val channel: String? = null)

/** One entry of a YouTube channel's feed (youtube.com/feeds/videos.xml?channel_id=...). */
data class ChannelVideo(val id: String, val title: String, val publishedAt: Long)

/**
 * Finds the video version of an episode, cheapest first: a video file in the feed itself, then a
 * YouTube link in the show notes, then the show's YouTube channel feed (the 15 newest uploads),
 * matched by title and date.
 */
object VideoFinder {
    private val youtubeId = Regex("""(?:youtube\.com/(?:watch\?(?:[^"'\s<>]*&)?v=|embed/|shorts/|live/)|youtu\.be/)([A-Za-z0-9_-]{11})""")
    private val channelId = Regex("""youtube\.com/channel/(UC[A-Za-z0-9_-]{22})""")
    private val handle = Regex("""youtube\.com/(@[A-Za-z0-9._-]{3,30})""")

    /** A video file the feed carries for this episode. */
    fun fromFeed(e: ParsedEpisode): VideoSource? =
        e.audioUrl.takeIf { e.mimeType?.startsWith("video/") == true || it.substringBefore('?').lowercase().endsWith(".mp4") && e.mimeType == null }
            ?.let { VideoSource(VideoSource.KIND_FILE, it, title = e.title, foundBy = "feed") }

    /** YouTube video ids linked in some text (show notes), in order, without repeats. */
    fun youtubeIds(text: String?): List<String> =
        if (text.isNullOrBlank()) emptyList() else youtubeId.findAll(text).map { it.groupValues[1] }.distinct().toList()

    /**
     * A YouTube link in the episode's own notes, when it is the episode's video and not a clip
     * the hosts mention: only when the notes link a single video.
     */
    fun fromNotes(e: ParsedEpisode): VideoSource? =
        youtubeIds(e.showNotesHtml).singleOrNull()?.let { VideoSource.youtube(it, e.title, "notes") }

    /** A YouTube channel id (UC...) in any of the texts: show description, links, episode notes. */
    fun channelIds(vararg texts: String?): List<String> =
        texts.filterNotNull().flatMap { t -> channelId.findAll(t).map { it.groupValues[1] } }.distinct()

    /** YouTube @handles in the texts (the channel page then gives the channel id). */
    fun handles(vararg texts: String?): List<String> =
        texts.filterNotNull().flatMap { t -> handle.findAll(t).map { it.groupValues[1] } }
            .filterNot { it.equals("@youtube", ignoreCase = true) }.distinct()

    /** The channel id in a channel page's HTML. */
    fun channelIdFromPage(html: String): String? =
        Regex(""""(?:channelId|externalId)"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""").find(html)?.groupValues?.get(1)
            ?: Regex("""<link rel="canonical" href="https://www\.youtube\.com/channel/(UC[A-Za-z0-9_-]{22})"""").find(html)?.groupValues?.get(1)

    /** Parses a channel's Atom feed. */
    fun parseChannelFeed(xml: String): List<ChannelVideo> {
        val root = runCatching { XmlParser.parse(xml) }.getOrNull() ?: return emptyList()
        val feed = if (root.localName == "feed") root else root.children.firstOrNull { it.localName == "feed" } ?: return emptyList()
        return feed.children.filter { it.localName == "entry" }.mapNotNull { en ->
            val id = en.children.firstOrNull { it.localName == "videoId" }?.text?.trim()?.takeIf { it.length == 11 } ?: return@mapNotNull null
            val title = en.childLocal("title")?.text?.trim().orEmpty()
            val at = en.childLocal("published")?.text?.let { Rfc822Date.parseMillis(it) } ?: 0
            ChannelVideo(id, title, at)
        }
    }

    /**
     * The channel upload that is this episode: published within [MAX_DAYS] of it, with a title
     * that shares enough words. Null when nothing is close enough.
     */
    fun match(e: ParsedEpisode, videos: List<ChannelVideo>): ChannelVideo? {
        val published = e.publishedAtMillis ?: return null
        val want = words(e.title)
        if (want.isEmpty()) return null
        return videos
            .filter { abs(it.publishedAt - published) <= MAX_DAYS * DAY_MS }
            .map { v -> v to similarity(want, words(v.title)) }
            .filter { it.second >= MIN_SIMILARITY }
            .maxByOrNull { it.second }?.first
    }

    /**
     * The best of a YouTube search's results for this episode: a title sharing enough words and,
     * when both lengths are known, a length within a quarter of the episode's (the video often
     * lacks the audio's ads, or has its own).
     */
    fun matchSearch(title: String, durationMs: Long?, results: List<SearchResult>): SearchResult? {
        val want = words(title)
        if (want.isEmpty()) return null
        return results
            .filter { r -> durationMs == null || r.durationMs == null || abs(r.durationMs - durationMs) <= durationMs / 4 }
            .map { it to similarity(want, words(it.title)) }
            .filter { it.second >= MIN_SIMILARITY }
            .maxByOrNull { it.second }?.first
    }

    internal fun words(title: String): Set<String> =
        title.lowercase()
            .replace(Regex("""\(.*?\)|\[.*?]|#\d+|\bep(isode)?\.?\s*\d+"""), " ")
            .split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 2 && it !in stop }.toSet()

    /** Share of the shorter title's words found in the other title. */
    internal fun similarity(a: Set<String>, b: Set<String>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        return a.intersect(b).size.toFloat() / minOf(a.size, b.size)
    }

    private val stop = setOf("the", "and", "with", "for", "from", "that", "this", "what", "how", "why", "are", "you", "your", "our")

    const val MAX_DAYS = 3
    private const val DAY_MS = 24L * 60 * 60 * 1000
    const val MIN_SIMILARITY = 0.6f

    /**
     * True when a YouTube channel's name is the show's: same words once "podcast", "show" and
     * the like are left out (e.g. "The Prof G Pod – Scott Galloway" and "The Prof G Pod").
     */
    fun sameShow(showTitle: String, channelName: String): Boolean {
        val filler = setOf("podcast", "podcasts", "pod", "show", "official", "channel", "radio")
        val a = words(showTitle) - filler
        val b = words(channelName) - filler
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        // Otherwise every word of the shorter name (two or more words) in the longer, and it at least half as long.
        return minOf(a.size, b.size) >= 2 && similarity(a, b) >= 1f && minOf(a.size, b.size) * 2 >= maxOf(a.size, b.size)
    }

    fun channelFeedUrl(channelId: String) = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
}
