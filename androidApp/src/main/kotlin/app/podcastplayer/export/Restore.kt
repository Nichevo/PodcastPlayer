package app.podcastplayer.export

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.podcastplayer.BuildConfig
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.export.BackupEntry
import app.podcastplayer.core.export.BackupEpisode
import app.podcastplayer.core.export.BackupEvent
import app.podcastplayer.core.export.BackupPlaylist
import app.podcastplayer.core.export.BackupShow
import app.podcastplayer.core.export.Backups
import app.podcastplayer.core.export.EpisodePlace
import app.podcastplayer.core.export.PhoneBackup
import app.podcastplayer.core.export.RestoreParts
import app.podcastplayer.core.export.Restored
import app.podcastplayer.core.export.ShowSettings
import app.podcastplayer.core.playback.DeviceVolumes
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.ClipEntity
import app.podcastplayer.data.EpisodeArchiveEntity
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.PlaybackEventEntity
import app.podcastplayer.data.PlaylistEntity
import app.podcastplayer.data.PlaylistEntry
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.data.QueueEntry
import app.podcastplayer.data.Repository
import app.podcastplayer.data.isSubscribed
import app.podcastplayer.download.Downloads
import app.podcastplayer.transcribe.Transcription
import app.podcastplayer.transcribe.WhisperModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Makes the phone's backup, and brings one back: on a new phone, or when something went wrong. */
class PhoneBackups(private val context: Context, private val repo: Repository) {
    private val db get() = repo.db

    /** Tells this phone's backups from another's: four letters and digits, made up once. */
    val phone: String
        get() {
            val p = context.getSharedPreferences("backups", Context.MODE_PRIVATE)
            return p.getString("phone", null) ?: "%04x".format(java.security.SecureRandom().nextInt(0x10000)).also { p.edit().putString("phone", it).apply() }
        }

    suspend fun make(now: Long = System.currentTimeMillis()): PhoneBackup = withContext(Dispatchers.IO) {
        db.withTransaction {
            val podcasts = db.podcasts().all()
            val shows = podcasts.mapTo(ArrayList()) { BackupShow(it.feedUrl, it.title, it.author, it.imageUrl, it.subscribedAt, it.settings()) }
            val showOf = podcasts.withIndex().associateTo(HashMap()) { (i, p) -> p.id to i }
            val showAt = podcasts.withIndex().associateTo(HashMap()) { (i, p) -> p.feedUrl to i }
            val queue = db.queue().entries().sortedBy { it.position }
            val playlists = db.playlists().all()
            val lists = playlists.associate { it.id to db.playlists().entries(it.id) }
            val events = db.events().all()

            val known = db.stats().episodesWithState().associateBy { it.id }
            val more = (queue.map { it.episodeId } + lists.values.flatten().map { it.episodeId } + events.map { it.episodeId }).toSet() - known.keys
            val rows = known.values + more.chunked(500).flatMap { ids -> db.episodes().withPodcastByIds(ids).map { it.episode } }
            val episodes = ArrayList<BackupEpisode>()
            val episodeAt = HashMap<Long, Int>()
            for (e in rows) {
                val show = showOf[e.podcastId] ?: continue
                episodeAt[e.id] = episodes.size
                episodes += BackupEpisode(show, e.guid, e.title, e.audioUrl, e.publishedAt, e.durationSec, e.imageUrl, e.place())
            }
            // Of shows that were unsubscribed: only what the stats need.
            for (a in db.stats().archived()) {
                if (a.episodeId in episodeAt) continue
                val show = showAt.getOrPut(a.feedUrl) { shows += BackupShow(a.feedUrl, a.podcastTitle); shows.lastIndex }
                episodeAt[a.episodeId] = episodes.size
                episodes += BackupEpisode(show, a.guid, a.title, "", a.publishedAt, a.durationSec, null, EpisodePlace(played = a.played, favourite = a.favourite))
            }

            val listAt = playlists.withIndex().associate { (i, p) -> p.id to i.toLong() }
            val settings = repo.settings.current()
            PhoneBackup(
                createdAt = now,
                appVersion = BuildConfig.VERSION_NAME,
                shows = shows,
                episodes = episodes,
                upNext = queue.mapNotNull { q -> episodeAt[q.episodeId]?.let { BackupEntry(it, q.source, q.expiresAt) } },
                playlists = playlists.map { p ->
                    val query = if (p.smart) repo.queryOf(p).let { q -> q.copy(conditions = q.conditions.copy(podcastIds = q.conditions.podcastIds.mapNotNull { showOf[it]?.toLong() })) } else null
                    BackupPlaylist(p.name, query, p.download, lists[p.id].orEmpty().mapNotNull { x -> episodeAt[x.episodeId]?.let { BackupEntry(it, x.source, x.expiresAt) } })
                },
                rules = db.rules().all().map(repo::ruleOf).mapNotNull { r -> Backups.moved(r, { showOf[it]?.toLong() }, { listAt[it] })?.copy(id = 0) },
                clips = db.clips().all().map { repo.clips.record(it) },
                events = events.mapNotNull { e -> episodeAt[e.episodeId]?.let { BackupEvent(it, e.type, e.atMillis, e.positionMs, e.toPositionMs, e.speed, e.output, e.device) } },
                settings = repo.settings.backup(),
                swipePlaylist = playlists.firstOrNull { it.id == settings.swipePlaylistId }?.name,
                volumes = repo.deviceVolumes.current.encode(),
            )
        }
    }

    /** The backups in the export's folder or Dropbox, newest first. */
    suspend fun list(target: ExportTarget): List<String> = Backups.newestFirst(target.list(Backups.FOLDER))

    suspend fun read(target: ExportTarget, path: String): PhoneBackup = read(target.readText(path) ?: throw IOException("That backup isn't there any more"))

    suspend fun read(file: Uri): PhoneBackup = withContext(Dispatchers.IO) {
        read(context.contentResolver.openInputStream(file)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: throw IOException("Couldn't open the file"))
    }

    private suspend fun read(text: String): PhoneBackup = withContext(Dispatchers.Default) { PhoneBackup.parse(text) } ?: throw IOException("This isn't a backup this version can read")

    /**
     * Adds what [b] has and this phone doesn't. Nothing here is removed, and all of it happens or
     * nothing does. Feeds are read afterwards, by [settle].
     */
    suspend fun restore(b: PhoneBackup, parts: RestoreParts): Restored = withContext(Dispatchers.IO) {
        val done = repo.holdingLists { db.withTransaction { Restoring(b, parts).run() } }
        if (parts.settings) {
            try { repo.settings.restore(b.settings) } catch (e: ClassCastException) { throw IOException("The settings in this backup can't be used here. The rest is restored.", e) }
            b.swipePlaylist?.let { name -> db.playlists().all().firstOrNull { !it.smart && it.name == name } }?.let { p -> repo.settings.update { it.copy(swipePlaylistId = p.id) } }
            b.volumes?.let { v -> repo.deviceVolumes.update { mine -> DeviceVolumes(mine.entries + DeviceVolumes.decode(v).entries) } }
        }
        done
    }

    /** Sets everything going that follows from a restore: feeds, downloads, transcripts. */
    suspend fun settle(parts: RestoreParts) {
        Downloads.syncNow(context)
        if (!parts.settings) return
        val s = repo.settings.current()
        Exports.schedule(context, s.export)
        val model = WhisperModels.byId(s.whisperModel)
        if (s.onDeviceTranscription && !WhisperModelStore.isInstalled(context, model)) WhisperModelStore.download(context, model)
        Transcription.settingsChanged(context)
        Downloads.rulesChanged(context.applicationContext as PodcastApp)
    }

    private inner class Restoring(val b: PhoneBackup, val parts: RestoreParts) {
        private val shows = HashMap<Int, PodcastEntity>()
        private val episodes = HashMap<Int, Long>()
        private var newShows = 0
        private var queued = 0
        private var lists = 0
        private var rules = 0
        private var placed = 0
        private var clips = 0
        private var events = 0

        suspend fun run(): Restored {
            for ((i, s) in b.shows.withIndex()) {
                val here = db.podcasts().byFeedUrl(s.feedUrl)
                if (parts.podcasts && s.subscribedAt > 0) subscribe(i, s, here) else if (here != null) shows[i] = here
            }
            val before = HashMap<Int, EpisodeEntity>()
            for ((i, e) in b.episodes.withIndex()) shows[e.show]?.let { p -> db.episodes().find(p.id, e.guid, "\u0000")?.let { before[i] = it; episodes[i] = it.id } }

            if (parts.episodes) {
                for ((i, e) in b.episodes.withIndex()) {
                    val mine = before[i]
                    // The player keeps the place of what it has loaded.
                    if (mine != null && mine.id == repo.nowPlayingId) continue
                    val was = mine?.place() ?: EpisodePlace()
                    val now = was.with(e.place)
                    if (now == was) continue
                    val id = episode(i, orShow = false) ?: continue
                    db.episodes().setPlace(id, now.played, now.playedAt, now.lastPlayedAt, now.positionMs, now.given)
                    placed++
                }
                clips()
            }
            if (parts.lists) lists()
            if (parts.stats) events()
            return Restored(newShows, queued, lists, rules, placed, clips, events)
        }

        private suspend fun subscribe(i: Int, s: BackupShow, here: PodcastEntity?) {
            val row = when {
                here == null -> PodcastEntity(feedUrl = s.feedUrl, title = s.title, author = s.author, imageUrl = s.imageUrl, subscribedAt = s.subscribedAt).with(s.settings)
                // Never read as a subscription: its other episodes come with the next look at the feed.
                !here.isSubscribed -> here.copy(subscribedAt = s.subscribedAt, lastRefreshedAt = 0).with(s.settings)
                else -> here.with(here.settings().filledFrom(s.settings))
            }
            shows[i] = if (here == null) row.copy(id = db.podcasts().insert(row)) else row.also { if (it != here) db.podcasts().update(it) }
            if (here?.isSubscribed != true) newShows++
        }

        /** The backup's episode [i] on this phone, added from what the backup knows if it isn't here yet. */
        private suspend fun episode(i: Int, orShow: Boolean): Long? {
            episodes[i]?.let { return it }
            val e = b.episodes[i]
            if (e.audioUrl.isEmpty()) return null
            val show = shows[e.show] ?: run {
                if (!orShow) return null
                // Kept for its episodes only, like one picked from guest search.
                val s = b.shows[e.show]
                val row = PodcastEntity(feedUrl = s.feedUrl, title = s.title, author = s.author, imageUrl = s.imageUrl, subscribedAt = 0)
                row.copy(id = db.podcasts().insert(row)).also { shows[e.show] = it }
            }
            val row = EpisodeEntity(podcastId = show.id, guid = e.guid, title = e.title, audioUrl = e.audioUrl, publishedAt = e.publishedAt, durationSec = e.durationSec, imageUrl = e.imageUrl)
            return db.episodes().insertAll(listOf(row)).first().takeIf { it > 0 }?.also { episodes[i] = it }
        }

        /** Entries that can go into a list: here, and not played. */
        private suspend fun open(entries: List<BackupEntry>): List<Pair<Long, BackupEntry>> {
            val ids = entries.mapNotNull { x -> episode(x.episode, orShow = true)?.let { it to x } }
            val played = ids.map { it.first }.chunked(500).flatMap { db.episodes().factsFor(it) }.filter { it.played }.map { it.id }.toSet()
            return ids.filter { it.first !in played }
        }

        private suspend fun lists() {
            val queue = db.queue().entries().sortedBy { it.position }
            val add = open(b.upNext)
            val order = Backups.added(queue.map { it.episodeId }, add.map { it.first })
            queued = order.size - queue.size
            if (queued > 0) db.queue().replace(order, add.associate { (id, x) -> id to QueueEntry(id, 0, x.source, x.expiresAt) } + queue.associateBy { it.episodeId })

            val here = db.playlists().all()
            var position = (here.maxOfOrNull { it.position } ?: -1) + 1
            val ids = HashMap<Long, Long>()
            for ((i, p) in b.playlists.withIndex()) {
                val query = p.query?.let { q -> q.copy(conditions = Backups.moved(q.conditions) { shows[it.toInt()]?.id } ?: return@let null) }
                if (p.query != null && query == null) continue
                val mine = here.firstOrNull { it.name == p.name && it.smart == (query != null) }
                val id = mine?.id ?: db.playlists().insert(PlaylistEntity(name = p.name, smart = query != null, queryJson = query?.let(repo::encodeQuery), download = p.download, position = position++))
                ids[i.toLong()] = id
                val old = db.playlists().entries(id)
                val more = open(p.entries)
                val all = Backups.added(old.map { it.episodeId }, more.map { it.first })
                if (all.size > old.size) db.playlists().replaceEntries(id, all, more.associate { (e, x) -> e to PlaylistEntry(id, e, 0, x.source, x.expiresAt) } + old.associateBy { it.episodeId })
                if (mine == null || all.size > old.size) lists++
            }
            val names = db.rules().all().map { it.name }.toSet()
            for (r in b.rules) {
                if (r.name in names) continue
                repo.saveRule(Backups.moved(r, { shows[it.toInt()]?.id }, ids::get)?.copy(id = 0) ?: continue)
                rules++
            }
        }

        private suspend fun clips() {
            val have = db.clips().all().map { listOf(it.feedUrl, it.episodeGuid, it.startMs, it.endMs) }.toSet()
            val at = HashMap<Pair<String, String>, Int>()
            b.episodes.forEachIndexed { i, e -> at[b.shows[e.show].feedUrl to e.guid] = i }
            val images = b.shows.associate { it.feedUrl to it.imageUrl }
            for (c in b.clips) {
                if (listOf(c.feedUrl, c.episodeGuid, c.startMs, c.endMs) in have) continue
                // Clips outlive their episodes, so one without is fine.
                val id = at[c.feedUrl to c.episodeGuid]?.let { episode(it, orShow = false) } ?: db.podcasts().byFeedUrl(c.feedUrl)?.let { db.episodes().find(it.id, c.episodeGuid, "\u0000")?.id } ?: 0
                db.clips().insert(
                    ClipEntity(
                        episodeId = id, startMs = c.startMs, endMs = c.endMs, text = c.text, note = c.note, createdAt = c.createdAtMillis, podcastTitle = c.podcastTitle,
                        episodeTitle = c.episodeTitle, episodeGuid = c.episodeGuid, feedUrl = c.feedUrl, episodeLink = c.episodeUrl, artworkUrl = images[c.feedUrl],
                    )
                )
                clips++
            }
        }

        private suspend fun events() {
            val archive = db.stats().archived()
            val kept = archive.associateBy { it.feedUrl to it.guid }
            // An episode that's back has its history under the name it had while it was gone.
            var next = minOf(archive.minOfOrNull { it.episodeId } ?: 0, 0) - 1
            val new = ArrayList<EpisodeArchiveEntity>()
            val ids = HashMap<Int, Long>()
            for (i in b.events.map { it.e }.toSet()) {
                val e = b.episodes[i]
                val s = b.shows[e.show]
                val old = kept[s.feedUrl to e.guid]
                val live = episode(i, orShow = false)
                if (live != null && old != null && old.episodeId != live) { db.events().move(old.episodeId, live); db.stats().unarchive(old.episodeId) }
                ids[i] = live ?: old?.episodeId ?: next--.also {
                    new += EpisodeArchiveEntity(it, s.title, s.feedUrl, e.title, e.guid, e.durationSec, e.publishedAt, e.place.played, e.place.favourite)
                }
            }
            if (new.isNotEmpty()) db.stats().archive(new)
            val have = db.events().all().mapTo(HashSet()) { Triple(it.episodeId, it.type, it.atMillis) }
            val add = b.events.mapNotNull { e ->
                val id = ids.getValue(e.e)
                if (!have.add(Triple(id, e.t, e.at))) null
                else PlaybackEventEntity(episodeId = id, type = e.t, atMillis = e.at, positionMs = e.p, toPositionMs = e.to, speed = e.s, output = e.o, device = e.d)
            }
            add.chunked(2_000).forEach { db.events().insertAll(it) }
            events = add.size
        }
    }
}

private fun EpisodeEntity.place() = EpisodePlace(played, playedAt, lastPlayedAt, positionMs, favourite, stars)

private fun PodcastEntity.settings() =
    ShowSettings(autoDownload, networkOverride, keepLatest, speed, autoAddToUpNext, trimIntroSec, trimOutroSec, expireAfterDays, autoSkipAds, folder, notifyNew)

private fun PodcastEntity.with(s: ShowSettings) = copy(
    autoDownload = s.autoDownload, networkOverride = s.networkOverride, keepLatest = s.keepLatest, speed = s.speed, autoAddToUpNext = s.autoAddToUpNext,
    trimIntroSec = s.trimIntroSec, trimOutroSec = s.trimOutroSec, expireAfterDays = s.expireAfterDays, autoSkipAds = s.autoSkipAds, folder = s.folder, notifyNew = s.notifyNew,
)
