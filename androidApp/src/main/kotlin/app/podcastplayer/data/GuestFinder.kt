package app.podcastplayer.data

import app.podcastplayer.core.discovery.GuestEpisode
import app.podcastplayer.core.discovery.GuestMatch
import app.podcastplayer.core.discovery.GuestSearch
import app.podcastplayer.core.discovery.GuestSource
import app.podcastplayer.core.discovery.PodcastIndexAuth
import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.feed.RssParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Finds episodes featuring a person: in the library (person tags, titles, show notes and
 * transcripts) and in podcast directories (Apple's episode search, no key needed; Podcast Index's
 * person search when a key is set). A directory episode can be played, queued or downloaded
 * without subscribing: its show is kept as an unsubscribed podcast holding just that episode.
 */
class GuestFinder(private val repo: Repository) {
    private val db get() = repo.db

    data class Results(
        val name: String,
        val episodes: List<GuestEpisode>,
        /** Whether Podcast Index was searched (a key is set). */
        val usedPodcastIndex: Boolean,
        /** Directories that couldn't be reached, for a note under the results. */
        val failed: List<String>,
    )

    suspend fun search(name: String): Results = coroutineScope {
        val clean = name.trim()
        val s = repo.settings.current()
        val hasKey = s.podcastIndexKey.isNotBlank() && s.podcastIndexSecret.isNotBlank()
        val q = URLEncoder.encode(clean, "UTF-8")

        val library = async { runCatching { library(clean) }.getOrDefault(emptyList()) }
        val apple = async {
            runCatching {
                val body = Http.getText("https://itunes.apple.com/search?media=podcast&entity=podcastEpisode&limit=200&term=$q")
                GuestSearch.appleEpisodes(body, clean)
            }
        }
        val index = if (hasKey) async {
            runCatching {
                val headers = PodcastIndexAuth.headers(
                    s.podcastIndexKey, s.podcastIndexSecret, System.currentTimeMillis() / 1000, Http.userAgent,
                )
                val body = Http.getText("https://api.podcastindex.org/api/1.0/search/byperson?q=$q&max=200&fulltext", headers)
                GuestSearch.podcastIndexPerson(body, clean)
            }
        } else null

        val appleResult = apple.await()
        val indexResult = index?.await()
        val failed = listOfNotNull(
            "Apple Podcasts".takeIf { appleResult.isFailure },
            "Podcast Index".takeIf { indexResult?.isFailure == true },
        )
        val remote = (appleResult.getOrDefault(emptyList()) + indexResult?.getOrDefault(emptyList()).orEmpty())
        Results(
            name = clean,
            episodes = GuestSearch.merge(library.await(), withLibraryIds(remote)),
            usedPodcastIndex = hasKey,
            failed = failed,
        )
    }

    /** Episodes already in the app that tag, name or mention the person. */
    private suspend fun library(name: String): List<GuestEpisode> = withContext(Dispatchers.IO) {
        // LIKE on the surname finds candidates cheaply; GuestSearch decides what really matches.
        val word = GuestSearch.normalize(name).split(' ').maxByOrNull { it.length } ?: return@withContext emptyList()
        val candidates = db.episodes().mentioning("%$word%")
        val feeds = db.podcasts().all().associate { it.id to it.feedUrl }
        val tagged = candidates.mapNotNull { row ->
            val e = row.episode
            val match = GuestSearch.match(name, repo.persons(e), e.title, e.showNotes) ?: return@mapNotNull null
            row.toGuest(feeds, match, repo.persons(e).firstOrNull { GuestSearch.samePerson(it.name, name) }?.role)
        }
        val seen = tagged.mapNotNull { it.episodeId }.toSet()
        val transcriptIds = repo.transcripts.search("\"$name\"", limit = 500).map { it.episodeId }.distinct().filter { it !in seen }
        val spoken = transcriptIds.chunked(500).flatMap { db.episodes().withPodcastAndNotesByIds(it) }
            .map { it.toGuest(feeds, GuestMatch.TRANSCRIPT, null) }
        tagged + spoken
    }

    private fun EpisodeWithPodcast.toGuest(feeds: Map<Long, String>, match: GuestMatch, role: String?): GuestEpisode =
        GuestEpisode(
            title = episode.title,
            podcastTitle = podcastTitle,
            feedUrl = feeds[episode.podcastId] ?: "",
            audioUrl = episode.audioUrl,
            guid = episode.guid,
            publishedAtMillis = episode.publishedAt.takeIf { it > 0 },
            durationSeconds = episode.durationSec,
            description = episode.showNotes,
            imageUrl = artworkUrl,
            source = GuestSource.LIBRARY,
            match = match,
            role = role,
            episodeId = episode.id,
        )

    /** Points directory results at library episodes they already are, so they open the real one. */
    private suspend fun withLibraryIds(list: List<GuestEpisode>): List<GuestEpisode> = withContext(Dispatchers.IO) {
        val podcasts = HashMap<String, PodcastEntity?>()
        list.map { g ->
            val p = podcasts.getOrPut(g.feedUrl) { db.podcasts().byFeedUrl(g.feedUrl) } ?: return@map g
            val e = db.episodes().find(p.id, g.guid ?: g.audioUrl, g.audioUrl) ?: return@map g
            g.copy(episodeId = e.id)
        }
    }

    /**
     * The library episode for a result, adding it when needed. Its show is fetched so the episode
     * has full show notes, chapters, transcripts and guests; a show that isn't subscribed is kept
     * unsubscribed (not listed or refreshed) with only this episode.
     */
    suspend fun episodeFor(g: GuestEpisode): Long = withContext(Dispatchers.IO) {
        g.episodeId?.let { id -> if (db.episodes().get(id) != null) return@withContext id }
        val existing = db.podcasts().byFeedUrl(g.feedUrl)
        existing?.let { p -> db.episodes().find(p.id, g.guid ?: g.audioUrl, g.audioUrl)?.let { return@withContext it.id } }

        val parsed = runCatching { RssParser.parse(g.feedUrl, Http.getText(g.feedUrl)) }.getOrNull()
        val podcastId = existing?.id ?: db.podcasts().insert(
            PodcastEntity(
                feedUrl = g.feedUrl,
                title = parsed?.title ?: g.podcastTitle,
                author = parsed?.author,
                description = parsed?.description,
                imageUrl = parsed?.imageUrl ?: g.imageUrl,
                link = parsed?.link,
                subscribedAt = 0,
                lastRefreshedAt = if (parsed != null) System.currentTimeMillis() else 0,
                // Don't fetch the show's latest episodes: only what was picked.
                autoDownload = false,
            )
        ).takeIf { it > 0 } ?: db.podcasts().byFeedUrl(g.feedUrl)!!.id

        val fromFeed = parsed?.episodes?.firstOrNull { sameEpisode(it, g) }
        val episode = fromFeed ?: ParsedEpisode(
            guid = g.guid ?: g.audioUrl,
            title = g.title,
            audioUrl = g.audioUrl,
            publishedAtMillis = g.publishedAtMillis,
            durationSeconds = g.durationSeconds,
            showNotesHtml = g.description,
            imageUrl = g.imageUrl,
        )
        repo.insertEpisodes(podcastId, listOf(episode))
        db.episodes().find(podcastId, episode.guid, episode.audioUrl)?.id
            ?: error("Couldn't add the episode")
    }

    private fun sameEpisode(e: ParsedEpisode, g: GuestEpisode): Boolean =
        (g.guid != null && e.guid == g.guid) ||
            audioKey(e.audioUrl) == audioKey(g.audioUrl) ||
            GuestSearch.normalize(e.title) == GuestSearch.normalize(g.title)

    private fun audioKey(url: String) = url.substringBefore('?').substringAfter("://").lowercase()
}
