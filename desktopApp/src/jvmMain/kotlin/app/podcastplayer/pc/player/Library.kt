package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.sync.PlayerSync
import app.podcastplayer.core.sync.PodcastChange
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncEvent
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.sync.SyncPodcast
import app.podcastplayer.core.sync.SyncSnapshot
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** Everything the PC player keeps between runs. */
@Serializable
data class LibraryData(
    /** The phone's last snapshot: subscriptions, default speed. */
    val phone: SyncSnapshot? = null,
    /** Episodes the PC knows, with the PC's view of their state. */
    val episodes: Map<String, SyncEpisode> = emptyMap(),
    val upNext: List<String> = emptyList(),
    val upNextUpdatedAt: Long = 0,
    val events: List<SyncEvent> = emptyList(),
    /** writtenAt of the last snapshot this PC published. */
    val publishedAt: Long = 0,
    val publishedHash: Int = 0,
    /** Up Next as last published here: what the phone has seen of the PC's list. */
    val publishedUpNext: List<String>? = null,
    val nowPlaying: String? = null,
    /** Show settings changed here, until the phone's snapshot shows them. */
    val podcastChanges: List<PodcastChange> = emptyList(),
) {
    /** The phone's shows, with settings changed here and not yet confirmed by the phone. */
    val podcasts: List<SyncPodcast> get() {
        val phoneShows = phone?.podcasts.orEmpty()
        val shown = phoneShows.map { p ->
            podcastChanges.lastOrNull { it.feedUrl == p.feedUrl }?.autoAdd?.let { p.copy(autoAdd = it) } ?: p
        }
        // Shows subscribed to here that the phone hasn't picked up yet.
        val added = podcastChanges.filter { c -> c.subscribe && phoneShows.none { it.feedUrl == c.feedUrl } }
            .map { c -> SyncPodcast(c.feedUrl, c.title ?: c.feedUrl, artworkUrl = c.artworkUrl, autoAdd = c.autoAdd ?: false) }
        return (shown + added).sortedBy { it.title.lowercase() }
    }
    fun queue(): List<SyncEpisode> = upNext.mapNotNull { episodes[it] }
}

/**
 * The PC player's library: what the phone shared, plus the PC's own listening. All changes go
 * through here, are saved to disk at once and are sent to the phone by [sync].
 */
class Library(private val file: File = File(AppFiles.dir, "library.json")) {
    private val _data = MutableStateFlow(load())
    val data: StateFlow<LibraryData> = _data

    private fun load(): LibraryData =
        runCatching { SyncFiles.json.decodeFromString(LibraryData.serializer(), file.readText()) }.getOrDefault(LibraryData())

    @Synchronized
    private fun change(block: (LibraryData) -> LibraryData) {
        val next = block(_data.value)
        if (next == _data.value) return
        _data.value = next
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(LibraryData.serializer(), next)) }
    }

    fun episode(key: String): SyncEpisode? = _data.value.episodes[key]

    /** Speed for an episode: its podcast's, else the phone's default. */
    fun speedFor(e: SyncEpisode): Float =
        _data.value.podcasts.firstOrNull { it.feedUrl == e.feedUrl }?.speed ?: _data.value.phone?.defaultSpeed ?: 1f

    fun savePosition(key: String, positionMs: Long) = change { d ->
        val e = d.episodes[key] ?: return@change d
        if (e.positionMs == positionMs && !e.played) d
        else d.copy(episodes = d.episodes + (key to e.copy(positionMs = positionMs, played = false, updatedAt = System.currentTimeMillis())))
    }

    fun markPlayed(key: String, played: Boolean) = change { d ->
        val e = d.episodes[key] ?: return@change d
        val now = System.currentTimeMillis()
        val eps = d.episodes + (key to e.copy(played = played, positionMs = 0, updatedAt = now))
        if (played && key in d.upNext) d.copy(episodes = eps, upNext = d.upNext - key, upNextUpdatedAt = now)
        else d.copy(episodes = eps)
    }

    /** Back to the start and unplayed, for listening again (no "marked unplayed" event, so the earlier finish stays in the stats). */
    fun listenAgain(key: String) = change { d ->
        val e = d.episodes[key] ?: return@change d
        d.copy(episodes = d.episodes + (key to e.copy(played = false, positionMs = 0, updatedAt = System.currentTimeMillis())))
    }

    /** Adds an episode the library doesn't know yet (played from New, a show page or the stats). */
    fun remember(e: SyncEpisode) = change { d -> if (d.episodes.containsKey(e.key)) d else d.copy(episodes = d.episodes + (e.key to e)) }

    /** Turns "always add new episodes to Up Next" on or off for a show; the phone applies it. */
    fun setAutoAdd(feedUrl: String, on: Boolean) = podcastChange(PodcastChange(feedUrl, autoAdd = on, at = System.currentTimeMillis()))

    /** Subscribes to a show found on Discover; the phone subscribes too, the next time it syncs. */
    fun subscribe(feedUrl: String, title: String, artworkUrl: String?) =
        podcastChange(PodcastChange(feedUrl, at = System.currentTimeMillis(), subscribe = true, title = title, artworkUrl = artworkUrl))

    fun subscribed(feedUrl: String): Boolean = _data.value.podcasts.any { it.feedUrl == feedUrl }

    private fun podcastChange(c: PodcastChange) = change { d ->
        val earlier = d.podcastChanges.lastOrNull { it.feedUrl == c.feedUrl }
        d.copy(podcastChanges = d.podcastChanges.filter { it.feedUrl != c.feedUrl } + c.after(earlier))
    }

    fun autoAdd(feedUrl: String): Boolean = _data.value.podcasts.firstOrNull { it.feedUrl == feedUrl }?.autoAdd ?: false

    fun setNowPlaying(key: String?) = change { it.copy(nowPlaying = key) }

    /**
     * Adds to Up Next: at the top (after the playing one, here or on the phone) or the end. A played
     * episode is there to hear again, so it's unplayed from here on; the phone leaves played ones out.
     */
    fun addToUpNext(e: SyncEpisode, next: Boolean) = change { d ->
        val now = System.currentTimeMillis()
        val known = d.episodes[e.key] ?: e
        val eps = d.episodes + (e.key to if (known.played) known.copy(played = false, positionMs = 0, updatedAt = now) else known)
        val rest = d.upNext - e.key
        val list = if (next) {
            val playing = d.nowPlaying?.takeIf { it in rest } ?: d.phone?.nowPlaying?.takeIf { it == rest.firstOrNull() }
            val at = playing?.let { rest.indexOf(it) + 1 } ?: 0
            rest.toMutableList().apply { add(at.coerceIn(0, size), e.key) }
        } else rest + e.key
        d.copy(episodes = eps, upNext = list, upNextUpdatedAt = now)
    }

    fun removeFromUpNext(key: String) = change { d ->
        if (key !in d.upNext) d else d.copy(upNext = d.upNext - key, upNextUpdatedAt = System.currentTimeMillis())
    }

    fun moveInUpNext(key: String, by: Int) = change { d ->
        val i = d.upNext.indexOf(key)
        if (i < 0) return@change d
        val j = (i + by).coerceIn(0, d.upNext.lastIndex)
        if (i == j) return@change d
        val l = d.upNext.toMutableList().apply { removeAt(i); add(j, key) }
        d.copy(upNext = l, upNextUpdatedAt = System.currentTimeMillis())
    }

    /** Puts the playing episode at the top of Up Next, like the phone does. */
    fun pinToTop(key: String) = change { d ->
        if (key !in d.upNext || d.upNext.firstOrNull() == key) d
        else d.copy(upNext = listOf(key) + (d.upNext - key), upNextUpdatedAt = System.currentTimeMillis())
    }

    fun log(key: String, type: String, positionMs: Long, toPositionMs: Long? = null, speed: Float = 1f) = change { d ->
        d.copy(events = PlayerSync.trimEvents(d.events + SyncEvent(key, type, System.currentTimeMillis(), positionMs, toPositionMs, speed)))
    }

    /** A feed episode as the library keeps it (state from the library when known). */
    fun fromFeed(p: SyncPodcast, e: ParsedEpisode): SyncEpisode {
        val key = PcFiles.key(p.feedUrl, e.guid)
        return _data.value.episodes[key] ?: SyncEpisode(
            key = key, feedUrl = p.feedUrl, guid = e.guid, title = e.title, podcastTitle = p.title,
            audioUrl = e.audioUrl, artworkUrl = e.imageUrl ?: p.artworkUrl, publishedAt = e.publishedAtMillis ?: 0,
            durationMs = e.durationSeconds?.let { it * 1000 },
        )
    }

    /**
     * Takes the phone's newer states and Up Next, then publishes the PC's. [playing] is left
     * alone while it plays, so the phone can't pull it back mid-listen.
     */
    fun sync(dropbox: Dropbox, playing: String?): String? {
        val phone = SyncSnapshot.parse(dropbox.readText(SyncFiles.PHONE))
        val now = System.currentTimeMillis()
        if (phone != null) change { d ->
            val eps = d.episodes.toMutableMap()
            for (r in phone.episodes) {
                val mine = eps[r.key]
                if (mine == null) { eps[r.key] = r; continue }
                // Titles, links and artwork always follow the phone; the state only when newer.
                val meta = mine.copy(title = r.title, podcastTitle = r.podcastTitle, audioUrl = r.audioUrl.ifBlank { mine.audioUrl },
                    artworkUrl = r.artworkUrl ?: mine.artworkUrl, durationMs = r.durationMs ?: mine.durationMs, favourite = r.favourite)
                eps[r.key] = if (r.key != playing && PlayerSync.toApply(listOf(r)) { mine }.isNotEmpty())
                    meta.copy(positionMs = r.positionMs, played = r.played, updatedAt = r.updatedAt) else meta
            }
            // The newer list wins, keeping the other side's own adds, moves and removals (PlayerSync.mergeUpNext).
            val takeUp = PlayerSync.takeUpNext(phone, d.upNextUpdatedAt)
            val phoneUp = phone.upNext.filter { it in eps }
            val phoneBefore = d.phone?.upNext?.filter { it in eps }
            val merged = if (takeUp) PlayerSync.mergeUpNext(phoneUp, d.upNext, d.publishedUpNext, phoneBefore)
            else PlayerSync.mergeUpNext(d.upNext, phoneUp, phoneBefore, d.publishedUpNext)
            val upStamp = when {
                takeUp && merged == phoneUp -> phone.upNextUpdatedAt
                !takeUp && merged == d.upNext -> d.upNextUpdatedAt
                else -> now
            }
            // A change the phone now shows (and older than its snapshot) is done.
            val pending = d.podcastChanges.filterNot { c ->
                phone.writtenAt > c.at && c.doneIn(phone.podcasts)
            }
            d.copy(
                podcastChanges = pending,
                phone = phone.copy(episodes = emptyList()),
                episodes = eps,
                upNext = merged,
                upNextUpdatedAt = upStamp,
            )
        }
        val d = _data.value
        val mine = d.episodes.values.filter { it.updatedAt > 0 || it.key in d.upNext }
        val snapshot = SyncSnapshot(
            device = SyncFiles.DEVICE_PC, writtenAt = now, upNext = d.upNext, upNextUpdatedAt = d.upNextUpdatedAt,
            episodes = PlayerSync.pickEpisodes(mine, d.upNext), events = d.events, nowPlaying = playing,
            podcastChanges = d.podcastChanges,
        )
        val hash = snapshot.copy(writtenAt = 0).hashCode()
        if (hash != d.publishedHash) {
            dropbox.write(SyncFiles.PC, snapshot.toJson())
            change { it.copy(publishedAt = now, publishedHash = hash, publishedUpNext = d.upNext) }
        }
        return phone?.let { "ok" }
    }
}
