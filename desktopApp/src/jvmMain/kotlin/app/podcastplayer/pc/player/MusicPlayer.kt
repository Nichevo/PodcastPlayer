package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookMeter
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.Gaps
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.random.Random

enum class Repeat(val label: String) { OFF("Repeat"), ALL("Repeat all"), ONE("Repeat this song") }

/** From one song to the next. */
enum class Join(val label: String) { NONE("No gap"), BLEND("Blend"), PAUSE("Short pause") }

/** What the player bar shows for music. */
data class MusicNow(
    val song: Song? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** Everything that plays, in order, and which one is on. */
    val queue: List<String> = emptyList(),
    val index: Int = 0,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    /** Set while this is the music between podcasts: the episode that comes after it ("" if none). */
    val then: String? = null,
    val error: String? = null,
)

/** Plays songs, always at their own speed. They don't count in the podcast stats. */
class MusicPlayer(
    private val music: Music,
    private val scope: CoroutineScope,
    private val turn: Turn = Turn(),
    private val random: Random = Random.Default,
    /** The file with a song's parts, if it's split. */
    private val parts: (String) -> java.io.File? = { null },
) {
    private val audio = AudioEngine("song")
    private val _now = MutableStateFlow(MusicNow())
    val now: StateFlow<MusicNow> = _now
    /** The queue as it was before shuffling. */
    private var plain: List<String> = emptyList()
    /** Goes up with each song that's started: one that's still being opened when the next is asked for is dropped. */
    private var opening = 0
    /** A song is being looked up and measured, and will play (or not) when that's done. */
    private var starting = false
    private var counted = false
    /** As many joins as were seen to (see [AudioState.joined]), and the song that was put behind this one. */
    private var joined = 0
    private var behind: Behind? = null
    /** Songs in a row that couldn't be played. */
    private var failed = 0
    private var wasPlaying = false
    private val meter = BookMeter()
    /** Listening that isn't written down yet. */
    private var listenedMs = 0L

    /** Music between two podcasts, and what was in the player before it. */
    private class Pause(val before: MusicNow, val counted: Boolean, val plain: List<String>, val onSong: (String) -> Unit, val done: () -> Unit)
    private var pause: Pause? = null

    private data class Behind(val id: String, val join: Join, val fadeOut: Boolean, val parts: Boolean)

    /** When play was pressed, until it's heard; and when the file and its loudness were there. */
    private var pressedAt = 0L
    private var readyAt = 0L
    /** The song that plays comes from its parts. */
    private var fromParts = false
    /** How loud and how it fades, for going over to the parts halfway. */
    private var shaped: (Long) -> List<String> = { emptyList() }

    init {
        scope.launch { Prefs.flow.collect { audio.eq = it.musicEq } }
        turn.onChange { giveWay() }
        scope.launch {
            while (scope.isActive) {
                delay(300)
                tick()
            }
        }
    }

    @Synchronized
    private fun giveWay() {
        if (turn.holder == Turn.Who.MUSIC) return
        catchUp()
        // Another episode was started by hand: the music before it is over.
        if (pause != null && turn.holder == Turn.Who.PODCAST) { leavePause(); return }
        if (_now.value.playing) hold()
    }

    /** Plays [ids], from [first] on (or from a random one when shuffling). */
    @Synchronized
    fun play(ids: List<String>, first: String? = null, shuffle: Boolean = _now.value.shuffle) {
        if (ids.isEmpty()) return
        catchUp()
        writeDown()
        pause = null
        failed = 0
        plain = ids
        val start = first ?: if (shuffle) ids.random(random) else ids.first()
        val queue = if (shuffle) mixed(ids, start) else ids
        _now.value = _now.value.copy(queue = queue, shuffle = shuffle, then = null)
        open(queue.indexOf(start).coerceAtLeast(0))
    }

    private fun mixed(ids: List<String>, start: String) = listOf(start) + (ids - start).shuffled(random)

    @Synchronized
    fun jump(index: Int) { catchUp(); if (index in _now.value.queue.indices) { leaveSong(); failed = 0; open(index) } }

    /** Right after the song that's on, or now if nothing is. */
    @Synchronized
    fun playNext(ids: List<String>) = insert(ids, next = true)

    @Synchronized
    fun addToQueue(ids: List<String>) = insert(ids, next = false)

    private fun insert(ids: List<String>, next: Boolean) {
        catchUp()
        val n = _now.value
        if (n.song == null) { play(ids, shuffle = false); return }
        val current = n.queue[n.index]
        val new = ids.filter { it != current }
        fun List<String>.with(): List<String> {
            val rest = filter { it !in new }
            val at = if (next) rest.indexOf(current) + 1 else rest.size
            return rest.take(at) + new + rest.drop(at)
        }
        plain = plain.with()
        val queue = n.queue.with()
        _now.value = n.copy(queue = queue, index = queue.indexOf(current))
    }

    /** Takes a song that's still to come out of the queue. */
    @Synchronized
    fun dequeue(index: Int) {
        val asked = _now.value.queue.getOrNull(index) ?: return
        catchUp()
        val n = _now.value
        if (index == n.index || n.queue.getOrNull(index) != asked) return
        val id = n.queue[index]
        plain = plain - id
        _now.value = n.copy(queue = n.queue.filterIndexed { i, _ -> i != index }, index = if (index < n.index) n.index - 1 else n.index)
    }

    /** Takes songs that are still to come out of the queue. The one that's playing goes on to its end. */
    @Synchronized
    fun drop(ids: Set<String>) {
        catchUp()
        val n = _now.value
        if (n.queue.filterIndexed { i, id -> i != n.index && id in ids }.isEmpty()) return
        plain = plain.filter { it !in ids || it == n.queue.getOrNull(n.index) }
        _now.value = n.copy(queue = n.queue.filterIndexed { i, id -> i == n.index || id !in ids }, index = n.index - n.queue.take(n.index).count { it in ids })
    }

    /** Opens the song at [index]. What takes time (the drive, the measuring) happens beside the window. */
    private fun open(index: Int, at: Long = 0, play: Boolean = true) {
        val n = _now.value
        val id = n.queue.getOrNull(index) ?: return
        val song = music.data.value.byId[id]
        writeDown()
        audio.close()
        val mine = ++opening
        pressedAt = if (play) System.nanoTime() else 0
        behind = null
        starting = play
        // Going on halfway: it counts as played once, whether that was before or is still to come.
        if (at <= 0) counted = false
        wasPlaying = false
        _now.value = n.copy(song = song ?: n.song, index = index, playing = play, positionMs = at, error = null)
        if (!play) return
        turn.take(Turn.Who.MUSIC)
        val fadeIn = pause != null && index == 0
        val fadeOut = pause != null && index == n.queue.lastIndex
        val coming = n.queue.getOrNull(index + 1)
        scope.launch(Dispatchers.IO) {
            val file = music.file(id)?.takeIf { it.exists() }
            val gain = if (file != null && Prefs.value.musicLevel) music.gain(id) else 0.0
            synchronized(this@MusicPlayer) {
                if (mine != opening) return@launch
                val go = starting
                starting = false
                readyAt = System.nanoTime()
                if (file == null || song == null) broken("Its file isn't there. Is the drive it's on connected?")
                else {
                    shaped = { from -> filters(song.durationMs, from, gain, fadeIn, fadeOut) }
                    val split = split(id)
                    fromParts = split != null
                    audio.load((split ?: file).path, _now.value.positionMs, 1f, go, if (split != null) mixed(id) else null, shaped)
                    wasPlaying = go
                }
            }
            // The next one starts at once when it has been measured before.
            if (coming != null && Prefs.value.musicLevel) runCatching { music.gain(coming) }
        }
    }

    /** A song's parts, if they're there and it isn't played as it was made: then its own file sounds best. */
    private fun split(id: String): java.io.File? = if (music.data.value.shared.mix(id).asMade) null else parts(id)

    private fun mixed(id: String) = { music.data.value.shared.mix(id) }

    /** A part of a song was made louder or softer, or its parts are there now. What plays from its parts hears it by itself. */
    @Synchronized
    fun mixChanged(id: String) {
        catchUp()
        val n = _now.value
        if (n.song?.id != id || fromParts || starting || audio.state.value.source == null) return
        val split = split(id) ?: return
        behind = null
        fromParts = true
        audio.load(split.path, current(), 1f, n.playing, mixed(id), shaped)
        wasPlaying = n.playing
    }

    private fun current(): Long = if (audio.state.value.source == null) _now.value.positionMs else audio.position()

    @Synchronized
    fun toggle() {
        catchUp()
        val n = _now.value
        if (n.song == null) return
        if (n.playing) { hold(); return }
        failed = 0
        turn.take(Turn.Who.MUSIC)
        val s = audio.state.value
        if (s.source == null || s.ended || s.error != null) open(n.index, if (s.ended) 0 else n.positionMs)
        else { audio.play(); wasPlaying = true; publish() }
    }

    private fun hold() {
        writeDown()
        starting = false
        behind = null
        audio.pause()
        wasPlaying = false
        _now.value = _now.value.copy(playing = false, positionMs = current())
    }

    @Synchronized
    fun seekTo(ms: Long) {
        catchUp()
        val n = _now.value
        val song = n.song ?: return
        val to = ms.coerceIn(0, (song.durationMs - 500).coerceAtLeast(0))
        behind = null
        if (audio.state.value.source != null) audio.seek(to)
        _now.value = _now.value.copy(positionMs = to)
    }

    fun skip(deltaMs: Long) = seekTo(current() + deltaMs)

    @Synchronized
    fun next() { catchUp(); if (_now.value.song != null) { leaveSong(); failed = 0; forward(byHand = true) } }

    /** Back to this song's start, or to the one before within its first seconds. */
    @Synchronized
    fun previous() {
        catchUp()
        val n = _now.value
        if (n.song == null) return
        if (current() > 4_000 || n.index == 0) seekTo(0) else jump(n.index - 1)
    }

    private fun forward(byHand: Boolean) {
        val n = _now.value
        when {
            n.index < n.queue.lastIndex -> open(n.index + 1)
            pause != null -> finishPause()
            n.repeat != Repeat.OFF && failed < n.queue.size -> open(0)
            else -> {
                // The end: back at the start, ready to be played again.
                open(0, play = false)
                if (!byHand) turnedOff()
            }
        }
    }

    private fun turnedOff() { _now.value = _now.value.copy(playing = false, positionMs = 0) }

    @Synchronized
    fun setShuffle(on: Boolean) {
        catchUp()
        val n = _now.value
        if (on == n.shuffle || pause != null) return
        val current = n.queue.getOrNull(n.index)
        val queue = if (current == null) n.queue else if (on) mixed(plain, current) else plain
        _now.value = n.copy(shuffle = on, queue = queue, index = queue.indexOf(current).coerceAtLeast(0))
    }

    @Synchronized
    fun setRepeat(to: Repeat) { _now.value = _now.value.copy(repeat = to) }

    /** Puts the music away: the podcasts or the book have the player bar again. */
    @Synchronized
    fun close() {
        catchUp()
        writeDown()
        opening++
        starting = false
        pause = null
        audio.close()
        plain = emptyList()
        _now.value = MusicNow(shuffle = _now.value.shuffle, repeat = _now.value.repeat)
    }

    // ---------- Between podcasts ----------

    /** Plays [ids], and calls [done] when they're over. [then] is the title of the episode after them. */
    @Synchronized
    fun between(ids: List<String>, then: String, onSong: (String) -> Unit, done: () -> Unit) {
        catchUp()
        val at = current()
        writeDown()
        pause = Pause(_now.value.copy(playing = false, positionMs = at), counted, plain, onSong, done)
        failed = 0
        _now.value = MusicNow(queue = ids, then = then, shuffle = _now.value.shuffle, repeat = _now.value.repeat)
        open(0)
    }

    /** Enough music: on to the podcast. */
    @Synchronized
    fun toPodcast() { catchUp(); if (pause != null) { leaveSong(); finishPause() } }

    private fun finishPause() {
        val done = pause?.done
        leavePause()
        // Beside this one: the podcasts' player never waits for this one while this waits for it.
        if (done != null) scope.launch(Dispatchers.IO) { done() }
    }

    /** What was in the player before the podcast is there again, waiting. */
    private fun leavePause() {
        val p = pause ?: return
        writeDown()
        pause = null
        opening++
        starting = false
        audio.close()
        plain = p.plain
        counted = p.counted
        _now.value = p.before
    }

    // ---------- From one song to the next ----------

    /** Which one comes by itself after the song that's on. */
    private fun coming(n: MusicNow = _now.value): Int? = when {
        n.repeat == Repeat.ONE && pause == null -> n.index
        n.index < n.queue.lastIndex -> n.index + 1
        n.repeat == Repeat.ALL && pause == null -> 0
        else -> null
    }

    /** Near the end of a song the next one is opened and put behind it, so the sound doesn't stop in between. */
    private fun lineUp() {
        val n = _now.value
        val song = n.song ?: return
        // Changed after it was put there: that's put right whenever it is.
        if (audio.following == null && song.durationMs - current() > AHEAD_MS) return
        val next = coming(n)
        val id = next?.let(n.queue::get)
        val other = id?.let { music.data.value.byId[it] }
        val want = other?.let { Behind(id, how(song, it, Prefs.value.musicJoin), fadeOut = pause != null && next == n.queue.lastIndex, parts = split(id) != null) }
        if (want == audio.following) return
        if (want == null) { behind = null; audio.follow(null); return }
        if (want == behind) return
        behind = want
        val mine = opening
        scope.launch(Dispatchers.IO) {
            val file = music.file(id)?.takeIf { it.exists() }
            val gain = if (file != null && Prefs.value.musicLevel) music.gain(id) else 0.0
            synchronized(this@MusicPlayer) {
                if (behind != want || mine != opening) return@launch
                // One that isn't there is found out about when its turn comes.
                audio.follow(
                    file?.let {
                        val split = if (want.parts) split(id) else null
                        Follow(
                            want, (split ?: it).path, { from -> filters(other.durationMs, from, gain, fadeIn = false, want.fadeOut) },
                            blendMs = if (want.join == Join.BLEND) minOf(BLEND_MS.toLong(), song.durationMs / 3, other.durationMs / 3).toInt() else 0,
                            pauseMs = if (want.join == Join.PAUSE) PAUSE_MS else 0,
                            mix = if (split != null) mixed(id) else null,
                        )
                    },
                )
            }
        }
    }

    /** The song behind the last one is playing by now: the rest is told. */
    private fun catchUp() {
        audio.position()
        val s = audio.state.value
        if (s.joined == joined) return
        joined = s.joined
        val now = behind
        behind = null
        fromParts = now?.parts == true
        writeDown(play = !counted)
        leaveSong()
        counted = false
        failed = 0
        val n = _now.value
        val index = coming(n)?.takeIf { n.queue[it] == now?.id } ?: n.queue.indexOf(now?.id).takeIf { it >= 0 } ?: return
        _now.value = n.copy(song = music.data.value.byId[now?.id] ?: n.song, index = index, positionMs = current(), error = null)
        val id = n.queue.getOrNull(index + 1)
        if (id != null && Prefs.value.musicLevel) scope.launch(Dispatchers.IO) { runCatching { music.gain(id) } }
    }

    // ---------- Each moment ----------

    /** The time since the moment before. Half a song, or four minutes, makes it a play. */
    private fun count() {
        val n = _now.value
        val song = n.song ?: return
        listenedMs += meter.beat(true, System.nanoTime() / 1_000_000)
        if (!counted && current() >= minOf(song.durationMs / 2, 240_000)) writeDown(play = true)
        else if (listenedMs > 60_000) writeDown()
    }

    /** Before anything changes about what's playing, so the time goes to the right song. */
    private fun writeDown(play: Boolean = false) {
        // Still playing up to here when it's paused or changed between two moments.
        listenedMs += meter.beat(play || audio.state.value.playing, System.nanoTime() / 1_000_000)
        val id = _now.value.song?.id
        if (play) counted = true
        if (id != null && (listenedMs > 0 || play)) music.listened(id, listenedMs, play, between = pause != null)
        listenedMs = 0
    }

    private fun leaveSong() {
        val id = _now.value.song?.id ?: return
        pause?.onSong?.invoke(id)
    }

    /** This one can't be played: on to the next, unless none of them can. */
    private fun broken(why: String) {
        failed++
        val n = _now.value
        if (failed < 8 && n.queue.size > 1 && (n.index < n.queue.lastIndex || pause != null)) forward(byHand = false)
        else if (pause != null) finishPause()
        else { audio.close(); _now.value = n.copy(playing = false, error = why) }
    }

    /** A slow start is written down, with what took the time. */
    private fun heard() {
        if (pressedAt == 0L) return
        val all = (System.nanoTime() - pressedAt) / 1_000_000
        val before = (readyAt - pressedAt) / 1_000_000
        pressedAt = 0
        if (all > 1_500) scope.launch(Dispatchers.IO) { runCatching { AppFiles.logFile.appendText("${java.time.Instant.now()} A song took $all ms to start, $before ms of it to find and measure it\n") } }
    }

    private fun publish() {
        val s = audio.state.value
        _now.value = _now.value.copy(playing = s.playing || starting, positionMs = current())
    }

    @Synchronized
    private fun tick() {
        catchUp()
        val n = _now.value
        if (n.song == null || starting) return
        val s = audio.state.value
        if (s.source == null) return
        if (s.playing) { if (current() > n.positionMs) { failed = 0; heard() }; count(); publish(); lineUp(); return }
        if (!wasPlaying) return
        wasPlaying = false
        when {
            s.ended -> {
                writeDown(play = !counted)
                leaveSong()
                if (n.repeat == Repeat.ONE && pause == null) open(n.index) else forward(byHand = false)
            }
            s.noSound -> { writeDown(); _now.value = n.copy(playing = false, positionMs = s.positionMs, error = s.error) }
            s.error != null -> broken(s.error)
            else -> publish()
        }
    }

    companion object {
        /** How long before a song ends the next one is opened: a drive may have to wake up. */
        private const val AHEAD_MS = 20_000L
        private const val BLEND_MS = 5_000
        private const val PAUSE_MS = 2_000

        /** An album that runs on isn't blended: there the songs were made to follow each other. */
        internal fun how(a: Song, b: Song, chosen: Join): Join =
            if (chosen == Join.BLEND && a.albumId == b.albumId && a.track > 0 && (a.disc == b.disc && b.track == a.track + 1 || b.disc == a.disc + 1 && b.track == 1)) Join.NONE else chosen

        /** What's done to a song's sound when it's played from [from]: its loudness, and fades at the edges of a podcast. */
        internal fun filters(durationMs: Long, from: Long, gainDb: Double, fadeIn: Boolean, fadeOut: Boolean): List<String> = buildList {
            fun n(v: Double) = String.format(Locale.ROOT, "%.2f", v)
            if (gainDb != 0.0) add("volume=${n(gainDb)}dB")
            // Made louder, its peaks could go over the top.
            if (gainDb > 0) add("alimiter=limit=0.95:level=disabled:latency=1")
            if (fadeIn && from < 1_000) add("afade=t=in:d=1.5")
            if (fadeOut) add("afade=t=out:st=${n(((durationMs - from) / 1000.0 - 3).coerceAtLeast(0.0))}:d=3")
        }
    }
}

/**
 * Music between podcasts: chooses it ahead for what's in Up Next, plays it when an episode ends, and
 * then goes on with the next one.
 */
class BetweenPodcasts(
    private val music: Music,
    private val songs: MusicPlayer,
    private val lib: Library,
    private val player: Player,
    private val scope: CoroutineScope,
    private val random: Random = Random.Default,
) {
    private val _gaps = MutableStateFlow<Map<String, Gap>>(emptyMap())
    /** The music after each episode in Up Next, by episode. */
    val gaps: StateFlow<Map<String, Gap>> = _gaps

    private data class Seen(val queue: List<String>, val songs: List<Song>, val playlists: List<Playlist>, val between: Between, val gap: GapState, val never: Set<String>, val away: Set<String>)

    fun start() {
        player.music = ::after
        scope.launch {
            combine(lib.data, music.data, player.now) { l, m, n -> Seen(listOfNotNull(n.episode?.key) + (l.upNext - n.episode?.key.orEmpty()), m.songs, m.playlists, m.between, m.gap, m.never, m.away) }
                .distinctUntilChanged().collect { plan() }
        }
    }

    private fun queue(): List<SyncEpisode> = listOfNotNull(player.now.value.episode).let { now -> now + lib.data.value.queue().filter { e -> now.none { it.key == e.key } } }

    /** The songs a mix is made from, and the set songs. */
    private fun pool(d: MusicData): Pair<List<Song>, List<Song>> {
        val b = d.between
        val here = { s: Song -> s.id !in d.away }
        if (!b.on) return emptyList<Song>() to emptyList()
        if (b.inOrder) return emptyList<Song>() to d.playlist(b.list)?.let(d::songs).orEmpty().filter(here)
        val all = if (b.from.isEmpty()) d.songs else d.playlists.filter { it.id in b.from }.flatMap(d::songs).distinctBy { it.id }
        return all.filter { here(it) && it.id !in d.never } to emptyList()
    }

    @Synchronized
    fun plan() {
        val d = music.data.value
        val stops = queue().map { e -> Gaps.Stop(e.key, listenMs(e)) }
        val (mix, list) = pool(d)
        val (gaps, state) = Gaps.plan(stops, d.between, d.gap, mix, list, random)
        // Nothing is loaded for a moment when the app starts, or between two episodes: what was chosen by hand is kept.
        val hand = d.gap.byHand.filterKeys { k -> lib.data.value.episodes[k]?.played == false }
        _gaps.value = gaps
        // Songs that were picked in the meantime stay: then it's planned again.
        if (state.copy(byHand = hand) != d.gap) music.changeGap { if (it == d.gap) state.copy(byHand = hand) else it }
    }

    private fun listenMs(e: SyncEpisode): Long = ((e.durationMs ?: 0) / lib.speedFor(e)).toLong()

    /** [e] has ended. Gives what starts the music after it, or null if there's none. */
    @Synchronized
    private fun after(e: SyncEpisode): (() -> Unit)? {
        val d = music.data.value
        val gap = _gaps.value[e.key]
        val list = pool(d).second
        music.changeGap { Gaps.ended(it, e.key, listenMs(e), gap) }
        val ids = gap?.songs?.filter { it in d.byId }.orEmpty()
        if (ids.isEmpty()) return null
        val then = lib.data.value.queue().firstOrNull { it.key != e.key }?.title.orEmpty()
        return {
            // Beside the podcasts' player, which is still finishing the episode.
            scope.launch(Dispatchers.IO) {
                songs.between(ids, then, onSong = { id -> if (!gap!!.byHand) music.changeGap { Gaps.heard(it, id, d.between, list) } }) { player.carryOn(e.key) }
            }
        }
    }

    /** What's playing, or comes first: "after the current podcast". */
    fun current(): SyncEpisode? = queue().firstOrNull()

    /** Songs chosen for after one episode. More of them are added to the ones chosen before. */
    fun add(key: String, ids: List<String>) = music.changeGap { it.copy(byHand = it.byHand + (key to (it.byHand[key].orEmpty() + ids).distinct())) }

    fun set(key: String, ids: List<String>) = music.changeGap { it.copy(byHand = it.byHand + (key to ids)) }

    /** Back to what the settings give. */
    fun asUsual(key: String) = music.changeGap { it.copy(byHand = it.byHand - key) }

    /** Other songs from the mix. */
    fun others(key: String) = music.changeGap { it.copy(byHand = it.byHand - key, drawn = it.drawn - key, heard = it.heard + it.drawn[key].orEmpty()) }
}
