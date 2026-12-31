package app.podcastplayer.data

import app.podcastplayer.diagnostics.CrashLog
import android.content.Context
import app.podcastplayer.notify.NewEpisodeNotifier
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
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.AutoAddRules
import app.podcastplayer.core.rules.Conditions
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.EpisodeFacts
import app.podcastplayer.core.rules.ExpiringEntry
import app.podcastplayer.core.rules.Expiry
import app.podcastplayer.core.rules.InsertAt
import app.podcastplayer.core.rules.Placement
import app.podcastplayer.core.rules.RuleAction
import app.podcastplayer.core.rules.SmartPlaylistQuery
import app.podcastplayer.core.rules.SmartPlaylists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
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

    /** Media volumes remembered per output device (car, earbuds, phone speaker). */
    val deviceVolumes = DeviceVolumeStore(context)

    /** Which version of each feed is stored, so unchanged feeds aren't downloaded again. */
    private val feedVersions = FeedValidators(context)

    private val downloadSizes = DownloadSizes(context)

    /** The app's private files folder. */
    val filesDir: java.io.File get() = context.filesDir

    /** Names for the voices in episodes, and each show's known voices. */
    val voiceNames: VoiceNamesStore by lazy { VoiceNamesStore(this, context.filesDir) }
    val sound: SoundStore by lazy { SoundStore(db, context) }

    /** Transcripts, transcript search and detected ads. */
    val transcripts: TranscriptStore by lazy { TranscriptStore(db, this) }

    /** Listening statistics. */
    val stats: StatsStore by lazy { StatsStore(db) }

    /** Finding episodes with a given guest, here and in podcast directories. */
    val guests: GuestFinder by lazy { GuestFinder(this) }

    /** Per-show genres and podroll, plus Discover and tidy-up choices. */
    val discover: DiscoverStore by lazy { DiscoverStore(context) }

    /** Recommendations for the Discover page. */
    val discovery: Discovery by lazy { Discovery(this) }

    /** Saved clips and their audio. */
    val clips: ClipStore by lazy { ClipStore(context, db, this, transcripts) }
    private val playlistLock = Mutex()

    // ---------- Subscriptions ----------

    /** Fetches and stores a feed. Returns the podcast id. */
    suspend fun subscribe(feedUrl: String): Long = withContext(Dispatchers.IO) {
        db.podcasts().byFeedUrl(feedUrl)?.let { existing ->
            if (existing.isSubscribed) return@withContext existing.id
            // Kept for an episode picked from guest search: subscribe properly now.
            val feed = Http.getFeed(feedUrl)!!
            val parsed = RssParser.parse(feedUrl, feed.text)
            db.podcasts().update(
                existing.copy(
                    title = parsed.title,
                    author = parsed.author ?: existing.author,
                    description = parsed.description ?: existing.description,
                    imageUrl = parsed.imageUrl ?: existing.imageUrl,
                    link = parsed.link ?: existing.link,
                    subscribedAt = System.currentTimeMillis(),
                    lastRefreshedAt = System.currentTimeMillis(),
                    autoDownload = true,
                )
            )
            insertEpisodes(existing.id, parsed.episodes)
            discover.setMeta(existing.id, parsed)
            feedVersions.set(existing.id, feed.validator)
            return@withContext existing.id
        }
        val feed = Http.getFeed(feedUrl)!!
        val parsed = RssParser.parse(feedUrl, feed.text)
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
        try {
            insertEpisodes(id, parsed.episodes)
        } catch (e: Exception) {
            // Don't leave a subscribed show with no episodes behind: it would look missing.
            if (db.episodes().countForPodcast(id) == 0) db.podcasts().delete(id)
            throw e
        }
        discover.setMeta(id, parsed)
        feedVersions.set(id, feed.validator)
        id
    }

    /**
     * Refreshes one podcast; returns ids of newly inserted episodes. A feed the server says
     * hasn't changed since the last successful refresh is not downloaded or parsed again.
     */
    suspend fun refresh(podcast: PodcastEntity): List<Long> = withContext(Dispatchers.IO) {
        CrashLog.started("feed")
        try {
            // Only trust "unchanged" when the last refresh went through cleanly.
            // Shows with no stored genres yet are read in full once, so Discover learns about them.
            val known = feedVersions.get(podcast.id)
                .takeIf { podcast.lastRefreshedAt > 0 && podcast.lastRefreshError == null && discover.hasMeta(podcast.id) }
            val feed = Http.getFeed(podcast.feedUrl, known)
            if (feed == null) {
                db.podcasts().setRefreshed(podcast.id, System.currentTimeMillis())
                return@withContext emptyList()
            }
            val parsed = RssParser.parse(podcast.feedUrl, feed.text)
            // Follow a feed that says it has moved, unless that address is already another podcast here.
            val moved = parsed.newFeedUrl?.trim()?.takeIf { it.startsWith("http") && it != podcast.feedUrl }
                ?.takeIf { db.podcasts().byFeedUrl(it) == null }
            // Only the feed's own details are written: settings changed in the meantime are kept.
            db.podcasts().setFeedInfo(
                id = podcast.id,
                title = parsed.title,
                author = parsed.author ?: podcast.author,
                description = parsed.description ?: podcast.description,
                imageUrl = parsed.imageUrl ?: podcast.imageUrl,
                link = parsed.link ?: podcast.link,
                feedUrl = moved ?: podcast.feedUrl,
                at = System.currentTimeMillis(),
            )
            // A show that came from a backup is read for the first time: its back catalogue isn't news.
            val first = podcast.lastRefreshedAt == 0L
            val newIds = insertEpisodes(podcast.id, parsed.episodes, all = first)
            discover.setMeta(podcast.id, parsed)
            // A moved feed starts over at its new address; otherwise remember this version.
            feedVersions.set(podcast.id, feed.validator.takeIf { moved == null })
            if (first) return@withContext emptyList()
            // Rules read the podcast's settings as they are now, not as they were before the download.
            applyRules(db.podcasts().get(podcast.id) ?: podcast, newIds)
            newIds
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            db.podcasts().setRefreshError(podcast.id, e.message ?: e.toString())
            emptyList()
        } finally {
            CrashLog.stopped("feed")
        }
    }

    suspend fun refreshAll(): Int = coroutineScope {
        val gate = Semaphore(3)
        val newIds = db.podcasts().subscribed().map { p -> async { gate.withPermit { refresh(p) } } }.awaitAll().flatten()
        runCatching { NewEpisodeNotifier.notify(context, this@Repository, newIds) }
        newIds.size
    }

    /**
     * Stores a show's episodes and returns the ids of the new ones. The ones already here take what
     * the feed changed since: a new audio address (the old one may no longer work), corrected
     * notes, or chapters and a transcript that came later.
     */
    internal suspend fun insertEpisodes(podcastId: Long, episodes: List<ParsedEpisode>, all: Boolean = false): List<Long> {
        val rows = episodes.map { it.toEntity(podcastId) }
        val ids = db.episodes().insertAll(rows)
        // An id used twice in a feed says nothing about which of the two is the episode here.
        val twice = rows.groupingBy { it.guid }.eachCount().filterValues { it > 1 }.keys
        val known = rows.filterIndexed { i, r -> ids[i] <= 0 && r.guid !in twice }.sortedByDescending { it.publishedAt }
        if (known.isNotEmpty()) {
            val addresses = db.episodes().addresses(podcastId).associate { it.guid to it.audioUrl }
            // Details are only compared for recent episodes: nobody rewrites the notes of old ones.
            db.episodes().setAllFeedInfo(known.filterIndexed { i, r -> all || i < FEED_CHECK || addresses[r.guid] != r.audioUrl })
        }
        return ids.filter { it > 0 }
    }

    internal fun ParsedEpisode.toEntity(podcastId: Long) = EpisodeEntity(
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
        // Keep the names of episodes with listening history, so stats and the export can still show them.
        db.podcasts().get(podcastId)?.let { p ->
            val withHistory = db.stats().episodeIdsWithEvents().toSet()
            db.stats().archive(
                eps.filter { it.id in withHistory || it.favourite }.map {
                    EpisodeArchiveEntity(
                        episodeId = it.id, podcastTitle = p.title, feedUrl = p.feedUrl, title = it.title, guid = it.guid,
                        durationSec = it.durationSec, publishedAt = it.publishedAt, played = it.played, favourite = it.favourite,
                    )
                }
            )
        }
        eps.mapNotNull { it.downloadPath }.forEach { File(it).delete() }
        removeFromUpNext(eps.map { it.id }, logRemoval = false)
        eps.map { it.id }.chunked(500).forEach { db.playlists().removeEpisodesEverywhere(it) }
        // Clips keep their own copy of the episode details, so they stay.
        val ids = eps.map { it.id }.toSet()
        db.transcripts().all().filter { it.episodeId in ids }.forEach { transcripts.delete(it.episodeId) }
        ids.forEach { sound.delete(it) }
        voiceNames.forgetEpisodes(ids)
        voiceNames.forgetShow(podcastId)
        downloadSizes.forget(ids)
        db.episodes().deleteForPodcast(podcastId)
        db.podcasts().delete(podcastId)
        feedVersions.set(podcastId, null)
        discover.forget(podcastId)
    }

    /**
     * Saves a podcast's settings. Only those: [p] may have been read a while ago (the settings
     * dialog was open), and its feed details may have been refreshed since.
     */
    suspend fun updatePodcast(p: PodcastEntity) {
        val now = db.podcasts().get(p.id) ?: return
        db.podcasts().update(
            now.copy(
                autoDownload = p.autoDownload,
                networkOverride = p.networkOverride,
                keepLatest = p.keepLatest,
                speed = p.speed,
                autoAddToUpNext = p.autoAddToUpNext,
                trimIntroSec = p.trimIntroSec,
                trimOutroSec = p.trimOutroSec,
                expireAfterDays = p.expireAfterDays,
                autoSkipAds = p.autoSkipAds,
                folder = p.folder,
                notifyNew = p.notifyNew,
            )
        )
    }

    /**
     * A download of [episodeId] finished with [bytes]. If it isn't the same file as last time, what
     * was measured from the old one is let go: the transcript stays readable but its times aren't
     * trusted for ads any more, and the sound graph is made again.
     */
    suspend fun downloaded(episodeId: Long, bytes: Long) {
        if (downloadSizes.get(episodeId) != bytes) {
            transcripts.fileReplaced(episodeId)
            sound.delete(episodeId)
        }
        downloadSizes.set(episodeId, bytes)
    }

    /** An episode's place or played state, changed on another device. */
    data class MovedElsewhere(val episodeId: Long, val positionMs: Long, val played: Boolean)

    /** Changes taken from the PC, so the player can follow when that episode is loaded here. */
    val movedElsewhere = MutableSharedFlow<MovedElsewhere>(extraBufferCapacity = 64)

    // ---------- Import / export ----------

    data class ImportResult(val added: Int, val failed: List<String>)

    /**
     * Imports an OPML file. Episodes keep their real state: nothing is marked played
     * unless it is listened to or marked played by hand.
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
                        val ok = runCatching { subscribe(f.feedUrl) }.isSuccess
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

    /** One-off repair for episodes an earlier import marked played; returns how many were fixed. */
    suspend fun repairImportedPlayed(): Int = withContext(Dispatchers.IO) { db.episodes().unmarkPlayedWithoutHistory() }

    suspend fun exportOpml(): String =
        Opml.write(db.podcasts().subscribed().map { OpmlFeed(it.title, it.feedUrl) })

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

    /** The episode the player has loaded, kept up to date by the playback service. */
    @Volatile var nowPlayingId: Long? = null

    suspend fun addToUpNext(
        ids: List<Long>,
        playNext: Boolean,
        currentId: Long? = null,
        source: String = "user",
        expiresAt: Map<Long, Long?> = emptyMap(),
        sources: Map<Long, String> = emptyMap(),
    ) = queueLock.withLock {
        val entries = db.queue().entries()
        val old = entries.associateBy { it.episodeId }
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        val newQ = if (playNext) UpNext.playNext(q, ids, currentId) else UpNext.playLast(q, ids)
        // A user add keeps an episode for good; automatic adds never override what's there.
        val merged = old.toMutableMap()
        for (id in ids) {
            val existing = old[id]
            merged[id] = when {
                existing == null -> QueueEntry(id, 0, sources[id] ?: source, expiresAt[id])
                source == "user" -> existing.copy(source = "user", expiresAt = null)
                else -> existing
            }
        }
        db.queue().replace(newQ, merged)
        ids.filter { it !in q }.forEach { log(it, PlaybackEventType.ADDED_TO_UP_NEXT) }
    }

    suspend fun removeFromUpNext(ids: List<Long>, logRemoval: Boolean = true, type: PlaybackEventType = PlaybackEventType.REMOVED_FROM_UP_NEXT) =
        queueLock.withLock {
            val entries = db.queue().entries()
            val q = entries.sortedBy { it.position }.map { it.episodeId }
            db.queue().replace(UpNext.remove(q, ids), entries.associateBy { it.episodeId })
            if (logRemoval) ids.filter { it in q }.forEach { log(it, type) }
        }

    /** Up Next and the playlists stay as they are while [block] runs. */
    suspend fun <T> holdingLists(block: suspend () -> T): T = queueLock.withLock { playlistLock.withLock { block() } }

    suspend fun moveInUpNext(from: Int, to: Int) = queueLock.withLock {
        val entries = db.queue().entries()
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        db.queue().replace(UpNext.move(q, from, to), entries.associateBy { it.episodeId })
    }

    /** Moves the episode that just started playing to the top of Up Next (only if it's in Up Next). */
    suspend fun pinToTopOfUpNext(id: Long) = queueLock.withLock {
        val entries = db.queue().entries()
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        val pinned = UpNext.pinToTop(q, id)
        if (pinned != q) db.queue().replace(pinned, entries.associateBy { it.episodeId })
    }

    suspend fun setUpNextOrder(ids: List<Long>) = queueLock.withLock {
        val entries = db.queue().entries()
        db.queue().replace(ids, entries.associateBy { it.episodeId })
    }

    /** The order the listener dragged Up Next into; episodes added or finished meanwhile stay added or finished. */
    suspend fun reorderUpNext(ids: List<Long>) = queueLock.withLock {
        val entries = db.queue().entries()
        val q = entries.sortedBy { it.position }.map { it.episodeId }
        db.queue().replace(UpNext.reorder(q, ids), entries.associateBy { it.episodeId })
    }

    /** Where "top of Up Next" is: after the episode that's playing, or after a started head. */
    private suspend fun topAnchor(): Long? {
        nowPlayingId?.let { return it }
        val head = db.queue().ids().firstOrNull() ?: return null
        return head.takeIf { (db.episodes().get(it)?.positionMs ?: 0) > 0 }
    }

    // ---------- Playlists ----------

    suspend fun createPlaylist(name: String, query: SmartPlaylistQuery?): Long {
        val pos = (db.playlists().all().maxOfOrNull { it.position } ?: -1) + 1
        return db.playlists().insert(
            PlaylistEntity(
                name = name.trim().ifEmpty { "Playlist" },
                smart = query != null,
                queryJson = query?.let { json.encodeToString(SmartPlaylistQuery.serializer(), it) },
                position = pos,
            )
        )
    }

    suspend fun updatePlaylist(p: PlaylistEntity) = db.playlists().update(p)

    suspend fun deletePlaylist(id: Long) = db.playlists().delete(id)

    fun queryOf(p: PlaylistEntity): SmartPlaylistQuery =
        p.queryJson?.let { runCatching { json.decodeFromString(SmartPlaylistQuery.serializer(), it) }.getOrNull() }
            ?: SmartPlaylistQuery()

    fun encodeQuery(q: SmartPlaylistQuery): String = json.encodeToString(SmartPlaylistQuery.serializer(), q)

    suspend fun addToPlaylist(
        playlistId: Long,
        ids: List<Long>,
        atTop: Boolean,
        source: String = "user",
        expiresAt: Map<Long, Long?> = emptyMap(),
        sources: Map<Long, String> = emptyMap(),
    ) = playlistLock.withLock {
        val entries = db.playlists().entries(playlistId)
        val old = entries.associateBy { it.episodeId }
        val list = entries.map { it.episodeId }
        val newList = if (atTop) UpNext.playNext(list, ids, null) else UpNext.playLast(list, ids)
        val merged = old.toMutableMap()
        for (id in ids) {
            val existing = old[id]
            merged[id] = when {
                existing == null -> PlaylistEntry(playlistId, id, 0, sources[id] ?: source, expiresAt[id])
                source == "user" -> existing.copy(source = "user", expiresAt = null)
                else -> existing
            }
        }
        db.playlists().replaceEntries(playlistId, newList, merged)
        ids.filter { it !in old }.forEach { log(it, PlaybackEventType.ADDED_TO_PLAYLIST) }
    }

    suspend fun removeFromPlaylist(playlistId: Long, ids: List<Long>, type: PlaybackEventType = PlaybackEventType.REMOVED_FROM_PLAYLIST) =
        playlistLock.withLock {
            val entries = db.playlists().entries(playlistId)
            db.playlists().replaceEntries(playlistId, UpNext.remove(entries.map { it.episodeId }, ids), entries.associateBy { it.episodeId })
            ids.filter { id -> entries.any { it.episodeId == id } }.forEach { log(it, type) }
        }

    /** Like [reorderUpNext], for a playlist. */
    suspend fun reorderPlaylist(playlistId: Long, ids: List<Long>) = playlistLock.withLock {
        val entries = db.playlists().entries(playlistId)
        db.playlists().replaceEntries(playlistId, UpNext.reorder(entries.map { it.episodeId }, ids), entries.associateBy { it.episodeId })
    }

    /** Evaluates a smart playlist now. */
    suspend fun evaluate(query: SmartPlaylistQuery, rows: List<EpisodeFactsRow>? = null): List<EpisodeWithPodcast> {
        val now = System.currentTimeMillis()
        var facts = (rows ?: db.episodes().facts()).map { it.toFacts(null) }
        var conditions = query.conditions
        if (Conditions.needsNotes(conditions)) {
            // Show notes are most of the database, so they're only read for episodes that fit
            // everything else, some at a time. The ones left over have the keywords.
            conditions = conditions.copy(keywords = emptyList())
            facts = facts.filter { Conditions.matches(conditions, it, now) }.chunked(200).flatMap { some ->
                val notes = db.episodes().notesFor(some.map { it.id }).associate { it.id to it.showNotes?.lowercase() }
                some.filter { Conditions.matches(query.conditions, it.copy(notes = notes[it.id]), now) }
            }
        }
        val limit = (query.limit ?: MAX_SMART).coerceAtMost(MAX_SMART)
        val ids = SmartPlaylists.evaluate(query.copy(conditions = conditions, limit = limit), facts, now)
        val byId = db.episodes().withPodcastByIds(ids).associateBy { it.episode.id }
        return ids.mapNotNull { byId[it] }
    }

    // ---------- Rules ----------

    fun ruleOf(r: RuleEntity): AutoAddRule = AutoAddRule(
        id = r.id,
        name = r.name,
        enabled = r.enabled,
        conditions = runCatching { json.decodeFromString(EpisodeConditions.serializer(), r.conditionsJson) }.getOrDefault(EpisodeConditions()),
        action = runCatching { json.decodeFromString(RuleAction.serializer(), r.actionJson) }.getOrDefault(RuleAction()),
    )

    suspend fun saveRule(rule: AutoAddRule): Long {
        val conditions = json.encodeToString(EpisodeConditions.serializer(), rule.conditions)
        val action = json.encodeToString(RuleAction.serializer(), rule.action)
        val existing = if (rule.id > 0) db.rules().get(rule.id) else null
        return if (existing != null) {
            db.rules().update(existing.copy(name = rule.name, enabled = rule.enabled, conditionsJson = conditions, actionJson = action))
            existing.id
        } else {
            val pos = (db.rules().all().maxOfOrNull { it.position } ?: -1) + 1
            db.rules().insert(RuleEntity(name = rule.name, enabled = rule.enabled, position = pos, conditionsJson = conditions, actionJson = action))
        }
    }

    suspend fun setRuleEnabled(id: Long, enabled: Boolean) {
        db.rules().get(id)?.let { db.rules().update(it.copy(enabled = enabled)) }
    }

    suspend fun deleteRule(id: Long) = db.rules().delete(id)

    /** Moves a rule one place up or down; earlier rules win when two send an episode to the same place. */
    suspend fun moveRule(id: Long, up: Boolean) {
        val rules = db.rules().all().toMutableList()
        val i = rules.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in rules.indices) return
        rules.add(j, rules.removeAt(i))
        rules.forEachIndexed { pos, r -> if (r.position != pos) db.rules().update(r.copy(position = pos)) }
    }

    /** Episodes a rule would have caught among those released in the last 30 days. */
    suspend fun previewRule(rule: AutoAddRule): List<EpisodeWithPodcast> {
        val since = System.currentTimeMillis() - 30L * 86_400_000
        val rows = db.episodes().facts().filter { it.publishedAt >= since }
        val notes = if (Conditions.needsNotes(rule.conditions)) {
            db.episodes().notesFor(rows.map { it.id }).associate { it.id to it.showNotes?.lowercase() }
        } else emptyMap()
        // Preview as if each episode were new: ignore its current listening state.
        val facts = rows.map { it.toFacts(notes[it.id]).copy(played = false, positionMs = 0) }
        val ids = AutoAddRules.preview(rule, facts, System.currentTimeMillis())
        val byId = db.episodes().withPodcastByIds(ids).associateBy { it.episode.id }
        return ids.mapNotNull { byId[it] }
    }

    /**
     * Sends newly found episodes where the podcast setting and the auto-add rules say.
     * Runs after every feed refresh.
     */
    suspend fun applyRules(podcast: PodcastEntity, newIds: List<Long>) {
        if (newIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val rows = db.episodes().factsFor(newIds)
        val rules = db.rules().all().map(::ruleOf)
        val notes = if (rules.any { it.enabled && Conditions.needsNotes(it.conditions) }) {
            db.episodes().notesFor(newIds).associate { it.id to it.showNotes?.lowercase() }
        } else emptyMap()
        val facts = rows.map { it.toFacts(notes[it.id]) }
        val playlists = db.playlists().all().filter { !it.smart }.map { it.id }.toSet()
        val plan = AutoAddRules.plan(rules, facts, now, playlistExists = { it in playlists })

        suspend fun place(list: List<Placement>, insert: suspend (ids: List<Long>, exp: Map<Long, Long?>, src: Map<Long, String>) -> Unit) {
            if (list.isEmpty()) return
            insert(list.map { it.episodeId }, list.associate { it.episodeId to it.expiresAtMillis }, list.associate { it.episodeId to "rule:" + it.ruleName })
        }
        val anchor = topAnchor()
        place(plan.upNextTop) { ids, exp, src -> addToUpNext(ids, playNext = true, currentId = anchor, source = "rule", expiresAt = exp, sources = src) }
        place(plan.upNextBottom) { ids, exp, src -> addToUpNext(ids, playNext = false, source = "rule", expiresAt = exp, sources = src) }
        for (pid in plan.playlistIds) {
            val all = plan.forPlaylist(pid)
            place(all.filter { it.insertAt == InsertAt.TOP }) { ids, exp, src -> addToPlaylist(pid, ids, atTop = true, source = "rule", expiresAt = exp, sources = src) }
            place(all.filter { it.insertAt == InsertAt.BOTTOM }) { ids, exp, src -> addToPlaylist(pid, ids, atTop = false, source = "rule", expiresAt = exp, sources = src) }
        }

        // The simple per-podcast switch: unplayed new episodes to the end of Up Next.
        if (podcast.autoAddToUpNext) {
            val already = db.queue().ids().toSet()
            val add = facts.filter { !it.played && it.id !in already && it.episodeType?.lowercase() != "trailer" }
                .sortedBy { it.publishedAtMillis }
            if (add.isNotEmpty()) {
                addToUpNext(
                    add.map { it.id }, playNext = false, source = "auto",
                    expiresAt = add.associate { it.id to Expiry.expiresAt(it.publishedAtMillis, podcast.expireAfterDays) },
                )
            }
        }
    }

    /** Removes expired, unstarted episodes from Up Next and playlists. Returns how many. */
    suspend fun expireOld(): Int {
        val now = System.currentTimeMillis()
        val current = nowPlayingId
        val positions = db.episodes().facts().associate { it.id to it.positionMs }
        val queue = db.queue().entries()
        val fromQueue = Expiry.expired(queue.map { ExpiringEntry(it.episodeId, it.expiresAt, positions[it.episodeId] ?: 0) }, now, current)
        if (fromQueue.isNotEmpty()) removeFromUpNext(fromQueue, type = PlaybackEventType.EXPIRED)
        var n = fromQueue.size
        for ((pid, entries) in db.playlists().allEntries().groupBy { it.playlistId }) {
            val gone = Expiry.expired(entries.map { ExpiringEntry(it.episodeId, it.expiresAt, positions[it.episodeId] ?: 0) }, now, current)
            if (gone.isNotEmpty()) removeFromPlaylist(pid, gone, type = PlaybackEventType.EXPIRED)
            n += gone.size
        }
        return n
    }

    private fun EpisodeFactsRow.toFacts(notes: String?) = EpisodeFacts(
        id = id,
        podcastId = podcastId,
        title = title,
        publishedAtMillis = publishedAt,
        durationSec = durationSec,
        played = played,
        positionMs = positionMs,
        favourite = favourite,
        downloaded = downloadState == DownloadState.DONE,
        episodeType = episodeType,
        notes = notes,
    )

    // ---------- Episode state ----------

    suspend fun setPlayed(ids: List<Long>, played: Boolean) {
        val now = System.currentTimeMillis()
        val type = (if (played) PlaybackEventType.MARKED_PLAYED else PlaybackEventType.MARKED_UNPLAYED).name
        // In batches: "mark all played" on a long back catalogue is thousands of episodes.
        ids.chunked(500).forEach { chunk ->
            db.episodes().setPlayed(chunk, played, if (played) now else null)
            db.events().insertAll(
                chunk.map { PlaybackEventEntity(episodeId = it, type = type, atMillis = now, positionMs = 0, speed = 1f, output = AudioOutput.UNKNOWN.name) }
            )
        }
        if (played) finished(ids)
    }

    /**
     * An episode is played again from the start, right now: it has a place of its own once more and
     * heads Up Next. Not logged as "marked unplayed", so the earlier finish stays in the history.
     */
    suspend fun startOver(id: Long) {
        db.episodes().setPlayed(listOf(id), false, null)
        addToUpNext(listOf(id), playNext = true)
    }

    /** Finished episodes leave Up Next and every playlist. */
    suspend fun finished(ids: List<Long>) {
        removeFromUpNext(ids, logRemoval = false)
        playlistLock.withLock { ids.chunked(500).forEach { db.playlists().removeEpisodesEverywhere(it) } }
    }

    suspend fun setStars(id: Long, stars: Int) {
        val had = db.episodes().get(id)?.favourite == true
        db.episodes().setStars(id, stars.coerceIn(0, 5))
        // Another number of stars isn't another favourite.
        if (had != stars > 0) log(id, if (stars > 0) PlaybackEventType.FAVOURITED else PlaybackEventType.UNFAVOURITED)
    }

    /** Chapters already stored with the episode; never fetches. */
    fun storedChapters(e: EpisodeEntity): List<Chapter> =
        e.chaptersJson?.let { runCatching { json.decodeFromString(ListSerializer(Chapter.serializer()), it) }.getOrNull() }.orEmpty()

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
        device: String? = null,
        /** When it happened; events are saved in the background, so the caller's clock is the true order. */
        atMillis: Long = System.currentTimeMillis(),
    ) = db.events().insert(
        PlaybackEventEntity(
            episodeId = episodeId,
            type = type.name,
            atMillis = atMillis,
            positionMs = positionMs,
            toPositionMs = toPositionMs,
            speed = speed,
            output = output.name,
            device = device,
        )
    )

    companion object {
        /** Smart playlists show at most this many episodes. */
        const val MAX_SMART = 500

        /** How many of a show's newest episodes are compared in full with the feed at each refresh. */
        private const val FEED_CHECK = 100
    }

    fun episodesDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "episodes").apply { mkdirs() }
}
