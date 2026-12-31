package app.podcastplayer.pc.player

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.music.LrcLib
import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.LyricsFrom
import app.podcastplayer.core.music.LyricsTags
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
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.concurrent.thread

/** What's known about a song's words. The words themselves are in a file of their own. */
@Serializable
data class Words(
    /** Where they came from; null when there are none. */
    val from: LyricsFrom? = null,
    /** They follow the music. */
    val timed: Boolean = false,
    /** LRCLIB says nobody sings in it. */
    val instrumental: Boolean = false,
    /** Changes when the words do. */
    val hash: String = "",
    /** The song's file, and the .lrc beside it, as they were when they were looked through. */
    val file: Long = 0,
    /** When LRCLIB was last asked. */
    val askedAt: Long = 0,
    /** Chosen, pasted or taken away by hand: stays as it is. */
    val byHand: Boolean = false,
)

data class WordsState(
    val known: Map<String, Words> = emptyMap(),
    /** A song that's being looked for by hand. */
    val asking: String? = null,
    /** LRCLIB couldn't be asked. */
    val problem: String? = null,
    /** Songs are still to be looked for. */
    val busy: Boolean = false,
)

/**
 * Finds the words of the songs: in the song's file or a .lrc beside it first, then at LRCLIB, one song after
 * another in the background. What's playing goes first. Each is asked for once, and kept.
 */
class SongWords(
    private val music: Music,
    private val site: String = System.getenv("PODCASTPLAYER_LRCLIB") ?: LrcLib.SITE,
    /** Between two questions: it's a free service. */
    private val restMs: Long = 1_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(WordsState(AppFiles.read(index) { SyncFiles.json.decodeFromString(INDEX, it) }.orEmpty()))
    val state: StateFlow<WordsState> = _state

    /** The song that's in the player. */
    var playing: () -> String? = { null }

    private val index get() = File(AppFiles.dir, "music-lyrics.json")

    /** What the phone gets, and the player shows. */
    fun file(id: String): File = File(AppFiles.musicLyrics, "$id.json")

    fun of(id: String): Lyrics? = if (_state.value.known[id]?.from == null) null else runCatching { Lyrics.parse(file(id).readText()) }.getOrNull()

    /** The songs among [ids] that have words, with a name for what they are now. */
    fun ready(ids: Set<String>): Map<String, String> = _state.value.known.filter { (id, w) -> w.from != null && id in ids }.mapValues { it.value.hash }

    // ---------- In the background ----------

    private val bell = Object()
    /** Files are looked through once after each look through the folders. */
    @Volatile private var fresh = true
    @Volatile private var quietUntil = 0L

    fun start() {
        thread(isDaemon = true, name = "music-lyrics", priority = Thread.MIN_PRIORITY) {
            while (true) {
                val more = try { step() } catch (_: Exception) { false }
                if (!more) synchronized(bell) { bell.wait(15_000) }
            }
        }
    }

    /** The folders were looked through. */
    fun looked() { fresh = true; wake() }

    /** Something else is playing, or the setting was changed. */
    fun wake() = synchronized(bell) { bell.notifyAll() }

    /** Files that were looked through since the last look through the folders, and couldn't be read. */
    private val done = HashSet<String>()

    /** Does the next song; false when there's nothing to do for now. */
    internal fun step(): Boolean {
        val d = music.data.value
        val first = playing()?.let { d.byId[it] }
        if (fresh) { fresh = false; done.clear() }
        val files = listOfNotNull(first) + d.songs
        for (s in files) {
            if (s.id in d.away || !done.add(s.id)) continue
            if (look(s)) { _state.update { it.copy(busy = true) }; return true }
        }
        if (!Prefs.value.lyrics || now() < quietUntil) { save(); _state.update { it.copy(busy = false) }; return false }
        val due = d.songs.filter { due(it) }
        val s = first?.takeIf { it in due } ?: due.minByOrNull { s -> if (s.id in d.wanted) 0 else if (s.id in d.starred) 1 else 2 }
        if (s == null) { save(); _state.update { it.copy(busy = false, problem = null) }; return false }
        _state.update { it.copy(busy = true) }
        ask(s)
        Thread.sleep(restMs)
        return true
    }

    private fun due(s: Song): Boolean {
        val w = _state.value.known[s.id]
        return s.artist.isNotBlank() && s.durationMs in 20_000..20 * 60_000 && !(w != null && (w.byHand || w.timed || w.instrumental || w.askedAt > now() - AGAIN))
    }

    private fun beside(f: File): File? = listOf("lrc", "LRC").map { File(f.parentFile, f.nameWithoutExtension + "." + it) }.firstOrNull { it.isFile }

    /** Looks in the song's own file, if it's another than last time. True when it was. */
    private fun look(s: Song, again: Boolean = false): Boolean {
        val f = music.file(s.id)?.takeIf { it.exists() } ?: return false
        val lrc = beside(f)
        val stamp = f.lastModified() + (lrc?.lastModified() ?: 0)
        val w = _state.value.known[s.id] ?: Words()
        if (!again && (w.byHand || w.file == stamp)) return false
        val probed = BookScan.probe(f, f.name) ?: return true
        val found = listOfNotNull(lrc?.takeIf { it.length() < 1_000_000 }?.let { Lyrics.of(music.text(it.readBytes()), LyricsFrom.FILE) }, Lyrics.of(LyricsTags.of(probed.tags), LyricsFrom.FILE))
            .let { l -> l.firstOrNull { it.timed } ?: l.firstOrNull() }
        when {
            // Words from LRCLIB that follow the music stay over ones in the file that don't.
            found != null && (found.timed || !w.timed || w.from == LyricsFrom.FILE) -> put(s.id, found, w.copy(file = stamp))
            found == null && w.from == LyricsFrom.FILE -> put(s.id, null, w.copy(file = stamp))
            else -> note(s.id, w.copy(file = stamp))
        }
        return true
    }

    /** Asks LRCLIB for a song. False when it couldn't be asked. */
    private fun ask(s: Song): Boolean {
        val hit = try {
            get(LrcLib.exact(s))?.let(LrcLib::one)?.takeIf { it.instrumental || it.lyrics != null }
                ?: LrcLib.pick(s, get(LrcLib.search(LrcLib.bare(s.title), s.artist))?.let(LrcLib::list).orEmpty())
        } catch (_: IOException) {
            return false
        }
        val w = (_state.value.known[s.id] ?: Words()).copy(askedAt = now())
        // Something was chosen by hand meanwhile.
        if (w.byHand) return true
        val found = hit?.lyrics
        when {
            found != null && (w.from == null || found.timed) -> put(s.id, found, w)
            hit?.instrumental == true && w.from == null -> note(s.id, w.copy(instrumental = true))
            else -> note(s.id, w)
        }
        _state.update { it.copy(problem = null) }
        return true
    }

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build() }

    /** Null when it has no such song. */
    private fun get(path: String): String? {
        fun wait(ms: Long, why: String): Nothing {
            quietUntil = now() + ms
            _state.update { it.copy(problem = why) }
            throw IOException(why)
        }
        val r = try {
            http.send(
                HttpRequest.newBuilder(URI(site + path)).header("User-Agent", "PodcastPlayer ${AppFiles.appVersion}").timeout(Duration.ofSeconds(60)).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
        } catch (_: IOException) {
            wait(10 * 60_000, "LRCLIB can't be reached now")
        }
        return when (r.statusCode()) {
            200 -> r.body()
            // It doesn't take the question either.
            404, 400 -> null
            429 -> wait((r.headers().firstValue("Retry-After").orElse("").toLongOrNull() ?: 60).coerceIn(1, 3_600) * 1000, "LRCLIB asks to wait a while")
            else -> wait(10 * 60_000, "LRCLIB doesn't answer well now (${r.statusCode()})")
        }
    }

    // ---------- By hand ----------

    private fun byHand(id: String, act: () -> Unit) {
        _state.update { it.copy(asking = id) }
        try { act() } finally { _state.update { it.copy(asking = null) }; save() }
    }

    /** "Look again": in the file and at LRCLIB. What was chosen by hand is let go. */
    fun again(s: Song) = byHand(s.id) {
        put(s.id, null, Words())
        look(s, again = true)
        if (_state.value.known[s.id]?.timed != true && s.artist.isNotBlank()) ask(s)
    }

    /** Songs with such a name at LRCLIB, for picking the right one. Throws when it can't be asked. */
    fun search(title: String, artist: String): List<LrcLib.Hit> = get(LrcLib.search(title.trim(), artist.trim()))?.let(LrcLib::list).orEmpty().filter { it.lyrics != null }.take(40)

    fun choose(id: String, l: Lyrics?) = byHand(id) { put(id, l, (_state.value.known[id] ?: Words()).copy(byHand = true)) }

    // ---------- Keeping them ----------

    private fun put(id: String, l: Lyrics?, w: Words) {
        if (l == null) file(id).delete() else AppFiles.writeAtomic(file(id), l.toJson())
        note(id, w.copy(from = l?.from, timed = l?.timed == true, instrumental = false, hash = l?.let { ExportManifest.hash(it.toJson()) }.orEmpty()))
    }

    private fun note(id: String, w: Words) {
        _state.update { it.copy(known = it.known + (id to w)) }
        changed = true
        if (now() - savedAt > 30_000) save()
    }

    @Volatile private var changed = false
    @Volatile private var savedAt = 0L

    @Synchronized
    internal fun save() {
        if (!changed) return
        changed = false
        savedAt = now()
        runCatching { AppFiles.writeAtomic(index, SyncFiles.json.encodeToString(INDEX, _state.value.known)) }.onFailure { changed = true }
    }

    /** Songs that go by another id since their tags were changed. */
    internal fun moved(to: Map<String, String>) {
        for ((was, id) in to) {
            val w = _state.value.known[was] ?: continue
            // A song that has words already keeps those.
            if (_state.value.known[id]?.from != null) continue
            if (w.from != null) { file(id).delete(); if (!file(was).renameTo(file(id))) continue }
            // Another title can be found where the old one wasn't.
            _state.update { it.copy(known = it.known - was + (id to if (w.from == null && !w.byHand) w.copy(askedAt = 0) else w)) }
            changed = true
        }
        save()
    }

    private companion object {
        val INDEX = MapSerializer(String.serializer(), Words.serializer())
        /** A song that isn't found is asked for again after this. */
        const val AGAIN = 90 * 86_400_000L
    }
}
