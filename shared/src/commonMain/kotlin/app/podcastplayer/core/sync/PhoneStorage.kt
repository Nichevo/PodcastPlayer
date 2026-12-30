package app.podcastplayer.core.sync

import kotlinx.serialization.Serializable

/** What the app takes on the phone. The phone makes it, and the PC shows it too. Everything is in bytes. */
@Serializable
data class PhoneStorage(
    val writtenAt: Long = 0,
    val podcasts: Long = 0,
    val books: Long = 0,
    val music: Long = 0,
    /** Speech models, transcripts, clips, pictures and the app's own data; 0 if the phone wouldn't say. */
    val other: Long = 0,
    /** Shows with downloaded episodes, the largest first. */
    val shows: List<Show> = emptyList(),
    val bookCount: Int = 0,
    val songCount: Int = 0,
    /** The phone's own storage: what's left, and how much there is. */
    val free: Long = 0,
    val size: Long = 0,
    /** The most that podcasts may take, and what's always left free (settings on the phone). */
    val podcastCap: Long = 0,
    val keepFree: Long = 0,
) {
    @Serializable
    data class Show(val title: String, val bytes: Long, val episodes: Int)

    val used: Long get() = podcasts + books + music + other
    val episodes: Int get() = shows.sumOf { it.episodes }

    /** Whether the PC would show anything else; free space changes a little all the time. */
    fun tells(old: PhoneStorage?): Boolean =
        old == null || copy(writtenAt = 0, free = free / STEP, other = other / STEP) != old.copy(writtenAt = 0, free = old.free / STEP, other = old.other / STEP)

    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    companion object {
        const val FILE = SyncFiles.FOLDER + "storage-phone.json"
        private const val STEP = 500_000_000L

        fun parse(text: String?): PhoneStorage? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}
