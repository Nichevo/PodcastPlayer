package app.podcastplayer.core.sync

import app.podcastplayer.core.pc.PcFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The phone and the PC player keep one listening life between them through two files in the
 * Dropbox app folder. Each device writes only its own snapshot and reads the other's:
 *
 * - `sync/phone.json`: the phone's subscriptions, Up Next, recent episode states.
 * - `sync/pc.json`: the PC's Up Next, episode states and listening events.
 *
 * Every episode state and the Up Next list carry the time they last changed on that device,
 * and the newer one wins. Listening events from the PC are copied into the phone's history,
 * so stats count PC listening too. Episodes are matched by [PcFiles.key] (feed URL + guid).
 */
object SyncFiles {
    const val FOLDER = "sync/"
    const val PHONE = FOLDER + "phone.json"
    const val PC = FOLDER + "pc.json"
    /** Each side's saved voices by show (VoiceBook), so a voice named on one is known on the other. */
    const val PHONE_VOICES = FOLDER + "voices-phone.json"
    const val PC_VOICES = FOLDER + "voices-pc.json"
    /** Each side's starred episodes and clips ([Marks]). */
    const val PHONE_MARKS = FOLDER + "marks-phone.json"
    const val PC_MARKS = FOLDER + "marks-pc.json"
    /** The phone's transcripts of Up Next episodes, for the PC's transcript pane (PcResult format). */
    const val TRANSCRIPTS = FOLDER + "transcripts/"
    fun transcript(key: String) = "$TRANSCRIPTS$key.json"
    /** How many Up Next episodes get their transcript shared. */
    const val SHARED_TRANSCRIPTS = 25

    const val DEVICE_PHONE = "phone"
    const val DEVICE_PC = "pc"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
}

@Serializable
data class SyncPodcast(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val artworkUrl: String? = null,
    /** The podcast's own speed; null = the default. */
    val speed: Float? = null,
    /** New episodes go into Up Next by themselves (the phone adds them when it refreshes feeds). */
    val autoAdd: Boolean = false,
)

/**
 * A show change made on the PC, for the phone to apply (newest [at] wins): subscribing to a show
 * found on the PC's Discover page, and "always add new episodes to Up Next".
 */
@Serializable
data class PodcastChange(
    val feedUrl: String,
    /** null = leave the setting as it is. */
    val autoAdd: Boolean? = null,
    val at: Long,
    /** Subscribe the phone to this show. */
    val subscribe: Boolean = false,
    /** For showing the show on the PC until the phone has it. */
    val title: String? = null,
    val artworkUrl: String? = null,
) {
    /** True once the phone's [podcasts] show this change. */
    fun doneIn(podcasts: List<SyncPodcast>): Boolean {
        val p = podcasts.firstOrNull { it.feedUrl == feedUrl } ?: return false
        return autoAdd == null || p.autoAdd == autoAdd
    }

    /** This change on top of an earlier one for the same show. */
    fun after(earlier: PodcastChange?): PodcastChange =
        if (earlier == null) this
        else copy(
            autoAdd = autoAdd ?: earlier.autoAdd,
            subscribe = subscribe || earlier.subscribe,
            title = title ?: earlier.title,
            artworkUrl = artworkUrl ?: earlier.artworkUrl,
        )
}

@Serializable
data class SyncEpisode(
    val key: String,
    val feedUrl: String,
    val guid: String,
    val title: String,
    val podcastTitle: String = "",
    val audioUrl: String = "",
    val artworkUrl: String? = null,
    val publishedAt: Long = 0,
    val durationMs: Long? = null,
    val positionMs: Long = 0,
    val played: Boolean = false,
    val favourite: Boolean = false,
    /** How many stars, 1 to 5; 0 from an app that only knew [favourite]. */
    val stars: Int = 0,
    /** When this device last changed the position or played state. */
    val updatedAt: Long = 0,
) {
    fun sameState(other: SyncEpisode?): Boolean =
        other != null && other.positionMs == positionMs && other.played == played
}

/** A listening event (play, pause, seek...) on the PC, to add to the phone's history. */
@Serializable
data class SyncEvent(
    val key: String,
    /** A PlaybackEventType name. */
    val type: String,
    val atMillis: Long,
    val positionMs: Long,
    val toPositionMs: Long? = null,
    val speed: Float = 1f,
)

@Serializable
data class SyncSnapshot(
    val format: String = "podcastplayer-sync",
    val v: Int = 1,
    val device: String,
    val writtenAt: Long,
    /** Subscriptions (the phone's; the PC leaves this empty). */
    val podcasts: List<SyncPodcast> = emptyList(),
    /** Up Next in order, as episode keys. */
    val upNext: List<String> = emptyList(),
    /** When Up Next last changed on this device; 0 = never set here. */
    val upNextUpdatedAt: Long = 0,
    /** Up Next episodes plus recently played ones. */
    val episodes: List<SyncEpisode> = emptyList(),
    /** Listening events, oldest first (the PC's; the phone leaves this empty). */
    val events: List<SyncEvent> = emptyList(),
    val defaultSpeed: Float? = null,
    /** The episode loaded in the player, if any. */
    val nowPlaying: String? = null,
    /** Show settings changed on the PC (the phone leaves this empty). */
    val podcastChanges: List<PodcastChange> = emptyList(),
    /** The phone's: the [upNextUpdatedAt] of the PC's list it has taken in, so the PC can say what's still on its way. */
    val seenUpNextAt: Long = 0,
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    fun episode(key: String): SyncEpisode? = episodes.firstOrNull { it.key == key }

    companion object {
        fun parse(text: String?): SyncSnapshot? =
            text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** The pure rules both devices follow. */
object PlayerSync {
    /** Episodes played or started within this long are shared, besides Up Next. */
    const val RECENT_MS = 30L * 24 * 60 * 60 * 1000

    /** At most this many episodes in a snapshot, Up Next first. */
    const val MAX_EPISODES = 600

    /** The PC keeps this many events in its snapshot; the phone imports each once. */
    const val MAX_EVENTS = 3000

    /**
     * When a state changed: the device's own record of it ([observed], e.g. when it was last
     * played) unless the state is different from what was last published and that time hasn't
     * moved on (marking unplayed leaves no time behind), in which case it changed just now.
     */
    fun stamp(current: SyncEpisode, observed: Long, lastPublished: SyncEpisode?, now: Long): Long = when {
        lastPublished == null -> observed
        current.sameState(lastPublished) -> maxOf(observed, lastPublished.updatedAt)
        observed > lastPublished.updatedAt -> observed
        else -> now
    }

    /** Same for Up Next: a list that differs from the last published one changed now. */
    fun upNextStamp(current: List<String>, lastPublished: List<String>?, lastStamp: Long, now: Long): Long =
        if (lastPublished == null || current != lastPublished) now else lastStamp

    /** Remote states to take: newer than ours and actually different. [local] maps key to our state. */
    fun toApply(remote: List<SyncEpisode>, local: (String) -> SyncEpisode?): List<SyncEpisode> =
        remote.filter { r ->
            val l = local(r.key)
            l == null || (r.updatedAt > l.updatedAt && !r.sameState(l))
        }

    /** True when the other device's Up Next is newer than ours. */
    fun takeUpNext(remote: SyncSnapshot?, localStamp: Long): Boolean =
        remote != null && remote.upNextUpdatedAt > localStamp

    /**
     * When the phone's Up Next changed, for [upNextStamp]: [changedAt] if it was noted since the last
     * sync, else now. Calling every change "now" made an old one beat what was done on the PC since.
     */
    fun changeTime(changedAt: Long, lastSyncAt: Long, now: Long): Long = if (changedAt in lastSyncAt + 1..now) changedAt else now

    /**
     * The newer Up Next ([winner]) with the other device's own changes kept: what it added, removed
     * or moved since [otherBase] (its list as last seen here). Taking the newer list whole lost an
     * episode added or moved on one device whenever the other changed its Up Next before the next sync.
     * Added and moved episodes go after the one they follow on the other device (or first).
     * An episode moved on both stays where the winner has it; [winnerBase] is the winner's earlier list, to tell.
     */
    fun mergeUpNext(winner: List<String>, other: List<String>, otherBase: List<String>?, winnerBase: List<String>? = null): List<String> {
        if (otherBase == null || other == otherBase) return winner
        val baseSet = otherBase.toSet()
        val removed = baseSet - other.toSet()
        // A device that took over the other's order didn't move anything itself: a move counts only
        // when the episode is in another place than in both earlier lists.
        val movedByWinner = winnerBase?.let { b -> moved(b, winner).filterTo(HashSet()) { displaced(it, otherBase, winner) } }.orEmpty()
        val movedByOther = moved(otherBase, other).filterTo(HashSet()) { it !in movedByWinner && (winnerBase == null || displaced(it, winnerBase, other)) }
        val result = winner.filter { it !in removed && it !in movedByOther }.toMutableList()
        other.forEachIndexed { i, k ->
            if (k in result || (k in baseSet && !(k in movedByOther && k in winner))) return@forEachIndexed
            val before = (i - 1 downTo 0).map { other[it] }.firstOrNull { it in result && it !in movedByWinner }
            result.add(before?.let { result.indexOf(it) + 1 } ?: 0, k)
        }
        return result
    }

    /** The fewest episodes that, put elsewhere, turn the order [from] into [to] (only those in both). */
    private fun moved(from: List<String>, to: List<String>): Set<String> {
        val place = from.withIndex().associate { (i, k) -> k to i }
        val common = to.filter { it in place }
        // The longest run that kept its order stayed; the rest moved.
        val length = IntArray(common.size)
        val previous = IntArray(common.size) { -1 }
        for (i in common.indices) for (j in 0 until i) {
            if (place.getValue(common[j]) < place.getValue(common[i]) && length[j] + 1 > length[i]) { length[i] = length[j] + 1; previous[i] = j }
        }
        val stayed = HashSet<String>()
        var at = common.indices.maxByOrNull { length[it] } ?: -1
        while (at >= 0) { stayed += common[at]; at = previous[at] }
        return common.toSet() - stayed
    }

    /** True when [key] comes before or after another episode in [list] that it was on the other side of in [base]. */
    private fun displaced(key: String, base: List<String>, list: List<String>): Boolean {
        val place = base.withIndex().associate { (i, k) -> k to i }
        val was = place[key] ?: return true
        val now = list.indexOf(key)
        return list.withIndex().any { (i, k) -> k != key && place[k]?.let { (it < was) != (i < now) } == true }
    }

    /** A PC show change the phone can't apply (its feed won't load, say) is tried for this long. */
    const val CHANGE_RETRY_MS = 3L * 24 * 60 * 60 * 1000

    /** Names one change, for remembering that it was applied. */
    fun changeId(c: PodcastChange): String = "${c.at} ${c.feedUrl}"

    /**
     * Show changes still to apply, oldest first. Each is tracked by itself, so one show whose feed
     * won't load doesn't hold up the others.
     */
    fun dueChanges(remote: SyncSnapshot?, appliedUpTo: Long, applied: Set<String>): List<PodcastChange> =
        remote?.podcastChanges.orEmpty().filter { it.at > appliedUpTo && changeId(it) !in applied }.sortedBy { it.at }

    /** Events not yet copied: newer than the last one taken. */
    fun newEvents(remote: SyncSnapshot?, lastTakenAt: Long): List<SyncEvent> =
        remote?.events.orEmpty().filter { it.atMillis > lastTakenAt }.sortedBy { it.atMillis }

    /** Keeps a snapshot's events to the newest [MAX_EVENTS]. */
    fun trimEvents(events: List<SyncEvent>): List<SyncEvent> =
        events.sortedBy { it.atMillis }.takeLast(MAX_EVENTS)

    /** Order for a snapshot's episode list: Up Next first, then most recently changed. */
    fun pickEpisodes(all: List<SyncEpisode>, upNext: List<String>): List<SyncEpisode> {
        val byKey = all.associateBy { it.key }
        val queued = upNext.mapNotNull { byKey[it] }
        val rest = all.filter { it.key !in upNext.toSet() }.sortedByDescending { it.updatedAt }
        return (queued + rest).distinctBy { it.key }.take(MAX_EPISODES)
    }

    fun key(feedUrl: String, guid: String): String = PcFiles.key(feedUrl, guid)
}
