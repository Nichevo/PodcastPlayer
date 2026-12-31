package app.podcastplayer.pc.player

import app.podcastplayer.core.music.Song
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

/** A song that's split: how long it was then, and the space its parts take. */
@Serializable
data class SplitSong(val ms: Long, val bytes: Long)

data class PartsState(
    val known: Map<String, SplitSong> = emptyMap(),
    /** The song that's being split, and how far it is. */
    val now: String? = null,
    val far: Float = 0f,
    /** Songs still to be split, with this one. */
    val left: Int = 0,
    /** Something that comes first: "Getting the splitter, 20 of 165 MB". */
    val step: String? = null,
    /** Why it isn't going on. */
    val problem: String? = null,
    /** Asked for by hand. */
    val asked: List<String> = emptyList(),
    /** Couldn't be split. */
    val failed: Set<String> = emptySet(),
)

/** Does the splitting itself, so a test can stand in for it. */
interface Splits : AutoCloseable {
    fun split(song: File, durationMs: Long, to: File, go: () -> Boolean, far: (Float) -> Unit): Boolean
}

/**
 * Splits the songs into vocals, drums, bass and the rest, one after another in the background. What's playing goes
 * first, then songs that were asked for, that go to the phone, have stars, are in a playlist or were played, and then,
 * if that was chosen, all others.
 */
class SongParts(
    private val music: Music,
    private val free: () -> Long = { AppFiles.musicParts.usableSpace },
    private val open: (go: () -> Boolean, step: (String) -> Unit) -> Splits = { go, step ->
        val cores = Runtime.getRuntime().availableProcessors()
        // Half of the processor at most: this can run for days.
        SplitApart(SplitModel.get(go, step), (cores / 2).coerceIn(1, 8))
    },
) {
    private val index get() = File(AppFiles.dir, "music-parts.json")
    private val _state = MutableStateFlow(PartsState(AppFiles.read(index) { SyncFiles.json.decodeFromString(INDEX, it) }.orEmpty()))
    val state: StateFlow<PartsState> = _state

    /** The song that's in the player. */
    var playing: () -> String? = { null }
    /** Called when a song has been split. */
    var ready: (String) -> Unit = {}

    /** The parts of a song, if it's split. */
    fun file(id: String): File? = if (id in _state.value.known) File(AppFiles.musicParts, "$id.mka").takeIf { it.exists() } else null

    // ---------- In the background ----------

    private val bell = Object()
    private var splitter: Splits? = null
    @Volatile private var fresh = true
    @Volatile private var quietUntil = 0L

    fun start() {
        thread(isDaemon = true, name = "music-parts", priority = Thread.MIN_PRIORITY) {
            while (true) {
                val more = try { step() } catch (_: Exception) { false }
                if (!more) synchronized(bell) { bell.wait(15_000) }
            }
        }
    }

    /** Something else is playing, or the setting was changed. */
    fun wake() = synchronized(bell) { bell.notifyAll() }

    /** The folders were looked through. */
    fun looked() { fresh = true; wake() }

    /** Splits these before the others, also when the rest isn't split. */
    fun ask(ids: Collection<String>) {
        _state.update { it.copy(asked = (it.asked + ids).distinct().filter { id -> id !in it.known }, failed = it.failed - ids.toSet()) }
        quietUntil = 0
        wake()
    }

    /** Not too short to matter, and not a whole concert or mix. */
    fun usual(s: Song) = s.durationMs in 20_000..12 * 60_000

    /** The songs that are split without being asked for. */
    fun target(d: MusicData): List<Song> = d.songs.filter { usual(it) && (Prefs.value.songPartsAll || it.id in d.favourites) }

    private fun due(d: MusicData, st: PartsState): List<Song> {
        val on = Prefs.value.songParts
        val first = playing()
        val asked = st.asked.toSet()
        fun rank(s: Song): Int? = when {
            s.id in asked -> if (s.id == first) 0 else 1
            s.id in d.partsWanted -> 2
            !on || !usual(s) -> null
            s.id == first -> 0
            s.id in d.starred -> 3
            s.id in d.favourites -> 4
            Prefs.value.songPartsAll -> 5
            else -> null
        }
        return d.songs.filter { s -> s.id !in d.away && s.id !in st.failed && st.known[s.id].let { it == null || abs(it.ms - s.durationMs) > 3_000 } }
            .mapNotNull { s -> rank(s)?.let { s to it } }.sortedWith(compareBy({ it.second }, { -it.first.addedAt })).map { it.first }
    }

    /** Does the next song; false when there's nothing to do for now. */
    internal fun step(): Boolean {
        val d = music.data.value
        if (fresh) { fresh = false; tidy(d) }
        val todo = due(d, _state.value)
        val s = todo.firstOrNull()
        if (s == null || System.currentTimeMillis() < quietUntil) {
            splitter?.close(); splitter = null
            _state.update { it.copy(now = null, left = todo.size, step = null, problem = if (s == null) null else it.problem) }
            return false
        }
        if (free() < KEEP_FREE) return stuck("Waiting: less than ${KEEP_FREE / 1_000_000_000} GB is free on the drive")
        val from = music.file(s.id)?.takeIf { it.exists() }
        if (from == null) { fail(s.id); return true }
        val go = {
            val asked = _state.value.asked
            // Someone waits for the song that plays: this one starts over after it.
            (s.id in asked || playing() !in asked) && (Prefs.value.songParts || s.id in asked || s.id in music.data.value.partsWanted)
        }
        _state.update { it.copy(now = s.id, far = 0f, left = todo.size, problem = null) }
        val with = splitter ?: try {
            open(go) { step -> _state.update { it.copy(step = step) } }.also { splitter = it }
        } catch (e: Throwable) {
            if (!go()) { _state.update { it.copy(now = null, step = null) }; return true }
            return stuck("Couldn't start splitting: ${e.message ?: e.javaClass.simpleName}")
        }
        _state.update { it.copy(step = null) }
        val to = File(AppFiles.musicParts, "${s.id}.mka")
        val done = try { with.split(from, s.durationMs, to, go) { far -> _state.update { it.copy(far = far) } } } catch (_: Exception) { fail(s.id); return true }
        if (done) {
            _state.update { it.copy(known = it.known + (s.id to SplitSong(s.durationMs, to.length())), asked = it.asked - s.id, now = null) }
            save()
            ready(s.id)
        } else _state.update { it.copy(now = null) }
        return true
    }

    private fun stuck(why: String): Boolean {
        quietUntil = System.currentTimeMillis() + 10 * 60_000
        splitter?.close(); splitter = null
        _state.update { it.copy(now = null, step = null, problem = why) }
        return false
    }

    private fun fail(id: String) = _state.update { it.copy(failed = it.failed + id, asked = it.asked - id, now = null) }

    // ---------- Keeping them ----------

    /** Parts of songs that are gone. Not while a folder isn't there, or isn't read yet. */
    private fun tidy(d: MusicData) {
        _state.update { it.copy(failed = emptySet()) }
        if (!music.looked || d.scanning != null || d.missing.isNotEmpty() || d.songs.isEmpty()) return
        val here = d.files.mapTo(HashSet()) { it.song.id }
        remove(_state.value.known.keys - here)
        AppFiles.musicParts.listFiles().orEmpty().filter { it.nameWithoutExtension.substringBefore('.') !in _state.value.known }.forEach { it.delete() }
    }

    private fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        _state.update { it.copy(known = it.known - ids) }
        save()
        ids.forEach { File(AppFiles.musicParts, "$it.mka").delete() }
    }

    /** Takes all parts off the drive. */
    fun removeAll() = remove(_state.value.known.keys)

    @Synchronized
    private fun save() { runCatching { AppFiles.writeAtomic(index, SyncFiles.json.encodeToString(INDEX, _state.value.known)) } }

    /** Songs that go by another id since their tags were changed. */
    internal fun moved(to: Map<String, String>) {
        for ((was, id) in to) {
            val w = _state.value.known[was] ?: continue
            if (id in _state.value.known || !File(AppFiles.musicParts, "$was.mka").renameTo(File(AppFiles.musicParts, "$id.mka"))) continue
            _state.update { it.copy(known = it.known - was + (id to w)) }
        }
        save()
    }

    private companion object {
        val INDEX = MapSerializer(String.serializer(), SplitSong.serializer())
        const val KEEP_FREE = 20_000_000_000L
    }
}
