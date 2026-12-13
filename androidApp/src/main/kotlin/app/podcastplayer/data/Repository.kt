package app.podcastplayer.data

import android.content.Context
import app.podcastplayer.core.discovery.AddInput
import app.podcastplayer.core.discovery.PodcastIndexAuth
import app.podcastplayer.core.discovery.SearchDecoders
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.discovery.ShareLinks
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.feed.ChaptersJson
import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.feed.Person
import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.feed.TranscriptLink
import app.podcastplayer.core.opml.Opml
import app.podcastplayer.core.opml.OpmlFeed
import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.queue.UpNext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URLEncoder

class Repository(
    private val context: Context,
    val db: AppDatabase,
    val settings: SettingsStore,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val queueLock = Mutex()

    // ---------- Subscriptions ----------

    /** Fetches and stores a feed. Returns the podcast id. */
    suspend fun subscribe(feedUrl: String): Long = withContext(Dispatchers.IO) {
        db.podcasts().byFeedUrl(feedUrl)?.let { return@withContext it.id }
        val parsed = RssParser.parse(feedUrl, Http.getText(feedUrl))
        val id = db.podcasts().insert(
            PodcastEntity(
                feedUrl = feedUrl,
                title = parsed.title,
                author = parsed.author,
                description = parsed.description,
                imageUrl = parsed.imageUrl,
                link = parsed.link,
                lastRefreshedAt = System.currentTimeMillis(),
            )
        ).takeIf { it > 0 } ?: db.podcasts().byFeedUrl(feedUrl)!!.id
        insertEpisodes(id, parsed.episodes)
        id
    }

    /** Refreshes one podcast; returns ids of newly inserted episodes. */
    suspend fun refresh(podcast: PodcastEntity): List<Long> = withContext(Dispatchers.IO) {
        try {
            val parsed = RssParser.parse(podcast.feedUrl, Http.getText(podcast.feedUrl))
            db.podcasts().update(
                podcast.copy(
                    title = parsed.title,
                    author = parsed.author ?: podcast.author,
                    description = parsed.description ?: podcast.description,
                    imageUrl = parsed.imageUrl ?: podcast.imageUrl,
                    link = parsed.link ?: podcast.link,
                    feedUrl = parsed.newFeedUrl?.takeIf { it.startsWith("http") } ?: podcast.feedUrl,
                    lastRefreshedAt = System.currentTimeMillis(),
                    lastRefreshError = null,
                )
            )
            val newIds = insertEpisodes(podcast.id, parsed.episodes)
            if (podcast.autoAddToUpNext && newIds.isNotEmpty()) {
                val newest = db.episodes().getAll(newIds).sortedBy { it.publishedAt }.map { it.id }
                addToUpNext(newest, playNext = false, source = "auto")
            }
            newIds
        } catch (e: Exception) {
            db.podcasts().update(podcast.copy(lastRefreshError = e.message ?: e.toString()))
            emptyList()
        }
    }

    suspend fun refreshAll(): Int = coroutineScope {
        val gate = Semaphore(6)
        db.podcasts().all().map { p -> async { gate.withPermit { refresh(p).size } } }.awaitAll().sum()
    }

    private suspend fun insertEpisodes(podcastId: Long, episodes: List<ParsedEpisode>): List<Long> {
        val rows = episodes.map { it.toEntity(podcastId) }
        return db.episodes().insertAll(rows).filter { it > 0 }
    }

    private fun ParsedEpisode.toEntity(podcastId: Long) = EpisodeEntity(
        podcastId = podcastId,
        guid = guid,
        title = title,
        audioUrl = audioUrl,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        publishedAt = publishedAtMillis ?: 0,
        durationSec = durationSeconds,
        showNotes = showNotesHtml,
        link = link,
        imageUrl = imageUrl,
        season = season,
        episodeNumber = episodeNumber,
        episodeType = episodeType,
        chaptersUrl = chaptersUrl,
        chaptersJson = inlineChapters.takeIf { it.isNotEmpty() }?.let { json.encodeToString(ListSerializer(Chapter.serializer()), it) },
        transcriptsJson = transcripts.takeIf { it.isNotEmpty() }?.let { json.encodeToString(ListSerializer(TranscriptLink.serializer()), it) },
        personsJson = persons.takeIf { it.isNotEmpty() }?.let { json.encodeToString(ListSerializer(Person.serializer()), it) },
    )

    suspend fun unsubscribe(podcastId: Long) = withContext(Dispatchers.IO) {
        val eps = db.episodes().forPodcast(podcastId)
        eps.mapNotNull { it.downloadPath }.forEach { File(it).delete() }
        removeFromUpNext(eps.map { it.id }, logRemoval = false)
        db.episodes().deleteForPodcast(podcastId)
        db.podcasts().delete(podcastId)
    }

    suspend fun updatePodcast(p: PodcastEntity) = db.podcasts().update(p)

    // ---------- Import / export ----------

    data class ImportResult(val added: Int, val failed: List<String>)

    /**
     * Imports an OPML file. Older episodes are marked played so the podcast
     * pages start clean; the latest episode of each show stays unplayed.
     */
    suspend fun importOpml(text: String, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ImportResult =
        coroutineScope {
            val feeds = Opml.parse(text)
            val gate = Semaphore(6)
            var done = 0
            val failed = mutableListOf<String>()
            val lock = Mutex()
            val results = feeds.map { f ->
                async {
                    gate.withPermit {
                        val ok = runCatching { subscribe(f.feedUrl) }.onSuccess { id ->
                            val eps = db.episodes().forPodcast(id)
                            val newest = eps.maxOfOrNull { it.publishedAt }
                            if (newest != null) db.episodes().markOlderPlayed(id, newest, System.currentTimeMillis())
                        }.isSuccess
                        lock.withLock {
                            done++
                            if (!ok) failed += (f.title ?: f.feedUrl)
                            onProgress(done, feeds.size)
                        }
                        ok
                    }
                }
            }.awaitAll()
            ImportResult(results.count { it }, failed)
        }

    suspend fun exportOpml(): String =
        Opml.write(db.podcasts().all().map { OpmlFeed(it.title, it.feedUrl) })

    // ---------- Search ----------

    /** Resolves pasted text: a feed URL or Apple link subscribes directly; anything else searches. */
    suspend fun resolveInput(input: String): Pair<String?, List<SearchResult>> = when (val a = ShareLinks.classify(input)) {
        is AddInput.FeedUrl -> a.url to emptyList()
        is AddInput.ApplePodcastsId -> {
            val body = Http.getText("https://itunes.apple.com/lookup?id=${a.id}&entity=podcast")
            SearchDecoders.itunes(body).firstOrNull()?.feedUrl to emptyList()
        }
        is AddInput.SearchTerm -> null to search(a.term)
    }

    suspend fun search(term: String): List<SearchResult> {
        val s = settings.current()
        val q = URLEncoder.encode(term, "UTF-8")
        if (s.podcastIndexKey.isNotBlank() && s.podcastIndexSecret.isNotBlank()) {
            runCatching {
                val headers = PodcastIndexAuth.headers(
                    s.podcastIndexKey, s.podcastIndexSecret, System.currentTimeMillis() / 1000, Http.userAgent,
                )
                val body = Http.getText("https://api.podcastindex.org/api/1.0/search/byterm?q=$q&max=40", headers)
                return SearchDecoders.podcastIndex(body)
            }
        }
        val body = Http.getText("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=40&term=$q")
        return SearchDecoders.itunes(body)
    }

    // ---------- Up Next ----------

    suspend fun addToUpNext(ids: List<Long>, playNext: Boolean, currentId: Long? = null, source: String = "user") =
        queueLock.withLock {
            val entries = db.queue().entries()
            val sources = entries.associate { it.episodeId to it.source } + ids.associateWith { source }
            val q = entries.sortedBy { it.position }.map { it.episodeId }
            val newQ = if (playNext) UpNext.playNext(q, ids, currentId) else UpNext.playLast(q, ids)
            db.queue().replace(newQ, sources)
            ids.filter { it !in q }.forEach { log(it, PlaybackEventType.ADDED_TO_UP_NEXT) }
        }

    suspend fun removeFromUpNext(ids: List<Long>, logRemoval: Boolean = true) = queueLock.withLock {
        val entries = db.queue().entries()
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        db.queue().replace(UpNext.remove(q, ids), entries.associate { it.episodeId to it.source })
        if (logRemoval) ids.filter { it in q }.forEach { log(it, PlaybackEventType.REMOVED_FROM_UP_NEXT) }
    }

    suspend fun moveInUpNext(from: Int, to: Int) = queueLock.withLock {
        val entries = db.queue().entries()
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        db.queue().replace(UpNext.move(q, from, to), entries.associate { it.episodeId to it.source })
    }

    suspend fun setUpNextOrder(ids: List<Long>) = queueLock.withLock {
        val entries = db.queue().entries()
        db.queue().replace(ids, entries.associate { it.episodeId to it.source })
    }

    // ---------- Episode state ----------

    suspend fun setPlayed(ids: List<Long>, played: Boolean) {
        db.episodes().setPlayed(ids, played, if (played) System.currentTimeMillis() else null)
        ids.forEach { log(it, if (played) PlaybackEventType.MARKED_PLAYED else PlaybackEventType.MARKED_UNPLAYED) }
        if (played) removeFromUpNext(ids, logRemoval = false)
    }

    suspend fun setFavourite(id: Long, fav: Boolean) {
        db.episodes().setFavourite(id, fav)
        log(id, if (fav) PlaybackEventType.FAVOURITED else PlaybackEventType.UNFAVOURITED)
    }

    suspend fun chapters(e: EpisodeEntity): List<Chapter> = withContext(Dispatchers.IO) {
        e.chaptersJson?.let { runCatching { json.decodeFromString(ListSerializer(Chapter.serializer()), it) }.getOrNull() }
            ?.let { return@withContext it }
        val url = e.chaptersUrl ?: return@withContext emptyList()
        runCatching {
            val list = ChaptersJson.parse(Http.getText(url))
            db.episodes().setChapters(e.id, json.encodeToString(ListSerializer(Chapter.serializer()), list))
            list
        }.getOrDefault(emptyList())
    }

    fun persons(e: EpisodeEntity): List<Person> =
        e.personsJson?.let { runCatching { json.decodeFromString(ListSerializer(Person.serializer()), it) }.getOrNull() }
            .orEmpty()

    fun hasTranscript(e: EpisodeEntity): Boolean = !e.transcriptsJson.isNullOrEmpty()

    suspend fun log(
        episodeId: Long,
        type: PlaybackEventType,
        positionMs: Long = 0,
        toPositionMs: Long? = null,
        speed: Float = 1f,
        output: AudioOutput = AudioOutput.UNKNOWN,
    ) = db.events().insert(
        PlaybackEventEntity(
            episodeId = episodeId,
            type = type.name,
            atMillis = System.currentTimeMillis(),
            positionMs = positionMs,
            toPositionMs = toPositionMs,
            speed = speed,
            output = output.name,
        )
    )

    fun episodesDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "episodes").apply { mkdirs() }
}
