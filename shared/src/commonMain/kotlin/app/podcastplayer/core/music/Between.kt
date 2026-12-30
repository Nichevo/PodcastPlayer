package app.podcastplayer.core.music

import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class GapEvery(val label: String) { EPISODE("After every episode"), SECOND("After every second episode"), HOUR("After about an hour of podcasts") }

/** Music between podcasts: whether, which and how much. */
@Serializable
data class Between(
    val on: Boolean = false,
    /** Set songs: the playlist [list] in its order, going on where it stopped. Otherwise a random mix. */
    val inOrder: Boolean = false,
    /** The playlists the mix is made from; empty is all the music. */
    val from: Set<String> = emptySet(),
    val list: String? = null,
    val songs: Int = 2,
    /** Instead of a number of songs. */
    val minutes: Int? = null,
    val every: GapEvery = GapEvery.EPISODE,
) {
    fun uses(playlist: String): Boolean = on && if (inOrder) list == playlist else playlist in from

    /** The switch on a playlist. */
    fun use(playlist: String, use: Boolean): Between = when {
        inOrder -> copy(on = use, list = if (use) playlist else list)
        use -> copy(on = true, from = (if (on) from else emptySet()) + playlist)
        // Without any left it would be all the music: that's not what switching one off means.
        else -> (from - playlist).let { copy(on = on && it.isNotEmpty(), from = it) }
    }

    val amount: String get() = minutes?.let { "about $it minutes" } ?: if (songs == 1) "1 song" else "$songs songs"

    val label: String get() = "${if (inOrder) "Set songs" else "Random mix"}, $amount ${every.label.replaceFirstChar { it.lowercase() }}"
}

/** Where the music between podcasts has got to. */
@Serializable
data class GapState(
    /** Songs that had their turn in the mix: they wait until the others have had one. */
    val heard: Set<String> = emptySet(),
    /** The next of the set songs. */
    val next: String? = null,
    /** The mix for the episodes that are coming, by episode, so Up Next can show it. */
    val drawn: Map<String, List<String>> = emptyMap(),
    /** What was chosen for one episode: songs, or none at all. */
    val byHand: Map<String, List<String>> = emptyMap(),
    /** Since there was music last: episodes, and the time they took. */
    val episodes: Int = 0,
    val listenedMs: Long = 0,
)

/** The songs after an episode. */
data class Gap(val songs: List<String>, val byHand: Boolean = false)

object Gaps {
    /** How many episodes ahead the music is chosen. */
    const val AHEAD = 12

    /** An episode in Up Next, and how long it takes from here at its speed. */
    data class Stop(val key: String, val listenMs: Long)

    private fun due(b: Between, episodes: Int, ms: Long): Boolean = when (b.every) {
        GapEvery.EPISODE -> true
        GapEvery.SECOND -> episodes >= 2
        // An episode of 55 minutes counts as an hour.
        GapEvery.HOUR -> ms >= 54 * 60_000L
    }

    /**
     * The music after each of [stops], the first of which is playing or comes first. [pool] is what the
     * random mix is made from, [list] the set songs. After the last episode there's only what was chosen by hand.
     */
    fun plan(stops: List<Stop>, b: Between, state: GapState, pool: List<Song>, list: List<Song>, random: Random): Pair<Map<String, Gap>, GapState> {
        val out = LinkedHashMap<String, Gap>()
        val coming = stops.mapTo(HashSet()) { it.key }
        val drawn = LinkedHashMap(state.drawn.filterKeys { it in coming })
        var heard = state.heard
        var episodes = state.episodes
        var ms = state.listenedMs
        var at = list.indexOfFirst { it.id == state.next }.coerceAtLeast(0)
        val usable = pool.associateBy { it.id }
        stops.forEachIndexed { i, stop ->
            episodes++
            ms += stop.listenMs
            val hand = state.byHand[stop.key]
            val songs = when {
                hand != null -> hand
                !b.on || i > AHEAD || i == stops.lastIndex || !due(b, episodes, ms) -> emptyList()
                b.inOrder -> inOrder(b, list, at).also { if (list.isNotEmpty()) at = (at + it.size) % list.size }
                else -> {
                    val before = drawn[stop.key]?.takeIf { d -> d.isNotEmpty() && d.all { it in usable } }
                    before ?: draw(b, pool, heard, drawn.values.flatten().toSet(), random).also { (_, h) -> heard = h }.first
                }
            }
            if (hand == null && !b.inOrder && songs.isNotEmpty()) drawn[stop.key] = songs
            if (hand != null || songs.isNotEmpty()) out[stop.key] = Gap(songs, hand != null)
            if (songs.isNotEmpty()) { episodes = 0; ms = 0 }
        }
        return out to state.copy(heard = heard, drawn = if (b.inOrder || !b.on) emptyMap() else drawn, byHand = state.byHand.filterKeys { it in coming })
    }

    private fun enough(b: Between, songs: List<Song>): Boolean {
        val minutes = b.minutes ?: return songs.size >= b.songs
        // Another one is started only if that brings it nearer.
        return songs.isNotEmpty() && songs.sumOf { it.durationMs } + 100_000 >= minutes * 60_000L
    }

    private fun inOrder(b: Between, list: List<Song>, at: Int): List<String> {
        val out = ArrayList<Song>()
        while (out.size < list.size && !enough(b, out)) out += list[(at + out.size) % list.size]
        return out.map { it.id }
    }

    /** Songs that haven't had a turn, not the same artist twice in a row if that can be helped. Gives the new "heard" too. */
    private fun draw(b: Between, pool: List<Song>, heard: Set<String>, waiting: Set<String>, random: Random): Pair<List<String>, Set<String>> {
        val out = ArrayList<Song>()
        var had = heard
        while (out.size < pool.size && !enough(b, out)) {
            val mine = out.mapTo(HashSet()) { it.id }
            var left = pool.filter { it.id !in had && it.id !in waiting && it.id !in mine }
            if (left.isEmpty()) {
                // Everyone had a turn: round again.
                had = emptySet()
                left = pool.filter { it.id !in waiting && it.id !in mine }.ifEmpty { pool.filter { it.id !in mine } }
            }
            val last = out.lastOrNull()?.artist
            out += left.filter { it.artist != last }.ifEmpty { left }.random(random)
        }
        return out.map { it.id } to had
    }

    /** The episode [key] ended, and [gap] starts (or nothing). */
    fun ended(state: GapState, key: String, listenMs: Long, gap: Gap?): GapState =
        state.copy(drawn = state.drawn - key, byHand = state.byHand - key).let {
            if (gap != null && gap.songs.isNotEmpty()) it.copy(episodes = 0, listenedMs = 0) else it.copy(episodes = it.episodes + 1, listenedMs = it.listenedMs + listenMs)
        }

    /** A song between podcasts was played or skipped. */
    fun heard(state: GapState, id: String, b: Between, list: List<Song>): GapState {
        val i = list.indexOfFirst { it.id == id }
        return if (b.inOrder) { if (i < 0) state else state.copy(next = list[(i + 1) % list.size].id) } else state.copy(heard = state.heard + id)
    }
}
