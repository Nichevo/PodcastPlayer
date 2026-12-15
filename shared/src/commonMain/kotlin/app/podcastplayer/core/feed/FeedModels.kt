package app.podcastplayer.core.feed

import kotlinx.serialization.Serializable

/** A podcast as described by its RSS feed. */
@Serializable
data class ParsedPodcast(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val link: String? = null,
    val imageUrl: String? = null,
    val language: String? = null,
    val categories: List<String> = emptyList(),
    /** podcast:guid if the feed declares one. */
    val podcastGuid: String? = null,
    /** itunes:new-feed-url, when the publisher has moved the feed. */
    val newFeedUrl: String? = null,
    /** Shows the publisher recommends (podcast:podroll). */
    val podroll: List<RemoteItem> = emptyList(),
    val episodes: List<ParsedEpisode> = emptyList(),
)

@Serializable
data class ParsedEpisode(
    /** Stable id: the item guid, falling back to the enclosure URL. */
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val publishedAtMillis: Long? = null,
    val durationSeconds: Long? = null,
    /** Plain-text or HTML show notes; content:encoded preferred over description. */
    val showNotesHtml: String? = null,
    val link: String? = null,
    val imageUrl: String? = null,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    /** full, trailer or bonus. */
    val episodeType: String? = null,
    val explicit: Boolean = false,
    val transcripts: List<TranscriptLink> = emptyList(),
    /** podcast:chapters JSON URL. */
    val chaptersUrl: String? = null,
    /** Chapters embedded in the feed (Podlove Simple Chapters). */
    val inlineChapters: List<Chapter> = emptyList(),
    val persons: List<Person> = emptyList(),
)

@Serializable
data class TranscriptLink(val url: String, val type: String, val language: String? = null, val rel: String? = null)

@Serializable
data class Chapter(
    val startSeconds: Double,
    val title: String,
    val imageUrl: String? = null,
    val url: String? = null,
    /** Chapters a publisher marks as hidden from the table of contents (often ads). */
    val toc: Boolean = true,
)

@Serializable
data class Person(val name: String, val role: String? = null, val href: String? = null, val imageUrl: String? = null)

/** A podcast:remoteItem: another feed, named by its podcast:guid and/or its address. */
@Serializable
data class RemoteItem(val feedGuid: String? = null, val feedUrl: String? = null, val title: String? = null)
