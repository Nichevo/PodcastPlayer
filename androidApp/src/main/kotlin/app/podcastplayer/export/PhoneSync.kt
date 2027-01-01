package app.podcastplayer.export

import android.content.Context
import android.util.Log
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.audio.VoiceBook
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcAd
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcStatus
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.pc.PcSegment
import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.sync.ListeningLog
import app.podcastplayer.core.sync.LogEpisode
import app.podcastplayer.core.sync.Marks
import app.podcastplayer.core.sync.PhoneSyncState
import app.podcastplayer.core.sync.PlayerSync
import app.podcastplayer.core.sync.SharedClip
import app.podcastplayer.core.sync.Star
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.sync.SyncPodcast
import app.podcastplayer.core.sync.SyncSnapshot
import app.podcastplayer.core.sync.SyncWords
import app.podcastplayer.core.sync.UpNextNews
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.data.AppDatabase
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.data.ExportTargetKind
import app.podcastplayer.data.PlaybackEventEntity
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.data.Repository
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.data.isSubscribed
import app.podcastplayer.data.toModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

/**
 * The phone's side of sharing one listening life with the PC player (see core/sync/PlayerSync):
 * takes the PC's newer positions, played marks and Up Next, copies its listening into the
 * history, then publishes the phone's own state. Runs with the PC helper's half-hourly check,
 * when playback pauses, and within seconds of a change on either side while the app is on screen ([whileOpen]).
 */
object PhoneSync {
    private const val PREFS = "player_sync"
    private const val DEVICE = "PC"

    /** When the phone last synced, for the Settings line. */
    val lastSync = MutableStateFlow(0L)

    fun enabled(s: ExportSettings): Boolean = s.pcSync && s.target == ExportTargetKind.DROPBOX && s.dropboxConnected

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val lock = Mutex()

    private const val UP_NEXT_CHANGED = "up_next_changed_at"

    /** How often the phone asks whether the PC has news while the app is on screen. */
    private const val LOOK_MS = 10_000L

    /** How often it asks whether the PC is running. */
    private const val HEARD_MS = 2 * 60_000L

    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** How the sync is doing, for the line above Up Next. */
    val state = MutableStateFlow(PhoneSyncState())

    /** The order last taken from the PC: not a change made here. */
    @Volatile private var fromPc: List<Long>? = null

    /** The version of the PC's file that was read last by [whileOpen]. */
    @Volatile private var seenVersion: String? = null

    /** Up Next is now [ids]: notes when, unless it was the PC's doing. */
    fun upNextChanged(context: Context, ids: List<Long>) {
        if (ids == fromPc) return
        prefs(context).edit().putLong(UP_NEXT_CHANGED, System.currentTimeMillis()).apply()
    }

    /**
     * Keeps up with the PC for as long as the app is on screen. Only the file's version is asked for,
     * a few hundred bytes; the sync itself runs when that changed, or Up Next did here.
     */
    suspend fun whileOpen(context: Context) {
        val settings = (context.applicationContext as PodcastApp).repository.settings
        var target: Pair<String, DropboxTarget>? = null
        var failures = 0
        var heardCheckedAt = 0L
        // A line from before the app went away says nothing about now.
        state.update { it.copy(lookedAt = 0, problem = null, busy = false) }
        var asked = false
        while (true) {
            val s = settings.current().export
            if (enabled(s)) {
                try {
                    val account = s.dropboxAppKey + " " + s.dropboxRefreshToken
                    // Kept, so it doesn't sign in again every time.
                    val dropbox = target?.takeIf { it.first == account }?.second ?: DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken).also { target = account to it }
                    if (asked) state.update { it.copy(busy = true) }
                    val version = dropbox.version(SyncFiles.PC)
                    if (asked || version != seenVersion || prefs(context).getLong(UP_NEXT_CHANGED, 0) > lastSyncAt(context)) {
                        sync(context, dropbox)
                        seenVersion = version
                    }
                    // Whether the PC is running: it says so every few minutes.
                    val now = System.currentTimeMillis()
                    if (asked || now - heardCheckedAt > HEARD_MS) {
                        val ts = PcStatus.parse(dropbox.readText(PcFiles.STATUS))?.ts ?: 0
                        state.update { it.copy(pcHeardAt = maxOf(it.pcHeardAt, ts)) }
                        heardCheckedAt = now
                    }
                    failures = 0
                    state.update { it.copy(lookedAt = System.currentTimeMillis(), problem = null, busy = false) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("PhoneSync", "Couldn't look for the PC's news", e)
                    // One missed look, as the phone wakes up or changes networks, is no trouble yet.
                    failures++
                    state.update { it.copy(busy = false, problem = if (asked || failures > 1) problem(e) else it.problem) }
                }
            }
            asked = withTimeoutOrNull(LOOK_MS) { wake.receive() } != null
        }
    }

    private fun problem(e: Exception): String =
        if (e.message.orEmpty().startsWith("Dropbox sign-in failed (HTTP 4")) SyncWords.SIGN_IN else SyncWords.NO_DROPBOX

    /** You tapped the line above Up Next. */
    fun syncNow() { wake.trySend(Unit) }

    /** What the PC changed has been on screen long enough. */
    fun newsSeen(news: UpNextNews) = state.update { if (it.news == news) it.copy(news = null) else it }

    data class Outcome(val applied: Int, val events: Int, val upNextTaken: Boolean)

    suspend fun sync(context: Context, target: DropboxTarget): Outcome = lock.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext as PodcastApp
            val repo = app.repository
            val db = repo.db
            val p = prefs(context)
            val now = System.currentTimeMillis()
            val published = SyncSnapshot.parse(p.getString("published", null))
            val publishedEpisodes = published?.episodes.orEmpty().associateBy { it.key }.toMutableMap()
            val pc = SyncSnapshot.parse(target.readText(SyncFiles.PC))
            if (pc != null) state.update { it.copy(pcHeardAt = maxOf(it.pcHeardAt, pc.writtenAt)) }

            // 0. Show settings changed on the PC ("always add new episodes to Up Next") and shows
            // subscribed to there. First, so the rest already knows those shows.
            val appliedChanges = p.getStringSet("podcast_changes_done", null).orEmpty().toMutableSet()
            for (c in PlayerSync.dueChanges(pc, p.getLong("podcast_changes_at", 0), appliedChanges)) {
                // Subscribing needs the show's feed: if that fails it's tried again next time, for a few days.
                if (c.subscribe && runCatching { repo.subscribe(c.feedUrl) }.isFailure && now - c.at < PlayerSync.CHANGE_RETRY_MS) continue
                c.autoAdd?.let { db.podcasts().setAutoAdd(c.feedUrl, it) }
                appliedChanges += PlayerSync.changeId(c)
            }
            // Only the ones the PC still lists need remembering.
            if (pc != null) {
                val listed = pc.podcastChanges.map(PlayerSync::changeId).toSet()
                p.edit().putStringSet("podcast_changes_done", appliedChanges.filterTo(HashSet()) { it in listed }).apply()
            }

            val podcasts = db.podcasts().all()
            val byFeed = podcasts.associateBy { it.feedUrl }
            val cache = HashMap<String, EpisodeEntity?>()
            suspend fun find(feedUrl: String, guid: String): EpisodeEntity? {
                val k = PlayerSync.key(feedUrl, guid)
                return cache.getOrPut(k) { byFeed[feedUrl]?.let { pod -> db.episodes().find(pod.id, guid, "\u0000") } }
            }
            // An episode queued on the PC that the phone doesn't have yet (the PC read the feed
            // after the phone last did): read the show's feed now, or add it from what the PC knows.
            val refreshed = HashSet<String>()
            suspend fun findOrFetch(ep: SyncEpisode): EpisodeEntity? {
                find(ep.feedUrl, ep.guid)?.let { return it }
                val pod = byFeed[ep.feedUrl] ?: return null
                if (refreshed.add(ep.feedUrl)) {
                    runCatching { repo.refresh(pod) }
                    cache.clear()
                    find(ep.feedUrl, ep.guid)?.let { return it }
                }
                if (ep.audioUrl.isBlank()) return null
                db.episodes().insertAll(listOf(EpisodeEntity(
                    podcastId = pod.id, guid = ep.guid, title = ep.title, audioUrl = ep.audioUrl,
                    publishedAt = ep.publishedAt, durationSec = ep.durationMs?.let { it / 1000 },
                    imageUrl = ep.artworkUrl?.takeIf { it != pod.imageUrl },
                )))
                cache.remove(ep.key)
                return find(ep.feedUrl, ep.guid)
            }
            fun local(e: EpisodeEntity, pod: PodcastEntity): SyncEpisode {
                val k = PlayerSync.key(pod.feedUrl, e.guid)
                val s = toSync(e, pod, pod.title, e.imageUrl ?: pod.imageUrl, 0)
                return s.copy(updatedAt = PlayerSync.stamp(s, observed(e), publishedEpisodes[k], now))
            }

            // 1. The PC's newer episode states.
            var applied = 0
            if (pc != null) {
                for (r in pc.episodes) {
                    val e = find(r.feedUrl, r.guid) ?: continue
                    val pod = byFeed[r.feedUrl] ?: continue
                    val mine = local(e, pod)
                    if (PlayerSync.toApply(listOf(r)) { mine }.isEmpty()) continue
                    when {
                        r.played && !e.played -> {
                            db.episodes().setPlayed(listOf(e.id), true, r.updatedAt)
                            repo.finished(listOf(e.id))
                        }
                        !r.played && e.played -> {
                            db.episodes().setPlayed(listOf(e.id), false, null)
                            db.episodes().savePosition(e.id, r.positionMs, r.updatedAt)
                        }
                        else -> db.episodes().savePosition(e.id, r.positionMs, r.updatedAt)
                    }
                    // The player keeps its own place while the episode is loaded, so it's told too.
                    repo.movedElsewhere.emit(Repository.MovedElsewhere(e.id, if (r.played) 0 else r.positionMs, r.played))
                    // Recorded as already published, so it isn't sent back as the phone's own change.
                    publishedEpisodes[r.key] = mine.copy(positionMs = r.positionMs, played = r.played, updatedAt = r.updatedAt)
                    cache.remove(r.key)
                    applied++
                }
            }

            // 2. Up Next: the newer list wins.
            val queued = db.queue().observe().first()
            val keyOf = HashMap<Long, String>()
            queued.forEach { q -> byFeed.values.firstOrNull { it.id == q.episode.podcastId }?.let { keyOf[q.episode.id] = PlayerSync.key(it.feedUrl, q.episode.guid) } }
            var upKeys = queued.mapNotNull { keyOf[it.episode.id] }
            var upStamp = PlayerSync.upNextStamp(
                upKeys, published?.upNext, published?.upNextUpdatedAt ?: 0,
                PlayerSync.changeTime(p.getLong(UP_NEXT_CHANGED, 0), published?.writtenAt ?: 0, now),
            )
            var upNextTaken = false
            // The newer list wins, but keeps what the other side added, moved or removed since it was
            // last seen (PlayerSync.mergeUpNext), so an add on one device isn't lost to a reorder on the other.
            val pcSeen = p.getString("pc_up_next_seen", null)?.let { t -> runCatching { SyncFiles.json.decodeFromString(ListSerializer(String.serializer()), t) }.getOrNull() }
            if (pc != null) {
                val pcNewer = PlayerSync.takeUpNext(pc, upStamp)
                val merged = if (pcNewer) PlayerSync.mergeUpNext(pc.upNext, upKeys, published?.upNext, pcSeen)
                else PlayerSync.mergeUpNext(upKeys, pc.upNext, pcSeen, published?.upNext)
                if (merged != upKeys) {
                    val idOfKey = keyOf.entries.associate { (id, k) -> k to id }
                    val resolved = merged.mapNotNull { k ->
                        idOfKey[k]?.let { return@mapNotNull k to it }
                        val ep = pc.episode(k) ?: return@mapNotNull null
                        findOrFetch(ep)?.takeIf { !it.played }?.let { k to it.id }
                    }.distinctBy { it.second }
                    // That can take a while (a feed was read). What left Up Next here meanwhile stays out,
                    // and what was added, by hand or by the show's rules, stays in.
                    val idsNow = db.queue().ids()
                    val left = queued.map { it.episode.id }.toSet() - idsNow.toSet()
                    val order = resolved.filter { it.second !in left }
                    val added = idsNow.filter { id -> id !in idOfKey.values && order.none { it.second == id } }
                    val ids = order.map { it.second } + added
                    fromPc = ids
                    repo.setUpNextOrder(ids)
                    UpNextNews.between(upKeys, order.map { it.first })?.let { n -> state.update { it.copy(news = it.news?.plus(n) ?: n) } }
                    upKeys = order.map { it.first }
                    upStamp = if (merged == pc.upNext && order.size == resolved.size) pc.upNextUpdatedAt else now
                    upNextTaken = true
                } else if (pcNewer) upStamp = pc.upNextUpdatedAt
                p.edit().putString("pc_up_next_seen", SyncFiles.json.encodeToString(ListSerializer(String.serializer()), pc.upNext)).apply()
            }

            // 3. Listening on the PC goes into the phone's history (and so its stats).
            val takenAt = p.getLong("events_taken_at", 0)
            val fresh = PlayerSync.newEvents(pc, takenAt)
            if (fresh.isNotEmpty()) {
                val byKey = pc?.episodes.orEmpty().associateBy { it.key }
                val rows = fresh.mapNotNull { ev ->
                    val ep = byKey[ev.key] ?: return@mapNotNull null
                    // Fetched if the phone hasn't read that far in the feed yet: each event is only looked at once.
                    val e = findOrFetch(ep) ?: return@mapNotNull null
                    PlaybackEventEntity(
                        episodeId = e.id, type = ev.type, atMillis = ev.atMillis, positionMs = ev.positionMs,
                        toPositionMs = ev.toPositionMs, speed = ev.speed, output = AudioOutput.UNKNOWN.name, device = DEVICE,
                    )
                }
                // A restored backup can have them already.
                val have = rows.minOfOrNull { it.atMillis }?.let { db.events().since(it) }.orEmpty().map { Triple(it.episodeId, it.type, it.atMillis) }.toSet()
                val news = rows.filter { Triple(it.episodeId, it.type, it.atMillis) !in have }
                if (news.isNotEmpty()) db.events().insertAll(news)
                p.edit().putLong("events_taken_at", fresh.last().atMillis).apply()
            }

            // 4. Publish the phone's state.
            val settings = repo.settings.current()
            val queuedNow = db.queue().observe().first()
            val recent = db.episodes().touchedSince(now - PlayerSync.RECENT_MS, PlayerSync.MAX_EPISODES)
            val podById = podcasts.associateBy { it.id }
            val all = ArrayList<SyncEpisode>()
            val keyById = HashMap<Long, String>()
            for (q in queuedNow) {
                val pod = podById[q.episode.podcastId] ?: continue
                val current = db.episodes().get(q.episode.id) ?: q.episode
                all += local(current, pod).copy(artworkUrl = q.artworkUrl, podcastTitle = q.podcastTitle)
                keyById[q.episode.id] = all.last().key
            }
            for (r in recent) {
                val pod = podById[r.episode.podcastId] ?: continue
                all += local(r.episode, pod).copy(artworkUrl = r.artworkUrl, podcastTitle = r.podcastTitle)
                keyById[r.episode.id] = all.last().key
            }
            val upNow = queuedNow.mapNotNull { q -> podById[q.episode.podcastId]?.let { PlayerSync.key(it.feedUrl, q.episode.guid) } }
            val snapshot = SyncSnapshot(
                device = SyncFiles.DEVICE_PHONE,
                writtenAt = now,
                podcasts = podcasts.filter { it.isSubscribed }.sortedBy { it.title.lowercase() }
                    .map { SyncPodcast(it.feedUrl, it.title, it.author, it.imageUrl, it.speed, it.autoAddToUpNext) },
                upNext = upNow,
                upNextUpdatedAt = if (upNow == upKeys) upStamp else now,
                episodes = PlayerSync.pickEpisodes(all, upNow),
                defaultSpeed = settings.defaultSpeed,
                nowPlaying = repo.nowPlayingId?.let { id -> keyById[id] },
                seenUpNextAt = pc?.upNextUpdatedAt ?: published?.seenUpNextAt ?: 0,
            )
            val same = published != null && published.copy(writtenAt = 0, nowPlaying = null) == snapshot.copy(writtenAt = 0, nowPlaying = null)
            if (!same) target.write(SyncFiles.PHONE, snapshot.toJson().toByteArray())
            p.edit().putString("published", snapshot.toJson()).apply()
            lastSync.value = now
            p.edit().putLong("last_sync", now).apply()

            // 5. The whole listening history, so the PC can show the stats pages.
            runCatching { publishLog(target, db, p, now) }

            // 6. Transcripts of what's coming up, so the PC can show them too.
            runCatching {
                shareTranscripts(app, target, p, queuedNow.take(SyncFiles.SHARED_TRANSCRIPTS).mapNotNull { q ->
                    podById[q.episode.podcastId]?.let { pod -> q.episode to pod }
                })
            }

            // 7. Voices known by name, both ways: a host named on one device is known on the other.
            runCatching {
                val theirs = VoiceBook.parseAll(target.readText(SyncFiles.PC_VOICES)).orEmpty()
                val mine = VoiceBook.allToJson(repo.voiceNames.exchange(theirs, db.podcasts().all()))
                val sig = mine.hashCode().toString()
                if (sig != p.getString("voices_sig", null)) {
                    target.write(SyncFiles.PHONE_VOICES, mine.toByteArray())
                    p.edit().putString("voices_sig", sig).apply()
                }
            }

            // 8. Stars and clips, both ways.
            runCatching {
                shareMarks(app, Marks.parse(target.readText(SyncFiles.PC_MARKS)), { target.write(SyncFiles.PHONE_MARKS, it.toByteArray()) }) { feedUrl, guid, ep ->
                    find(feedUrl, guid) ?: ep?.let { findOrFetch(it) }
                }
            }
            Outcome(applied, fresh.size, upNextTaken)
        }
    }

    /**
     * Stars and clips from the PC come in here, and the phone's go out. The phone doesn't keep when a star was put on,
     * so it's compared with how things were after the last exchange (see [Marks.observe]).
     */
    internal suspend fun shareMarks(app: PodcastApp, theirs: Marks?, send: suspend (String) -> Unit, episode: suspend (feedUrl: String, guid: String, onThePc: SyncEpisode?) -> EpisodeEntity?) {
        val repo = app.repository
        val db = repo.db
        val now = System.currentTimeMillis()
        val file = File(app.filesDir, "marks.json")
        val before = file.takeIf { it.exists() }?.let { runCatching { Marks.parse(it.readText()) }.getOrNull() } ?: Marks.NONE
        val feeds = db.podcasts().all().associate { it.id to it.feedUrl }
        val stars = db.episodes().favourites().mapNotNull { w ->
            val e = w.episode
            val feed = feeds[e.podcastId] ?: return@mapNotNull null
            Star(
                PlayerSync.key(feed, e.guid), feed, e.guid, e.stars.coerceIn(1, 5), at = now, title = e.title, podcastTitle = w.podcastTitle, artworkUrl = w.artworkUrl,
                audioUrl = e.audioUrl, publishedAt = e.publishedAt, durationMs = e.durationSec?.let { it * 1000 },
            )
        }
        val rows = db.clips().all().associateBy { SharedClip.of(repo.clips.record(it), it.artworkUrl).id }
        val here = HashSet<String>()
        for (s in before.starred) if (episode(s.feedUrl, s.guid, null) != null) here += s.key
        val mine = before.observe(stars, rows.values.map { SharedClip.of(repo.clips.record(it), it.artworkUrl) }, now) { it in here }
        val all = mine.merge(theirs).tidy(now)
        for ((key, s) in all.stars) {
            if (s.stars == (mine.stars[key]?.stars ?: 0)) continue
            // One from the PC that the phone hasn't read yet is looked up in its show's feed.
            val wanted = if (s.on) SyncEpisode(key, s.feedUrl, s.guid, s.title, s.podcastTitle, s.audioUrl.orEmpty(), s.artworkUrl, s.publishedAt, s.durationMs) else null
            val e = episode(s.feedUrl, s.guid, wanted) ?: continue
            if (e.stars != s.stars) repo.setStars(e.id, s.stars)
        }
        for ((id, c) in all.clips) {
            val row = rows[id]
            when {
                c == mine.clips[id] -> {}
                c.deleted -> row?.let { repo.clips.delete(it) }
                row == null -> repo.clips.add(c, episode(c.clip.feedUrl, c.clip.episodeGuid, null)?.id)
                row.note != c.clip.note -> repo.clips.updateNote(row, c.clip.note.orEmpty())
            }
        }
        val text = all.toJson()
        // Only written down here once it's sent: if that fails, the next exchange sees the same changes again.
        if (text != file.takeIf { it.exists() }?.readText()) {
            send(text)
            file.writeText(text)
        }
    }

    /**
     * Shares the phone's finished transcripts of [upNext] as sync/transcripts/<key>.json (the PC
     * helper's result format, model "phone"), with the phone's ad marks and insights. Each is sent
     * once per version; ones that left Up Next are removed.
     */
    private suspend fun shareTranscripts(app: PodcastApp, target: DropboxTarget, p: android.content.SharedPreferences, upNext: List<Pair<EpisodeEntity, PodcastEntity>>) {
        val db = app.repository.db
        val store = app.repository.transcripts
        val sent = p.getString("shared_tx", "").orEmpty().split('\n').filter { it.contains('=') }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        val now = HashMap<String, String>()
        for ((e, pod) in upNext) {
            val t = db.transcripts().get(e.id)?.takeIf { it.status == TranscriptStatus.DONE } ?: continue
            val key = PlayerSync.key(pod.feedUrl, e.guid)
            val sig = "${t.updatedAt}:${t.segmentCount}"
            now[key] = sig
            if (sent[key] == sig) continue
            val segments = store.segments(e.id)
            if (segments.isEmpty()) continue
            val onFile = TranscriptSource.matchesFile(t.source)
            val insight = db.insights().observe(e.id).first()
            val result = PcResult(
                key = key, feedUrl = pod.feedUrl, guid = e.guid,
                audioBytes = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE }?.length() ?: 0,
                model = "phone · " + (t.source ?: "transcript"), createdAt = t.updatedAt,
                segments = segments.map { PcSegment(it.startMs, it.endMs, it.text) },
                // Ad times belong to the phone's file; the PC only uses them when its copy is the same size.
                ads = if (onFile) store.ads(e.id).map { PcAd(it.startMs, it.endMs, LlmPass.KIND_SPONSOR, it.confidence) } else null,
                chapters = insight?.let { AutoChapters.decode(it.chaptersJson) }?.takeIf { it.isNotEmpty() && onFile },
                summary = insight?.summary,
                people = app.repository.voiceNames.people(e.id),
            )
            target.write(SyncFiles.transcript(key), result.toJson().toByteArray())
            p.edit().putString("shared_tx", (sent + now).entries.joinToString("\n") { "${it.key}=${it.value}" }).apply()
        }
        for (gone in sent.keys - now.keys) runCatching { target.delete(SyncFiles.transcript(gone)) }
        p.edit().putString("shared_tx", now.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply()
    }

    /** Uploads sync/listening-log.json.gz when the history changed, at most every 20 minutes. */
    private suspend fun publishLog(target: DropboxTarget, db: AppDatabase, p: android.content.SharedPreferences, now: Long) {
        if (now - p.getLong("log_at", 0) < ListeningLog.MIN_INTERVAL_MS) return
        val events = db.events().all().mapNotNull { it.toModel() }
        val episodes = db.stats().episodes()
        val sig = ListeningLog.signature(events, episodes.size)
        if (sig == p.getString("log_sig", null)) return
        val log = ListeningLog(
            writtenAt = now,
            episodes = episodes.map { r ->
                LogEpisode(r.id, r.podcastId, r.podcastTitle, r.title, r.durationSec?.let { it * 1000 }, r.publishedAt, r.played, r.favourite, r.guid, r.feedUrl)
            },
            events = events,
        )
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(log.toJson().toByteArray()) } }.toByteArray()
        target.write(ListeningLog.PATH, zipped)
        p.edit().putLong("log_at", now).putString("log_sig", sig).apply()
    }

    fun lastSyncAt(context: Context): Long = lastSync.value.takeIf { it > 0 } ?: prefs(context).getLong("last_sync", 0)

    /** The phone's own time for the episode's last change. */
    private fun observed(e: EpisodeEntity): Long = maxOf(e.lastPlayedAt ?: 0, e.playedAt ?: 0)

    private fun toSync(e: EpisodeEntity, pod: PodcastEntity, podcastTitle: String, artwork: String?, updatedAt: Long) = SyncEpisode(
        key = PlayerSync.key(pod.feedUrl, e.guid),
        feedUrl = pod.feedUrl,
        guid = e.guid,
        title = e.title,
        podcastTitle = podcastTitle,
        audioUrl = e.audioUrl,
        artworkUrl = artwork,
        publishedAt = e.publishedAt,
        durationMs = e.durationSec?.let { it * 1000 },
        positionMs = if (e.played) 0 else e.positionMs,
        played = e.played,
        favourite = e.favourite,
        stars = e.stars,
        updatedAt = updatedAt,
    )
}
