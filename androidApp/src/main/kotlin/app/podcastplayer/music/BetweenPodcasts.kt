package app.podcastplayer.music

import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.music.Gaps
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Music between podcasts on the phone: chooses it ahead for what's in Up Next. The player puts it after the episode. */
class BetweenPodcasts(private val music: MusicStore, private val repo: Repository, private val scope: CoroutineScope, private val random: Random = Random.Default) {
    private val _gaps = MutableStateFlow<Map<String, Gap>>(emptyMap())
    /** The music after each episode in Up Next, by the episode's id. */
    val gaps: StateFlow<Map<String, Gap>> = _gaps

    /** The episode in the player. */
    val current = MutableStateFlow<Long?>(null)

    @Volatile private var stops: List<Gaps.Stop>? = null
    /** The episode that ended last, and whether the music after it was chosen by hand. */
    @Volatile private var done: String? = null
    @Volatile private var chosen = false

    fun start() {
        scope.launch {
            music.ready()
            // The place in an episode changes all the time, and only its length counts here.
            val queue = combine(repo.db.queue().observe(), repo.db.podcasts().observeAllWithCounts().map { l -> l.associate { it.podcast.id to it.podcast.speed } }.distinctUntilChanged(), repo.settings.flow.map { it.defaultSpeed }.distinctUntilChanged()) { q, speeds, usual ->
                q.map { it.episode }.map { e -> Gaps.Stop(e.id.toString(), ((e.durationSec ?: 0) * 1000 / (speeds[e.podcastId] ?: usual)).toLong()) }
            }.distinctUntilChanged()
            val seen = music.data.map { d -> listOf(d.songs, d.shared.playlists, d.files.keys, d.between, d.gap, d.never) }.distinctUntilChanged()
            combine(queue, seen, current) { q, _, now ->
                stops = now?.toString()?.let { key -> listOf(q.firstOrNull { it.key == key } ?: Gaps.Stop(key, 0)) + q.filter { it.key != key } } ?: q
            }.collect { plan() }
        }
    }

    /** The songs a mix is made from, and the set songs. */
    private fun pool(d: PhoneMusic): Pair<List<Song>, List<Song>> {
        val b = d.between
        if (!b.on) return emptyList<Song>() to emptyList()
        if (b.inOrder) return emptyList<Song>() to d.playlist(b.list)?.let(d::played).orEmpty()
        val all = if (b.from.isEmpty()) d.here else d.playlists.filter { it.id in b.from }.flatMap(d::played).distinctBy { it.id }
        return all.filter { it.id !in d.never } to emptyList()
    }

    @Synchronized
    fun plan() {
        // One that has just ended is still in Up Next for a moment.
        val stops = (stops ?: return).filter { it.key != done || it.key == current.value?.toString() }
        val d = music.data.value
        val (mix, list) = pool(d)
        val (gaps, state) = Gaps.plan(stops, d.between, d.gap, mix, list, random)
        _gaps.value = gaps
        // Nothing is loaded for a moment as the app starts: what was chosen by hand is kept.
        val hand = if (stops.isEmpty()) d.gap.byHand else state.byHand
        // Songs that were picked in the meantime stay: then it's planned again.
        if (state.copy(byHand = hand) != d.gap) music.changeGap { if (it == d.gap) state.copy(byHand = hand) else it }
    }

    /** The songs that come after an episode, if they're here. */
    fun after(episodeId: Long): List<String> = _gaps.value[episodeId.toString()]?.songs.orEmpty().filter { it in music.data.value.files }

    /** An episode was heard to its end, and its music starts (or there's none). */
    @Synchronized
    fun ended(episodeId: Long) {
        val key = episodeId.toString()
        val gap = _gaps.value[key]
        done = key
        chosen = gap?.byHand == true
        val ms = stops?.firstOrNull { it.key == key }?.listenMs ?: 0
        music.changeGap { Gaps.ended(it, key, ms, gap) }
    }

    /** A song between podcasts has started. */
    @Synchronized
    fun started(song: String) {
        if (chosen) return
        val d = music.data.value
        music.changeGap { Gaps.heard(it, song, d.between, pool(d).second) }
    }

    /** Songs chosen for after one episode. More of them are added to the ones chosen before. */
    fun add(key: String, ids: List<String>) = music.changeGap { it.copy(byHand = it.byHand + (key to (it.byHand[key].orEmpty() + ids).distinct())) }

    fun set(key: String, ids: List<String>) = music.changeGap { it.copy(byHand = it.byHand + (key to ids)) }

    /** Back to what the settings give. */
    fun asUsual(key: String) = music.changeGap { it.copy(byHand = it.byHand - key) }

    /** Other songs from the mix. */
    fun others(key: String) = music.changeGap { it.copy(byHand = it.byHand - key, drawn = it.drawn - key, heard = it.heard + it.drawn[key].orEmpty()) }
}
