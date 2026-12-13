package app.podcastplayer.core.rules

import kotlinx.serialization.Serializable

@Serializable
enum class RuleTarget { UP_NEXT, PLAYLIST }

@Serializable
enum class InsertAt { TOP, BOTTOM }

/** The "what to do" half of an auto-add rule. */
@Serializable
data class RuleAction(
    val target: RuleTarget = RuleTarget.UP_NEXT,
    /** Required when [target] is PLAYLIST: a manual playlist. */
    val playlistId: Long? = null,
    val insertAt: InsertAt = InsertAt.BOTTOM,
    /** Remove it again, if still unstarted, this many days after it was published. */
    val expireAfterDays: Int? = null,
)

/** "New episodes matching these conditions go here." Rules run on newly found episodes only. */
@Serializable
data class AutoAddRule(
    val id: Long = 0,
    val name: String,
    val enabled: Boolean = true,
    val conditions: EpisodeConditions = EpisodeConditions(playState = PlayState.UNPLAYED),
    val action: RuleAction = RuleAction(),
)

/** Where one episode goes because of one rule. */
data class Placement(
    val episodeId: Long,
    val ruleId: Long,
    val ruleName: String,
    val target: RuleTarget,
    val playlistId: Long?,
    val insertAt: InsertAt,
    val expiresAtMillis: Long?,
)

data class RulePlan(
    /** In the order to insert: for each destination, oldest episode first. */
    val placements: List<Placement>,
) {
    val upNextTop get() = placements.filter { it.target == RuleTarget.UP_NEXT && it.insertAt == InsertAt.TOP }
    val upNextBottom get() = placements.filter { it.target == RuleTarget.UP_NEXT && it.insertAt == InsertAt.BOTTOM }
    fun forPlaylist(id: Long) = placements.filter { it.target == RuleTarget.PLAYLIST && it.playlistId == id }
    val playlistIds get() = placements.filter { it.target == RuleTarget.PLAYLIST }.mapNotNull { it.playlistId }.distinct()
}

object AutoAddRules {
    /**
     * Applies [rules] in order to newly found [episodes]. Every enabled rule that matches
     * applies, but each episode goes to each destination at most once: the first rule
     * (in list order) that sends it there decides where it lands and when it expires.
     * Rules pointing at a playlist that no longer exists are skipped.
     */
    fun plan(
        rules: List<AutoAddRule>,
        episodes: List<EpisodeFacts>,
        nowMillis: Long,
        playlistExists: (Long) -> Boolean = { true },
    ): RulePlan {
        val placements = mutableListOf<Placement>()
        val seen = mutableSetOf<Pair<Long, String>>()
        val ordered = episodes.sortedWith(compareBy<EpisodeFacts> { it.publishedAtMillis }.thenBy { it.id })
        for (rule in rules) {
            if (!rule.enabled) continue
            val a = rule.action
            if (a.target == RuleTarget.PLAYLIST && (a.playlistId == null || !playlistExists(a.playlistId))) continue
            val destination = if (a.target == RuleTarget.UP_NEXT) "upnext" else "playlist:${a.playlistId}"
            for (e in ordered) {
                if (!Conditions.matches(rule.conditions, e, nowMillis)) continue
                if (!seen.add(e.id to destination)) continue
                placements += Placement(
                    episodeId = e.id,
                    ruleId = rule.id,
                    ruleName = rule.name,
                    target = a.target,
                    playlistId = a.playlistId,
                    insertAt = a.insertAt,
                    expiresAtMillis = Expiry.expiresAt(e.publishedAtMillis, a.expireAfterDays),
                )
            }
        }
        return RulePlan(placements)
    }

    /** For the rule editor's live preview: what this rule would have caught recently. */
    fun preview(rule: AutoAddRule, episodes: List<EpisodeFacts>, nowMillis: Long, limit: Int = 50): List<Long> =
        episodes.filter { Conditions.matches(rule.conditions, it, nowMillis) }
            .sortedByDescending { it.publishedAtMillis }
            .take(limit)
            .map { it.id }
}
