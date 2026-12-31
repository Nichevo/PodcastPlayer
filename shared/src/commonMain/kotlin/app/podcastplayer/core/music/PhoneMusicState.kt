package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable

enum class Repeat { OFF, ALL, ONE }

/** Music played by itself: its own queue, apart from Up Next. */
@Serializable
data class SongQueue(
    /** In the order they play. */
    val ids: List<String> = emptyList(),
    /** The order they had before they were shuffled; null when they aren't. */
    val unshuffled: List<String>? = null,
    val index: Int = 0,
    val positionMs: Long = 0,
    val repeat: Repeat = Repeat.OFF,
    /** It's in the player, and not waiting while podcasts play. */
    val loaded: Boolean = false,
) {
    val shuffled: Boolean get() = unshuffled != null
    val current: String? get() = ids.getOrNull(index)

    /** Songs added right after the one that plays, or at the end. A song is in the queue once. */
    fun with(more: List<String>, next: Boolean): SongQueue {
        val add = more.distinct().filter { it != current }
        val before = ids.take(index + 1).filter { it !in add }
        val after = ids.drop(index + 1).filter { it !in add }
        val rest = unshuffled?.filter { it !in add }
        return copy(ids = if (next) before + add + after else before + after + add, index = (before.size - 1).coerceAtLeast(0), unshuffled = rest?.plus(add))
    }

    fun without(id: String): SongQueue {
        val i = ids.indexOf(id)
        return if (i < 0) this else copy(ids = ids - id, unshuffled = unshuffled?.minus(id), index = (if (i < index) index - 1 else index).coerceIn(0, (ids.size - 2).coerceAtLeast(0)), positionMs = if (i == index) 0 else positionMs)
    }

    /** What plays goes on; the others change places around it. */
    fun shuffle(on: Boolean): SongQueue {
        val now = current
        return when {
            on == shuffled -> this
            on -> copy(ids = listOfNotNull(now) + (ids - now.orEmpty()).shuffled(), unshuffled = ids, index = 0)
            else -> unshuffled.orEmpty().let { copy(ids = it, unshuffled = null, index = it.indexOf(now).coerceAtLeast(0)) }
        }
    }
}

/** What the phone keeps about its music between runs. */
@Serializable
data class PhoneMusicState(
    val shared: SharedMusic = SharedMusic(),
    val ready: Map<String, SentSong> = emptyMap(),
    val mine: Map<String, SongPlays> = emptyMap(),
    val pcPlays: Map<String, SongPlays> = emptyMap(),
    val days: List<MusicDay> = emptyList(),
    val pcDays: List<MusicDay> = emptyList(),
    val between: Between = Between(),
    val gap: GapState = GapState(),
    val queue: SongQueue = SongQueue(),
    val pcAt: Long = 0,
    /** The list of songs it has from the PC. */
    val catalogue: String = "",
    val server: BookServerInfo? = null,
    val eq: MusicEq = MusicEq(),
    /** The words the PC has for the songs here (see [MusicPc.lyrics]). */
    val lyrics: Map<String, String> = emptyMap(),
    /** The parts the PC has for the songs here (see [MusicPc.parts] and [MusicPc.split]). */
    val parts: Map<String, SentParts> = emptyMap(),
    val split: Set<String> = emptySet(),
    /** Songs that aren't in the music, as the PC suggests them. */
    val news: List<NewSong> = emptyList(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): PhoneMusicState? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}
