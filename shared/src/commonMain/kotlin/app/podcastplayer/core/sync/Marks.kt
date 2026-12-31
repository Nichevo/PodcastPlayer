package app.podcastplayer.core.sync

import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.pc.PcFiles
import kotlinx.serialization.Serializable

/** An episode with stars, or one whose stars were taken off ([stars] 0, so that the other side takes them off too). */
@Serializable
data class Star(
    val key: String,
    val feedUrl: String,
    val guid: String,
    /** 0 to 5. */
    val stars: Int = 5,
    /** When they were given or taken off; the newest wins. */
    val at: Long,
    val title: String = "",
    val podcastTitle: String = "",
    val artworkUrl: String? = null,
    val audioUrl: String? = null,
    val publishedAt: Long = 0,
    val durationMs: Long? = null,
) {
    val on: Boolean get() = stars > 0
}

/** A clip as both sides know it: the same clip has the same [id] on each. */
@Serializable
data class SharedClip(
    val id: String,
    /** The episode it's from. */
    val key: String,
    val clip: ClipRecord,
    val artworkUrl: String? = null,
    /** When it was made, changed or deleted; the newest wins. */
    val at: Long,
    val deleted: Boolean = false,
) {
    companion object {
        fun of(clip: ClipRecord, artworkUrl: String?, at: Long = clip.createdAtMillis): SharedClip {
            val key = PcFiles.key(clip.feedUrl, clip.episodeGuid)
            // The number a device gives it means nothing on the other one, nor does the name of its sound file.
            return SharedClip("$key-${clip.createdAtMillis}", key, clip.copy(id = 0, audioFile = null), artworkUrl, at)
        }
    }
}

/**
 * The starred episodes and the clips, the same on the phone and the PC. Each side writes all it knows to a file of
 * its own (sync/marks-phone.json, sync/marks-pc.json), reads the other's, and keeps the newer of the two for each one.
 */
@Serializable
data class Marks(val stars: Map<String, Star> = emptyMap(), val clips: Map<String, SharedClip> = emptyMap()) {
    val starred: List<Star> get() = stars.values.filter { it.on }
    val kept: List<SharedClip> get() = clips.values.filter { !it.deleted }.sortedByDescending { it.clip.createdAtMillis }

    fun merge(other: Marks?): Marks = if (other == null) this else Marks(
        newer(stars, other.stars, { it.at }) { it.stars },
        newer(clips, other.clips, { it.at }) { if (it.deleted) 1 else 0 },
    )

    /** Without what was taken off or deleted so long ago that the other side has heard of it. */
    fun tidy(now: Long): Marks = Marks(
        stars.filterValues { it.on || now - it.at < REMEMBER_MS },
        clips.filterValues { !it.deleted || now - it.at < REMEMBER_MS },
    )

    /**
     * What this device has now, set beside what it knew the last time (this): anything that differs was changed here
     * since. For the phone, which keeps its stars and clips without the time of a change.
     * [has]: whether an episode is still on this device. One that left with its show keeps its star.
     */
    fun observe(starsNow: List<Star>, clipsNow: List<SharedClip>, now: Long, has: (String) -> Boolean): Marks {
        val s = stars.toMutableMap()
        for (n in starsNow) {
            val known = stars[n.key]
            // Stars from before there was anything to compare with are as old as can be: a change made elsewhere wins.
            s[n.key] = n.copy(at = if (known != null && known.stars == n.stars) known.at else if (known == null && this == NONE) 1 else now)
        }
        val onNow = starsNow.mapTo(HashSet()) { it.key }
        for (k in stars.values) if (k.on && k.key !in onNow && has(k.key)) s[k.key] = k.copy(stars = 0, at = now)
        val c = clips.toMutableMap()
        for (n in clipsNow) {
            val known = clips[n.id]
            c[n.id] = when {
                known == null -> n
                known.deleted || known.clip != n.clip -> n.copy(at = now)
                else -> known
            }
        }
        val idsNow = clipsNow.mapTo(HashSet()) { it.id }
        for (k in clips.values) if (!k.deleted && k.id !in idsNow) c[k.id] = k.copy(deleted = true, at = now)
        return Marks(s, c)
    }

    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        val NONE = Marks()
        private const val REMEMBER_MS = 365L * 24 * 60 * 60_000

        /** Throws when it's there and can't be read: that isn't the same as having nothing. */
        fun parse(text: String?): Marks? = text?.let { SyncFiles.json.decodeFromString(serializer(), it) }

        /** At the same moment the one with the most [weight] is kept, so both sides choose alike. */
        private fun <T> newer(mine: Map<String, T>, theirs: Map<String, T>, at: (T) -> Long, weight: (T) -> Int): Map<String, T> {
            val out = mine.toMutableMap()
            for ((k, t) in theirs) {
                val m = out[k]
                if (m == null || at(t) > at(m) || at(t) == at(m) && weight(t) > weight(m)) out[k] = t
            }
            return out
        }
    }
}
