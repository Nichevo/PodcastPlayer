package app.podcastplayer.core.discovery

import app.podcastplayer.core.feed.RemoteItem
import kotlinx.serialization.Serializable

/** What a feed says about the show itself that Discover uses: its genres and the shows it recommends. */
@Serializable
data class ShowMeta(val categories: List<String> = emptyList(), val podroll: List<RemoteItem> = emptyList())

/** Discover and tidy-up choices: shows turned down, shows kept, and when the tidy-up card was put off. */
@Serializable
data class DiscoverChoices(
    /** Feed URLs marked "not interested". */
    val dismissed: Set<String> = emptySet(),
    /** Podcast id to the time "Keep" stops hiding it from the removal suggestions. */
    val kept: Map<Long, Long> = emptyMap(),
    /** The tidy-up card on the Podcasts tab stays hidden until then. */
    val cardHiddenUntil: Long = 0,
)
