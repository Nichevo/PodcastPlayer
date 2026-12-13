package app.podcastplayer.core.rules

/** An entry in Up Next or a playlist that may expire. */
data class ExpiringEntry(
    val episodeId: Long,
    val expiresAtMillis: Long?,
    /** Started episodes never expire: the listener chose to start them. */
    val positionMs: Long,
)

object Expiry {
    private const val DAY_MS = 86_400_000L

    /** When an episode published at [publishedAtMillis] expires, or null for never. */
    fun expiresAt(publishedAtMillis: Long, days: Int?): Long? {
        if (days == null || days <= 0) return null
        val base = if (publishedAtMillis > 0) publishedAtMillis else return null
        return base + days * DAY_MS
    }

    /** Entries to remove now. The episode that is playing is never removed. */
    fun expired(entries: List<ExpiringEntry>, nowMillis: Long, currentId: Long?): List<Long> =
        entries.filter { e ->
            val at = e.expiresAtMillis
            at != null && at <= nowMillis && e.positionMs == 0L && e.episodeId != currentId
        }.map { it.episodeId }
}
