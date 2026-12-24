package app.podcastplayer.core.queue

/**
 * Pure operations on the Up Next queue, an ordered list of episode ids.
 * Every operation returns a new list and keeps ids unique.
 */
object UpNext {

    /** Insert right after the currently playing episode (or at the top if nothing is playing). */
    fun playNext(queue: List<Long>, episodeIds: List<Long>, currentId: Long? = null): List<Long> {
        val incoming = episodeIds.distinct().filter { it != currentId }
        val rest = queue.filterNot { it in incoming }
        val anchor = currentId?.let { rest.indexOf(it) } ?: -1
        val at = anchor + 1
        return rest.take(at) + incoming + rest.drop(at)
    }

    fun playLast(queue: List<Long>, episodeIds: List<Long>): List<Long> {
        val incoming = episodeIds.distinct()
        return queue.filterNot { it in incoming } + incoming
    }

    /**
     * Puts [episodeId] first, keeping everything else in order. Used when an episode starts
     * playing, so whatever is playing always heads Up Next and the one it interrupted comes next.
     * An id that isn't in the queue is not added.
     */
    fun pinToTop(queue: List<Long>, episodeId: Long): List<Long> =
        if (episodeId !in queue || queue.firstOrNull() == episodeId) queue
        else listOf(episodeId) + queue.filterNot { it == episodeId }

    fun remove(queue: List<Long>, episodeIds: Collection<Long>): List<Long> = queue.filterNot { it in episodeIds }

    /** Moves the item at [from] to [to], both indexes in the current list. */
    fun move(queue: List<Long>, from: Int, to: Int): List<Long> {
        if (from !in queue.indices || to !in queue.indices || from == to) return queue
        val m = queue.toMutableList()
        val item = m.removeAt(from)
        m.add(to, item)
        return m
    }

    /**
     * The listener's new [order] put on the [queue] as it is now. The list they dragged can be a
     * moment old: what was added since stays beside its neighbour, and what left doesn't come back.
     */
    fun reorder(queue: List<Long>, order: List<Long>): List<Long> {
        val now = queue.toSet()
        val out = order.distinct().filterTo(mutableListOf()) { it in now }
        val placed = out.toMutableSet()
        queue.forEachIndexed { i, id ->
            if (placed.add(id)) out.add(if (i == 0) 0 else out.indexOf(queue[i - 1]) + 1, id)
        }
        return out
    }

    /** What plays after [currentId] finishes: the next entry, or null at the end. */
    fun nextAfter(queue: List<Long>, currentId: Long): Long? {
        val i = queue.indexOf(currentId)
        return if (i < 0) queue.firstOrNull() else queue.getOrNull(i + 1)
    }
}
