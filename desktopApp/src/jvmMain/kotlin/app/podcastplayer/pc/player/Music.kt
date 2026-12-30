package app.podcastplayer.pc.player

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.Loudness
import app.podcastplayer.core.music.M3u
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicDays
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongBuilder
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What the Music page shows. */
data class MusicData(
    val songs: List<Song> = emptyList(),
    val byId: Map<String, Song> = emptyMap(),
    val playlists: List<Playlist> = emptyList(),
    val plays: Map<String, SongPlays> = emptyMap(),
    /** Listening by day, for the stats. */
    val days: List<MusicDay> = emptyList(),
    /** Never in random mixes. */
    val never: Set<String> = emptySet(),
    val between: Between = Between(),
    val gap: GapState = GapState(),
    /** "Reading 12 of 2184" while looking through the folders. */
    val scanning: String? = null,
    /** Songs that were bought with copy protection, and folders that aren't there now (a drive that's off). */
    val locked: Int = 0,
    val missing: List<String> = emptyList(),
    /** How many songs each folder gave. */
    val folders: Map<String, Int> = emptyMap(),
    /** Songs in the folders that aren't there now. */
    val away: Set<String> = emptySet(),
    /** Goes up when a cover is made, so pictures load again. */
    val coversMade: Int = 0,
) {
    fun playlist(id: String?): Playlist? = playlists.firstOrNull { it.id == id }

    fun songs(p: Playlist): List<Song> = p.songs(byId, plays, System.currentTimeMillis())
}

/**
 * The music on this PC: finds the songs in the chosen folders, and keeps the playlists, what was
 * played, and what's set for between podcasts. The files themselves are only read.
 */
class Music {
    @Serializable
    private data class Cached(
        val folder: String, val path: String, val bytes: Long, val modifiedAt: Long, val durationMs: Long, val tags: Map<String, String>, val addedAt: Long,
    ) {
        val file: File get() = File(folder, path)
        fun song() = SongBuilder.build(path, tags, durationMs, bytes, addedAt)
    }

    @Serializable private data class CacheFile(val files: List<Cached> = emptyList())

    @Serializable
    private data class Saved(
        /** Null until there's a music folder: then the first playlists are made. */
        val playlists: List<Playlist>? = null,
        val plays: Map<String, SongPlays> = emptyMap(),
        val never: Set<String> = emptySet(),
        val between: Between = Between(),
        val gap: GapState = GapState(),
        /** By song: how much louder or softer it's played, as measured. */
        val gains: Map<String, Double> = emptyMap(),
    )

    private val cacheFile get() = File(AppFiles.dir, "music-files.json")
    /** Apart from the rest: it grows, and is written while music plays. */
    private val daysFile get() = File(AppFiles.dir, "music-days.json")
    private val savedFile get() = File(AppFiles.dir, "music.json")
    private var cache: Map<String, Cached> = emptyMap()
    private var made: Boolean
    /** Where each song is. */
    @Volatile private var files: Map<String, File> = emptyMap()
    private val gains = ConcurrentHashMap<String, Double>()

    private val _data = MutableStateFlow(MusicData())
    val data: StateFlow<MusicData> = _data

    /** Called when the folders changed: music isn't taken for audiobooks. */
    var foldersChanged: () -> Unit = {}

    init {
        val saved = runCatching { SyncFiles.json.decodeFromString(Saved.serializer(), savedFile.readText()) }.getOrDefault(Saved())
        cache = runCatching { SyncFiles.json.decodeFromString(CacheFile.serializer(), cacheFile.readText()) }.getOrDefault(CacheFile()).files.associateBy { it.file.path }
        made = saved.playlists != null
        gains += saved.gains
        val days = runCatching { SyncFiles.json.decodeFromString(ListSerializer(MusicDay.serializer()), daysFile.readText()) }.getOrDefault(emptyList())
        _data.value = MusicData(days = days, playlists = saved.playlists.orEmpty(), plays = saved.plays, never = saved.never, between = saved.between, gap = saved.gap)
        show(cache.values.filter { it.folder in folders() }, emptyList())
    }

    // ---------- Folders ----------

    fun folders(): List<String> = Prefs.value.musicFolders

    fun addFolder(folder: File) {
        if (folder.path !in folders()) Prefs.change { it.copy(musicFolders = it.musicFolders + folder.path) }
        if (!made) { made = true; change { it.copy(playlists = it.playlists + Playlist.first(System.currentTimeMillis())) } }
        rescan()
        foldersChanged()
    }

    fun removeFolder(folder: String) {
        Prefs.change { it.copy(musicFolders = it.musicFolders - folder) }
        rescan()
        foldersChanged()
    }

    fun file(id: String): File? = files[id]

    fun cover(song: Song, small: Boolean = true): File = File(AppFiles.musicCovers, if (small) "${song.albumId}-s.jpg" else "${song.albumId}.jpg")

    // ---------- Finding the songs ----------

    private val scanTurn = Any()
    @Volatile private var scanAsked = 0
    @Volatile private var scannedAt = 0L

    /** Looks through the folders again, in the background. A second call while it runs starts it over. */
    fun rescan() {
        val mine = synchronized(scanTurn) { ++scanAsked }
        thread(isDaemon = true, name = "music-scan") {
            synchronized(running) { if (mine == scanAsked) runCatching { scan(mine) } }
            _data.update { it.copy(scanning = if (mine == scanAsked) null else it.scanning) }
        }
    }
    private val running = Any()

    /** The page was opened: new files show up without asking. */
    fun lookAgain() { if (folders().isNotEmpty() && System.currentTimeMillis() - scannedAt > 15 * 60_000 && _data.value.scanning == null) rescan() }

    /** Looks through the folders now and then. Not often: it can wake up a network drive. */
    fun watchFolders() = thread(isDaemon = true, name = "music-folders") {
        while (true) {
            Thread.sleep(6 * 3_600_000L)
            if (folders().isNotEmpty()) rescan()
        }
    }

    private fun scan(mine: Int) {
        val folders = folders()
        val missing = folders.filter { !File(it).isDirectory }
        if (folders.isNotEmpty()) _data.update { it.copy(scanning = "Looking for music") }
        // Audiobooks in a folder of their own below the music stay out of it.
        val books = Prefs.value.bookFolders.orEmpty().toSet() - folders.toSet()
        var locked = 0
        val kept = ArrayList<Cached>()
        val fresh = ArrayList<Pair<String, File>>()
        val seen = HashSet<String>()
        for (folder in folders - missing.toSet()) {
            val found = BookScan.files(File(folder), skip = books, kinds = SongBuilder.AUDIO, lockedKinds = SongBuilder.LOCKED)
            locked += found.locked
            for (f in found.audio) {
                if (!seen.add(f.path)) continue
                val c = cache[f.path]
                if (c != null && c.folder == folder && c.bytes == f.length() && c.modifiedAt == f.lastModified()) kept += c else fresh += folder to f
            }
        }
        // A drive that's off keeps its songs in the lists.
        kept += cache.values.filter { it.folder in missing }
        val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "music-probe").apply { isDaemon = true } }
        try {
            val jobs = fresh.map { (folder, f) -> pool.submit(Callable { if (mine != scanAsked) null else read(folder, f) }) }
            var shownAt = System.currentTimeMillis()
            jobs.forEachIndexed { i, job ->
                _data.update { it.copy(scanning = "Reading ${i + 1} of ${jobs.size}") }
                runCatching { job.get() }.getOrNull()?.let { kept += it }
                // Show what there is without waiting for a big library to be read.
                if (mine == scanAsked && System.currentTimeMillis() - shownAt > 5_000) { show(kept, missing); shownAt = System.currentTimeMillis() }
            }
        } finally {
            pool.shutdownNow()
        }
        if (mine != scanAsked) return
        renamed(kept)
        cache = kept.associateBy { it.file.path }
        AppFiles.writeAtomic(cacheFile, SyncFiles.json.encodeToString(CacheFile.serializer(), CacheFile(kept)))
        show(kept, missing)
        _data.update { it.copy(locked = locked) }
        scannedAt = System.currentTimeMillis()
        covers(mine)
    }

    private fun read(folder: String, f: File): Cached? {
        val p = BookScan.probe(f, f.relativeTo(File(folder)).invariantSeparatorsPath) ?: return null
        // When it came onto the drive; its tags being edited later doesn't make it new.
        val added = cache[f.path]?.addedAt ?: runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java).creationTime().toMillis() }.getOrNull()?.takeIf { it > 0 } ?: p.modifiedAt
        return Cached(folder, p.path, p.bytes, p.modifiedAt, p.durationMs, p.tags.filterKeys { it in SongBuilder.TAGS }.mapValues { it.value.take(500) }, added)
    }

    /** A song whose tags were changed is another one by its id: the playlists and plays go along with the file. */
    private fun renamed(kept: List<Cached>) {
        val now = kept.associate { it.file.path to it.song().id }
        val ids = now.values.toSet()
        val to = HashMap<String, String>()
        for ((path, id) in now) {
            val was = cache[path]?.song()?.id ?: continue
            if (was != id && was !in ids) to[was] = id
        }
        if (to.isEmpty()) return
        fun id(s: String) = to[s] ?: s
        change { d ->
            d.copy(
                playlists = d.playlists.map { p -> p.copy(songs = p.songs.map(::id).distinct()) },
                plays = d.plays.mapKeys { id(it.key) }, days = d.days.map { it.copy(id = id(it.id)) }, never = d.never.mapTo(HashSet(), ::id),
                gap = d.gap.copy(heard = d.gap.heard.mapTo(HashSet(), ::id), next = d.gap.next?.let(::id), drawn = d.gap.drawn.mapValues { it.value.map(::id) }, byHand = d.gap.byHand.mapValues { it.value.map(::id) }),
            )
        }
    }

    private fun show(list: Collection<Cached>, missing: List<String>) {
        val songs = LinkedHashMap<String, Song>()
        val where = HashMap<String, File>()
        val away = HashSet<String>()
        val count = HashMap<String, Int>()
        // Of two copies of a song, the one that's there now.
        for (c in list.sortedBy { it.folder in missing }) {
            val s = c.song()
            count[c.folder] = (count[c.folder] ?: 0) + 1
            if (s.id in songs) continue
            songs[s.id] = s
            where[s.id] = c.file
            if (c.folder in missing) away += s.id
        }
        files = where
        _data.update { it.copy(songs = songs.values.toList(), byId = songs, folders = count, missing = missing, away = away) }
    }

    private fun covers(mine: Int) {
        val none = File(AppFiles.musicCovers, "none.txt")
        val without = runCatching { none.readLines().toMutableSet() }.getOrDefault(mutableSetOf())
        val todo = _data.value.songs.filter { it.id !in _data.value.away }.distinctBy { it.albumId }
            .filter { it.albumId !in without && !(cover(it).exists() && cover(it, small = false).exists()) }
        todo.forEachIndexed { i, s ->
            if (mine != scanAsked) return
            _data.update { it.copy(scanning = "Getting covers, ${i + 1} of ${todo.size}") }
            val f = file(s.id)?.takeIf { it.exists() } ?: return@forEachIndexed
            // A picture in a folder of loose songs isn't theirs.
            val ok = runCatching { BookScan.cover(f, cover(s, small = false), cover(s), lookBeside = s.album.isNotBlank()) }.getOrDefault(false)
            if (ok) _data.update { it.copy(coversMade = it.coversMade + 1) } else without += s.albumId
        }
        if (todo.isNotEmpty()) AppFiles.writeAtomic(none, without.joinToString("\n"))
    }

    // ---------- Loudness ----------

    /** How much louder or softer to play a song, in dB. Measures it the first time, which takes a moment. */
    fun gain(id: String): Double {
        val song = _data.value.byId[id] ?: return 0.0
        song.gainDb?.let { return Loudness.limit(it) }
        gains[id]?.let { return it }
        val lufs = file(id)?.let { runCatching { MusicLevel.measure(it, song.durationMs) }.getOrNull() } ?: return 0.0
        return Loudness.gain(lufs).also { gains[id] = it; save() }
    }

    // ---------- Playlists, plays, between podcasts ----------

    @Synchronized
    private fun change(block: (MusicData) -> MusicData) {
        val was = _data.value
        _data.update(block)
        val now = _data.value
        if (was.playlists != now.playlists || was.plays != now.plays || was.never != now.never || was.between != now.between || was.gap != now.gap) save()
        if (was.days != now.days) runCatching { AppFiles.writeAtomic(daysFile, SyncFiles.json.encodeToString(ListSerializer(MusicDay.serializer()), now.days)) }
    }

    @Synchronized
    private fun save() {
        val d = _data.value
        val s = Saved(d.playlists.takeIf { made || it.isNotEmpty() }, d.plays, d.never, d.between, d.gap, HashMap(gains))
        runCatching { AppFiles.writeAtomic(savedFile, SyncFiles.json.encodeToString(Saved.serializer(), s)) }
    }

    /** Makes a playlist and gives its id. A name that's taken gets a number. */
    fun newPlaylist(name: String, songs: List<String> = emptyList(), rule: SongRule? = null): String {
        val id = ExportManifest.hash(UUID.randomUUID().toString())
        change { d ->
            val names = d.playlists.map { it.name.lowercase() }.toSet()
            val base = name.trim().ifBlank { "New playlist" }
            val free = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it.lowercase() !in names }
            d.copy(playlists = d.playlists + Playlist(id, free, songs.distinct(), rule, System.currentTimeMillis()))
        }
        return id
    }

    fun changePlaylist(id: String, block: (Playlist) -> Playlist) = change { d ->
        d.copy(playlists = d.playlists.map { if (it.id == id) block(it).copy(changedAt = System.currentTimeMillis()) else it })
    }

    fun removePlaylist(id: String) = change { d ->
        d.copy(playlists = d.playlists.filter { it.id != id }, between = d.between.let { b -> if (b.uses(id)) b.use(id, false) else b.copy(from = b.from - id) }.let { b -> if (b.list == id) b.copy(list = null) else b })
    }

    /** Puts a removed playlist back where it was. */
    fun putBack(p: Playlist, at: Int, between: Between) = change { d ->
        if (d.playlists.any { it.id == p.id }) d else d.copy(playlists = d.playlists.take(at) + p + d.playlists.drop(at), between = between)
    }

    /** What came of loading a playlist file. */
    class Loaded(val id: String?, val found: Int, val missing: Int)

    fun loadPlaylist(file: File): Loaded {
        val lines = M3u.parse(text(file.readBytes()))
        val d = _data.value
        val songs = d.songs
        // A list next to its music names the files from there.
        val here = lines.map { l -> M3u.Line(if (File(l.path).isAbsolute || l.path.startsWith("file:") || Regex("^[A-Za-z]:.*").matches(l.path)) l.path.removePrefix("file:///") else File(file.parentFile, l.path.replace('\\', File.separatorChar)).normalize().path, l.title) }
        val found = M3u.match(here, songs, files.mapValues { it.value.path }).filterNotNull().distinct()
        val id = if (found.isEmpty()) null else newPlaylist(file.nameWithoutExtension, found)
        return Loaded(id, found.size, lines.size - found.size)
    }

    private fun text(bytes: ByteArray): String =
        runCatching { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString() }.getOrElse { String(bytes, Charset.forName("windows-1252")) }

/** Writes down [ms] of listening to a song, and whether that made it a play. */
    fun listened(id: String, ms: Long, play: Boolean, between: Boolean) = change { d ->
        d.copy(
            days = MusicDays.add(d.days, LocalDate.now().toEpochDay(), id, ms, if (play) 1 else 0, between),
            plays = if (play) d.plays + (id to SongPlays((d.plays[id]?.count ?: 0) + 1, System.currentTimeMillis())) else d.plays,
        )
    }

    fun setNever(ids: Collection<String>, never: Boolean) = change { d -> d.copy(never = if (never) d.never + ids else d.never - ids.toSet()) }

    /** Other settings for between podcasts: the mix is made afresh. */
    fun setBetween(b: Between) = change { d -> if (d.between == b) d else d.copy(between = b, gap = d.gap.copy(drawn = emptyMap())) }

    fun changeGap(block: (GapState) -> GapState) = change { d -> d.copy(gap = block(d.gap)) }
}

/** Measures how loud a song is, with the ffmpeg that comes with the app. */
internal object MusicLevel {
    private val I = Regex("""\bI:\s*(-?\d+(?:\.\d+)?) LUFS""")

    /** In LUFS, from 40 seconds around the middle: the start and end say little. */
    fun measure(file: File, durationMs: Long): Double? {
        val from = (durationMs / 2 - 20_000).coerceAtLeast(0) / 1000.0
        val out = File.createTempFile("level", ".txt")
        try {
            val p = ProcessBuilder(
                Ffmpeg.tool("ffmpeg"), "-nostdin", "-hide_banner", "-nostats", "-ss", String.format(Locale.ROOT, "%.2f", from), "-t", "40",
                "-i", file.absolutePath, "-vn", "-af", "ebur128", "-f", "null", "-",
            ).redirectError(out).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
            return I.findAll(out.readText()).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > -60 }
        } finally {
            out.delete()
        }
    }
}
