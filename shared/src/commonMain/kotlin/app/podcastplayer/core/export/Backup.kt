package app.podcastplayer.core.export

import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.RuleTarget
import app.podcastplayer.core.rules.SmartPlaylistQuery
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A show's own settings. What's as it is for a new show says nothing. */
@Serializable
data class ShowSettings(
    val autoDownload: Boolean = true,
    val networkOverride: String? = null,
    val keepLatest: Int? = null,
    val speed: Float? = null,
    val autoAddToUpNext: Boolean = false,
    val trimIntroSec: Int? = null,
    val trimOutroSec: Int? = null,
    val expireAfterDays: Int? = null,
    val autoSkipAds: Boolean = false,
    val folder: String? = null,
    val notifyNew: Boolean = false,
) {
    /** These settings, with the ones that were never changed taken from [other]. */
    fun filledFrom(other: ShowSettings) = ShowSettings(
        autoDownload = autoDownload && other.autoDownload,
        networkOverride = networkOverride ?: other.networkOverride,
        keepLatest = keepLatest ?: other.keepLatest,
        speed = speed ?: other.speed,
        autoAddToUpNext = autoAddToUpNext || other.autoAddToUpNext,
        trimIntroSec = trimIntroSec ?: other.trimIntroSec,
        trimOutroSec = trimOutroSec ?: other.trimOutroSec,
        expireAfterDays = expireAfterDays ?: other.expireAfterDays,
        autoSkipAds = autoSkipAds || other.autoSkipAds,
        folder = folder?.ifBlank { null } ?: other.folder,
        notifyNew = notifyNew || other.notifyNew,
    )
}

@Serializable
data class BackupShow(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val imageUrl: String? = null,
    /** 0 for a show that isn't subscribed: some of its episodes were heard or queued. */
    val subscribedAt: Long = 0,
    val settings: ShowSettings = ShowSettings(),
)

/** An episode something is known about. [show] is its place in [PhoneBackup.shows]. */
@Serializable
data class BackupEpisode(
    val show: Int,
    val guid: String,
    val title: String,
    /** Empty for one the phone only remembers for its stats: its show was unsubscribed. */
    val audioUrl: String = "",
    val publishedAt: Long = 0,
    val durationSec: Long? = null,
    val imageUrl: String? = null,
    val place: EpisodePlace = EpisodePlace(),
)

/** What the listener did with an episode. */
@Serializable
data class EpisodePlace(
    val played: Boolean = false,
    val playedAt: Long? = null,
    val lastPlayedAt: Long? = null,
    val positionMs: Long = 0,
    val favourite: Boolean = false,
    /** 1 to 5; 0 in a backup from before there were five. */
    val stars: Int = 0,
) {
    val given: Int get() = if (stars > 0) stars else if (favourite) 5 else 0
    private val touched get() = played || positionMs > 0 || lastPlayedAt != null
    private val at get() = maxOf(playedAt ?: 0, lastPlayedAt ?: 0)

    /** The later of the two; stars on either stay. */
    fun with(other: EpisodePlace): EpisodePlace =
        (if (other.touched && (!touched || other.at > at)) other else this).copy(favourite = favourite || other.favourite, stars = if (given > 0) given else other.given)
}

/** An episode in Up Next or a playlist; [episode] is its place in [PhoneBackup.episodes]. */
@Serializable
data class BackupEntry(val episode: Int, val source: String = "user", val expiresAt: Long? = null)

/** [query] for a playlist that fills itself: its podcasts are places in [PhoneBackup.shows]. */
@Serializable
data class BackupPlaylist(val name: String, val query: SmartPlaylistQuery? = null, val download: Boolean = true, val entries: List<BackupEntry> = emptyList())

/** A line of the listening log. Short names: there are tens of thousands. */
@Serializable
data class BackupEvent(val e: Int, val t: String, val at: Long, val p: Long = 0, val to: Long? = null, val s: Float = 1f, val o: String = "UNKNOWN", val d: String? = null)

/**
 * Everything the listener did and chose on the phone, in one file, so a new phone can go on where
 * the old one stopped. Downloads and transcripts aren't in it, and no passwords or keys.
 */
@Serializable
data class PhoneBackup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAt: Long,
    val appVersion: String = "",
    val shows: List<BackupShow> = emptyList(),
    val episodes: List<BackupEpisode> = emptyList(),
    val upNext: List<BackupEntry> = emptyList(),
    val playlists: List<BackupPlaylist> = emptyList(),
    /** Podcasts are places in [shows], the playlist is a place in [playlists]. */
    val rules: List<AutoAddRule> = emptyList(),
    val clips: List<ClipRecord> = emptyList(),
    val events: List<BackupEvent> = emptyList(),
    /** The app's settings by their stored name, see SettingsStore. */
    val settings: Map<String, String> = emptyMap(),
    /** The playlist the "add to playlist" swipe uses. */
    val swipePlaylist: String? = null,
    /** Volumes per output device, as they're stored. */
    val volumes: String? = null,
) {
    val subscribed: Int get() = shows.count { it.subscribedAt > 0 }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val FORMAT = "podcastplayer-backup"
        const val VERSION = 1
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when [text] isn't a whole backup. */
        fun parse(text: String?): PhoneBackup? =
            text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }?.takeIf { it.format == FORMAT && it.version <= VERSION && it.whole() }
    }

    /** No line points at something that isn't there. */
    private fun whole() = episodes.all { it.show in shows.indices } && (upNext + playlists.flatMap { it.entries }).all { it.episode in episodes.indices } && events.all { it.e in episodes.indices }
}

/** What to bring back. */
data class RestoreParts(val podcasts: Boolean = true, val lists: Boolean = true, val episodes: Boolean = true, val stats: Boolean = true, val settings: Boolean = true) {
    val any: Boolean get() = podcasts || lists || episodes || stats || settings
}

/** What a restore did. */
data class Restored(val shows: Int = 0, val queued: Int = 0, val playlists: Int = 0, val rules: Int = 0, val episodes: Int = 0, val clips: Int = 0, val events: Int = 0) {
    fun text(): String {
        fun n(n: Int, one: String, more: String = one + "s") = if (n == 0) null else "$n ${if (n == 1) one else more}"
        val parts = listOfNotNull(
            n(shows, "podcast"), n(queued, "episode in Up Next", "episodes in Up Next"), n(playlists, "playlist"), n(rules, "auto-add rule"),
            n(episodes, "episode's place, played mark or star", "episodes' places, played marks and stars"), n(clips, "clip"), n(events, "line of your listening log", "lines of your listening log"),
        )
        return if (parts.isEmpty()) "Everything in the backup was here already." else "Restored " + (if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()) + "."
    }
}

object Backups {
    const val FOLDER = "backups"
    /** How many days each phone keeps. */
    const val KEEP = 7
    private val NAME = Regex("""$FOLDER/(\d{4}-\d{2}-\d{2})-([0-9a-f]{4})\.json""")

    /** Named after the day and the [phone], so that a new phone never writes over the old one's. */
    fun path(day: String, phone: String) = "$FOLDER/$day-$phone.json"

    fun isBackup(path: String): Boolean = NAME.matches(path)
    fun day(path: String): String? = NAME.matchEntire(path)?.groupValues?.get(1)
    fun phone(path: String): String? = NAME.matchEntire(path)?.groupValues?.get(2)

    /** The ones [phone] can drop: all but its newest. */
    fun old(paths: Collection<String>, phone: String): List<String> = paths.filter { phone(it) == phone }.sortedDescending().drop(KEEP)

    fun newestFirst(paths: Collection<String>): List<String> = paths.filter(::isBackup).sortedDescending()

    /**
     * The one to offer: the newest, but on a phone that has only just started making its own
     * (it's new), the newest of the phone before it.
     */
    fun offered(paths: Collection<String>, phone: String): String? {
        val all = newestFirst(paths)
        val (mine, others) = all.partition { phone(it) == phone }
        return if (mine.size < 3) others.firstOrNull() ?: mine.firstOrNull() else all.firstOrNull()
    }

    /** [wanted] that aren't in [have] yet go to the end, in their own order. */
    fun <T> added(have: List<T>, wanted: List<T>): List<T> = have + wanted.distinct().filter { it !in have.toSet() }

    /**
     * [c] with its podcasts looked up in [ids]. Null when it was for certain podcasts and none of
     * them is there: without any it would be for all of them.
     */
    fun moved(c: EpisodeConditions, ids: (Long) -> Long?): EpisodeConditions? {
        if (c.podcastIds.isEmpty()) return c
        return c.copy(podcastIds = c.podcastIds.mapNotNull(ids)).takeIf { it.podcastIds.isNotEmpty() }
    }

    /** [r] with its podcasts and playlist looked up; null when it has nothing to go on. */
    fun moved(r: AutoAddRule, podcasts: (Long) -> Long?, playlists: (Long) -> Long?): AutoAddRule? {
        val conditions = moved(r.conditions, podcasts) ?: return null
        if (r.action.target != RuleTarget.PLAYLIST) return r.copy(conditions = conditions, action = r.action.copy(playlistId = null))
        val to = r.action.playlistId?.let(playlists) ?: return null
        return r.copy(conditions = conditions, action = r.action.copy(playlistId = to))
    }
}
