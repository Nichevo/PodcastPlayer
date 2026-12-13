package app.podcastplayer.core.rules

import kotlinx.serialization.Serializable

/** Which listening state an episode must be in. */
@Serializable
enum class PlayState {
    ANY,
    /** Never started and not marked played. */
    UNPLAYED,
    /** Started but not finished. */
    IN_PROGRESS,
    /** Unplayed or in progress. */
    NOT_FINISHED,
    PLAYED,
}

/**
 * The "which episodes" half of a smart playlist or an auto-add rule.
 * Every condition that is set must hold. Empty lists and nulls mean "no limit".
 */
@Serializable
data class EpisodeConditions(
    /** Only these podcasts; empty means every podcast. */
    val podcastIds: List<Long> = emptyList(),
    val playState: PlayState = PlayState.NOT_FINISHED,
    /** Episodes with an unknown length never match a length condition. */
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null,
    /** Published within this many days. */
    val maxAgeDays: Int? = null,
    /** Title or show notes must contain at least one of these (case-insensitive). */
    val keywords: List<String> = emptyList(),
    /** Title must contain none of these (case-insensitive). */
    val excludeKeywords: List<String> = emptyList(),
    val downloadedOnly: Boolean = false,
    val favouritesOnly: Boolean = false,
    /** Trailers and bonus episodes are left out unless this is on. */
    val includeTrailersAndBonus: Boolean = false,
)

/** The facts about an episode that conditions look at. */
data class EpisodeFacts(
    val id: Long,
    val podcastId: Long,
    val title: String,
    val publishedAtMillis: Long,
    val durationSec: Long?,
    val played: Boolean,
    val positionMs: Long,
    val favourite: Boolean,
    val downloaded: Boolean,
    /** itunes:episodeType: full, trailer or bonus. */
    val episodeType: String? = null,
    /** Lower-cased show notes, only needed when keywords are used. */
    val notes: String? = null,
)

object Conditions {
    private const val DAY_MS = 86_400_000L

    fun matches(c: EpisodeConditions, e: EpisodeFacts, nowMillis: Long): Boolean {
        if (c.podcastIds.isNotEmpty() && e.podcastId !in c.podcastIds) return false
        if (!playStateMatches(c.playState, e)) return false
        if (c.minMinutes != null || c.maxMinutes != null) {
            val d = e.durationSec ?: return false
            if (c.minMinutes != null && d < c.minMinutes * 60L) return false
            if (c.maxMinutes != null && d > c.maxMinutes * 60L) return false
        }
        if (c.maxAgeDays != null) {
            if (e.publishedAtMillis <= 0) return false
            if (nowMillis - e.publishedAtMillis > c.maxAgeDays * DAY_MS) return false
        }
        val title = e.title.lowercase()
        val words = c.keywords.clean()
        if (words.isNotEmpty() && words.none { it in title || (e.notes?.contains(it) == true) }) return false
        val excluded = c.excludeKeywords.clean()
        if (excluded.any { it in title }) return false
        if (c.downloadedOnly && !e.downloaded) return false
        if (c.favouritesOnly && !e.favourite) return false
        if (!c.includeTrailersAndBonus) {
            val t = e.episodeType?.lowercase()
            if (t == "trailer" || t == "bonus") return false
        }
        return true
    }

    fun playStateMatches(s: PlayState, e: EpisodeFacts): Boolean = when (s) {
        PlayState.ANY -> true
        PlayState.UNPLAYED -> !e.played && e.positionMs == 0L
        PlayState.IN_PROGRESS -> !e.played && e.positionMs > 0L
        PlayState.NOT_FINISHED -> !e.played
        PlayState.PLAYED -> e.played
    }

    /** True when the conditions look at show notes, so callers know to load them. */
    fun needsNotes(c: EpisodeConditions): Boolean = c.keywords.clean().isNotEmpty()

    /** Splits "a, b ,c" typed in a text field into keywords. */
    fun parseKeywords(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun List<String>.clean() = map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}
