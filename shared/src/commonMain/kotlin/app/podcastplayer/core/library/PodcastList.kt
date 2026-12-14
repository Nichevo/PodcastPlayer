package app.podcastplayer.core.library

/** How the Podcasts tab is ordered. */
enum class PodcastSort(val label: String) {
    LATEST("Latest episode"),
    TITLE("A to Z"),
    UNPLAYED("Most unplayed"),
}

/** One subscribed show as the Podcasts tab sees it. */
data class PodcastSummary(
    val id: Long,
    val title: String,
    val author: String? = null,
    /** Newest episode's release time, or null when the show has no episodes yet. */
    val latestAt: Long? = null,
    val unplayed: Int = 0,
    val episodeCount: Int = 0,
    val folder: String? = null,
    val refreshError: String? = null,
) {
    /** No episodes, or the last refresh failed: worth flagging on the grid. */
    val hasProblem: Boolean get() = episodeCount == 0 || refreshError != null
}

/** Filter text, folder and sort for the Podcasts tab. */
data class PodcastListOptions(
    val query: String = "",
    /** null = every folder; "" = shows not in any folder. */
    val folder: String? = null,
    val sort: PodcastSort = PodcastSort.LATEST,
)

object PodcastList {
    /** Folder names in use, A to Z. */
    fun folders(items: List<PodcastSummary>): List<String> =
        items.mapNotNull { it.folder?.trim()?.takeIf(String::isNotEmpty) }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    fun arrange(items: List<PodcastSummary>, options: PodcastListOptions): List<PodcastSummary> {
        val q = options.query.trim().lowercase()
        val filtered = items.filter { p ->
            val inFolder = when (val f = options.folder) {
                null -> true
                "" -> p.folder.isNullOrBlank()
                else -> p.folder?.trim().equals(f, ignoreCase = true)
            }
            inFolder && (q.isEmpty() || matches(p, q))
        }
        return when (options.sort) {
            // Shows with no episodes (latestAt null) go last, A to Z among themselves.
            PodcastSort.LATEST -> filtered.sortedWith(compareByDescending<PodcastSummary> { it.latestAt ?: Long.MIN_VALUE }.thenBy { sortKey(it.title) })
            PodcastSort.TITLE -> filtered.sortedBy { sortKey(it.title) }
            PodcastSort.UNPLAYED -> filtered.sortedWith(compareByDescending<PodcastSummary> { it.unplayed }.thenBy { sortKey(it.title) })
        }
    }

    private fun matches(p: PodcastSummary, q: String): Boolean {
        val title = p.title.lowercase()
        if (title.contains(q) || title.replace(" ", "").contains(q.replace(" ", ""))) return true
        return p.author?.lowercase()?.contains(q) == true || p.folder?.lowercase()?.contains(q) == true
    }

    /** "The Daily" sorts under D. */
    fun sortKey(title: String): String {
        val t = title.trim().lowercase()
        for (article in listOf("the ", "a ", "an ")) if (t.startsWith(article) && t.length > article.length) return t.removePrefix(article)
        return t
    }
}
