package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.ImportedList
import app.podcastplayer.core.music.ListedSong
import app.podcastplayer.core.music.Loudness
import app.podcastplayer.core.music.M3u
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicDays
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.MusicPhone
import app.podcastplayer.core.music.MusicSync
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.SentParts
import app.podcastplayer.core.music.SentSong
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongBuilder
import app.podcastplayer.core.music.SongCopies
import app.podcastplayer.core.music.SongCopy
import app.podcastplayer.core.music.SongFinder
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongLists
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongTwice
import app.podcastplayer.core.music.Tempo
import app.podcastplayer.core.music.Want
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/** What the Music page shows. */
data class MusicData(
    val songs: List<Song> = emptyList(),
    val byId: Map<String, Song> = emptyMap(),
    val playlists: List<Playlist> = emptyList(),
    /** What was played here, and on the phone. */
    val mine: Map<String, SongPlays> = emptyMap(),
    val phonePlays: Map<String, SongPlays> = emptyMap(),
    /** Listening by day, for the stats: here, and on the phone. */
    val days: List<MusicDay> = emptyList(),
    val phoneDays: List<MusicDay> = emptyList(),
    /** Songs kept out of random mixes, or let in again. */
    val marks: Map<String, BookWish> = emptyMap(),
    /** Songs that were given a star, or lost it again. */
    val stars: Map<String, BookWish> = emptyMap(),
    /** How loud the parts of songs are, and whose parts should be on the phone (see [SharedMusic]). */
    val mixes: Map<String, PartsMix> = emptyMap(),
    val partWishes: Map<String, BookWish> = emptyMap(),
    /** What was said of songs that aren't in the music (see [SharedMusic.wants]). */
    val wants: Map<String, Want> = emptyMap(),
    /** Songs whose parts are on the phone, and what was made for sending them. */
    val partsOnPhone: Set<String> = emptySet(),
    val sentParts: Map<String, SentParts> = emptyMap(),
    /** Playlists that were removed, and what should be on the phone (see [SharedMusic]). */
    val gone: Map<String, Long> = emptyMap(),
    val wishes: Map<String, BookWish> = emptyMap(),
    /** Songs whose files are on the phone, as it last said, with the space they take. */
    val onPhone: Set<String> = emptySet(),
    val phoneBytes: Long = 0,
    val phoneAt: Long = 0,
    /** What each song was sent to the phone as. */
    val sent: Map<String, SentSong> = emptyMap(),
    val between: Between = Between(),
    val gap: GapState = GapState(),
    /** "Reading 12 of 2184" while looking through the folders. */
    val scanning: String? = null,
    /** Songs that were bought with copy protection, and folders that aren't there now (a drive that's off). */
    val locked: Int = 0,
    val missing: List<String> = emptyList(),
    /** Every song there is a file of, also the copies that are hidden: those go from their id to the song that was kept. */
    val files: List<SongCopy> = emptyList(),
    val hidden: Map<String, String> = emptyMap(),
    /** Songs that look like copies and were said not to be. */
    val apart: List<Set<String>> = emptyList(),
    /** Songs that were taken off the list. Their files stay, and looking through the folders again doesn't bring them back. */
    val removed: Set<String> = emptySet(),
    /** How many songs each folder gave. */
    val folders: Map<String, Int> = emptyMap(),
    /** Songs in the folders that aren't there now. */
    val away: Set<String> = emptySet(),
    /** By playlist: the list from Spotify it was made from. Only on this PC. */
    val imports: Map<String, ImportedList> = emptyMap(),
    /** "120 of 2,184" while the songs' beats are being counted. */
    val counting: String? = null,
    /** Goes up when a cover is made, so pictures load again. */
    val coversMade: Int = 0,
) {
    val plays: Map<String, SongPlays> by lazy { shared.withStars(MusicSync.plays(mine, phonePlays)) }
    /** Never in random mixes. */
    val never: Set<String> by lazy { marks.filterValues { it.onPhone }.keys }
    val shared: SharedMusic get() = SharedMusic(playlists, gone, wishes, marks, stars, mixes, partWishes, wants)
    val given: Map<String, Int> by lazy { shared.given }
    val starred: Set<String> get() = given.keys
    /** The songs that should be on the phone, whether they're there yet or not. */
    val wanted: Set<String> by lazy { if (wishes.isEmpty()) emptySet() else shared.onPhone(byId, plays, System.currentTimeMillis()) }

    /** Songs that matter more than the rest: played, with stars, or in a playlist that was made by hand. */
    val favourites: Set<String> by lazy { (starred + playlists.filter { it.rule == null }.flatMap { it.songs } + plays.filterValues { it.count > 0 }.keys).filterTo(HashSet()) { it in byId } }

    /** Those of them whose parts should be there as well. */
    val partsWanted: Set<String> by lazy { if (partWishes.isEmpty()) emptySet() else shared.partsOnPhone(byId, plays, System.currentTimeMillis()) }

    val twice: List<SongTwice> by lazy { SongCopies.find(files.filter { it.song.id in byId }, apart) }

    fun playlist(id: String?): Playlist? = playlists.firstOrNull { it.id == id }

    /** What's on the list a playlist was made from, but not in your music. */
    fun missing(id: String?): List<ListedSong> = imports[id]?.missing(byId).orEmpty()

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
        /** From before the phone had music: [marks] has it now. */
        val never: Set<String> = emptySet(),
        val between: Between = Between(),
        val gap: GapState = GapState(),
        /** By song: how much louder or softer it's played, as measured. */
        val gains: Map<String, Double> = emptyMap(),
        val marks: Map<String, BookWish> = emptyMap(),
        val gone: Map<String, Long> = emptyMap(),
        val wishes: Map<String, BookWish> = emptyMap(),
        val onPhone: Set<String> = emptySet(),
        val phoneBytes: Long = 0,
        val phoneAt: Long = 0,
        val phonePlays: Map<String, SongPlays> = emptyMap(),
        val sent: Map<String, SentSong> = emptyMap(),
        /** The list of songs that was last sent to Dropbox. */
        val catalogue: String = "",
        val imports: Map<String, ImportedList> = emptyMap(),
        val moved: Map<String, String> = emptyMap(),
        val stars: Map<String, BookWish> = emptyMap(),
        val hidden: Map<String, String> = emptyMap(),
        val apart: List<Set<String>> = emptyList(),
        val mixes: Map<String, PartsMix> = emptyMap(),
        val partWishes: Map<String, BookWish> = emptyMap(),
        val partsOnPhone: Set<String> = emptySet(),
        val sentParts: Map<String, SentParts> = emptyMap(),
        val removed: Set<String> = emptySet(),
        val wants: Map<String, Want> = emptyMap(),
    )

    private val cacheFile get() = File(AppFiles.dir, "music-files.json")
    /** Apart from the rest: it grows, and is written while music plays. */
    private val daysFile get() = File(AppFiles.dir, "music-days.json")
    private val phoneDaysFile get() = File(AppFiles.dir, "music-days-phone.json")
    /** How fast each song is, as measured; 0 when it has no beat to go by. */
    private val speedFile get() = File(AppFiles.dir, "music-bpm.json")
    private val savedFile get() = File(AppFiles.dir, "music.json")
    private var cache: Map<String, Cached> = emptyMap()
    private var made: Boolean
    private var catalogueSent: String
    /** Songs that go by another id since their tags were changed, for the phone. */
    internal var moved: Map<String, String>
        private set
    /** Where each song is. */
    @Volatile private var files: Map<String, File> = emptyMap()
    private val gains = ConcurrentHashMap<String, Double>()
    private val speeds = ConcurrentHashMap<String, Double>()
    /** How many people played each song, as far as it was looked up (see [SongFame]). */
    @Volatile private var fame: Map<String, Fame> = emptyMap()

    private val _data = MutableStateFlow(MusicData())
    val data: StateFlow<MusicData> = _data

    /** Called when the folders changed: music isn't taken for audiobooks. */
    var foldersChanged: () -> Unit = {}
    /** Called after a look through the folders, and when songs go by another id than before (see [SongWords]). */
    var scanned: () -> Unit = {}
    var renamed: (Map<String, String>) -> Unit = {}

    init {
        val saved = AppFiles.read(savedFile) { SyncFiles.json.decodeFromString(Saved.serializer(), it) } ?: Saved()
        cache = runCatching { SyncFiles.json.decodeFromString(CacheFile.serializer(), cacheFile.readText()) }.getOrDefault(CacheFile()).files.associateBy { it.file.path }
        made = saved.playlists != null
        gains += saved.gains
        speeds += runCatching { SyncFiles.json.decodeFromString(SPEEDS, speedFile.readText()) }.getOrDefault(emptyMap())
        catalogueSent = saved.catalogue
        moved = saved.moved
        fun days(f: File) = AppFiles.read(f) { SyncFiles.json.decodeFromString(ListSerializer(MusicDay.serializer()), it) }.orEmpty()
        _data.value = MusicData(
            days = days(daysFile), phoneDays = days(phoneDaysFile), playlists = saved.playlists.orEmpty(), mine = saved.plays, phonePlays = saved.phonePlays,
            marks = saved.marks.ifEmpty { saved.never.associateWith { BookWish(true, 1) } }, gone = saved.gone, wishes = saved.wishes, stars = saved.stars,
            onPhone = saved.onPhone, phoneBytes = saved.phoneBytes, phoneAt = saved.phoneAt, sent = saved.sent,
            between = saved.between, gap = saved.gap, hidden = saved.hidden, apart = saved.apart,
            mixes = saved.mixes, partWishes = saved.partWishes, partsOnPhone = saved.partsOnPhone, sentParts = saved.sentParts, removed = saved.removed, wants = saved.wants,
            // A list whose playlist was removed was only kept for taking that back.
            imports = saved.imports.filterKeys { id -> saved.playlists.orEmpty().any { it.id == id } },
        )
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
    /** All folders were looked through since the start. */
    internal val looked: Boolean get() = scannedAt > 0

    /** Looks through the folders again, in the background. A second call while it runs starts it over. */
    fun rescan(then: () -> Unit = {}) {
        val mine = synchronized(scanTurn) { ++scanAsked }
        thread(isDaemon = true, name = "music-scan") {
            synchronized(running) { if (mine == scanAsked) runCatching { scan(mine) } }
            _data.update { it.copy(scanning = if (mine == scanAsked) null else it.scanning) }
            then()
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
        val missing = folders.filterTo(ArrayList()) { !File(it).isDirectory }
        if (folders.isNotEmpty()) _data.update { it.copy(scanning = "Looking for music") }
        // Audiobooks in a folder of their own below the music stay out of it.
        val books = Prefs.value.bookFolders.orEmpty().toSet() - folders.toSet()
        var locked = 0
        val kept = ArrayList<Cached>()
        val fresh = ArrayList<Pair<String, File>>()
        val seen = HashSet<String>()
        val off = missing.toSet()
        for (folder in folders - off) {
            val found = BookScan.files(File(folder), skip = books, kinds = SongBuilder.AUDIO, lockedKinds = SongBuilder.LOCKED)
            locked += found.locked
            for (f in found.audio) {
                if (!seen.add(f.path)) continue
                val c = cache[f.path]
                if (c != null && c.folder == folder && c.bytes == f.length() && c.modifiedAt == f.lastModified()) kept += c else fresh += folder to f
            }
            val keep = BookScan.keep(cache.values.filter { it.folder == folder }, found.unread, seen) { it.file }
            if (File(folder) in found.unread && keep.isNotEmpty()) missing += folder
            kept += keep
        }
        // A drive that's off keeps its songs in the lists.
        kept += cache.values.filter { it.folder in off }
        val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "music-probe").apply { isDaemon = true } }
        try {
            val jobs = fresh.map { (folder, f) -> pool.submit(Callable { if (mine != scanAsked) null else read(folder, f) }) }
            var shownAt = System.currentTimeMillis()
            jobs.forEachIndexed { i, job ->
                _data.update { it.copy(scanning = "Reading ${i + 1} of ${jobs.size}") }
                // One that can't be read now keeps what was known, and is tried again next time.
                (runCatching { job.get() }.getOrNull() ?: cache[fresh[i].second.path]?.takeIf { it.folder == fresh[i].first })?.let { kept += it }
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
        fillImports()
        scannedAt = System.currentTimeMillis()
        scanned()
        covers(mine)
        countBeats()
    }

    private fun read(folder: String, f: File): Cached? {
        val p = BookScan.probe(f, f.relativeTo(File(folder)).invariantSeparatorsPath) ?: return null
        // When it came onto the drive; its tags being edited later doesn't make it new.
        val added = cache[f.path]?.addedAt ?: runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java).creationTime().toMillis() }.getOrNull()?.takeIf { it > 0 } ?: p.modifiedAt
        return Cached(folder, p.path, p.bytes, p.modifiedAt, p.durationMs, p.tags.filterKeys { it in SongBuilder.TAGS }.mapValues { it.value.take(500) }, added)
    }

    /** A song whose tags were changed is another one by its id: the playlists and plays go along with the file. */
    private fun renamed(kept: List<Cached>) {
        val now = kept.associate { it.file.path to (it.song().id to it.durationMs) }
        val ids = now.values.mapTo(HashSet()) { it.first }
        val to = HashMap<String, String>()
        for ((path, it) in now) {
            val was = cache[path] ?: continue
            val old = was.song().id
            // Another song under the same file name isn't the old one with other tags.
            if (old != it.first && old !in ids && abs(was.durationMs - it.second) < 3_000) to[old] = it.first
        }
        for ((was, id) in to) { speeds.remove(was)?.let { speeds[id] = it }; gains.remove(was)?.let { gains[id] = it } }
        val s = SongCopies.settle(_data.value.hidden, to, ids)
        change { d -> if (d.removed.none { it in s.moves }) d else d.copy(removed = d.removed.mapTo(LinkedHashSet()) { s.moves[it] ?: it }) }
        // An id that's in use again is that song's own.
        move(s.moves, SongMoves.add(moved, s.moves).filterKeys { it !in ids || it in s.hidden }, s.hidden, to)
    }

    /** What's known about songs goes along to other ids: [all] is what the phone hears of it, [same] are the ones that are still the same file. */
    private fun move(to: Map<String, String>, all: Map<String, String>, hidden: Map<String, String>, same: Map<String, String> = emptyMap()) {
        if (all == moved && hidden == _data.value.hidden) return
        moved = all
        if (to.isNotEmpty()) renamed(to)
        change { d ->
            val s = SongMoves.shared(d.shared, to)
            val at = System.currentTimeMillis()
            d.copy(
                hidden = hidden,
                playlists = s.playlists.mapIndexed { i, p -> if (p == d.playlists[i]) p else p.copy(changedAt = at) }, wishes = s.wishes, marks = s.never, stars = s.stars, mixes = s.mixes, partWishes = s.parts,
                imports = d.imports.mapValues { (_, l) -> l.copy(songs = l.songs.map { x -> if (x.song in to) x.copy(song = to[x.song]) else x }) },
                mine = SongMoves.plays(d.mine, to), days = SongMoves.days(d.days, to), phonePlays = SongMoves.plays(d.phonePlays, to), phoneDays = SongMoves.days(d.phoneDays, to),
                sent = d.sent.mapKeys { same[it.key] ?: it.key }, gap = SongMoves.gap(d.gap, to),
            )
        }
        save()
    }

    /** Hides copies of songs: each goes to the song that's kept, with its plays, stars and places in playlists. What's given back undoes it. */
    @Synchronized
    fun hide(copies: Map<String, String>): () -> Unit {
        val was = _data.value
        val before = moved
        // One that others were hidden for may be hidden itself now.
        val hidden = (was.hidden.mapValues { (_, k) -> copies[k] ?: k } + copies).filter { (a, b) -> a != b }
        move(copies, SongMoves.add(moved, copies).filterKeys { it in hidden || it !in was.byId }, hidden)
        showAgain()
        return {
            moved = before
            change { d ->
                d.copy(
                    playlists = was.playlists, wishes = was.wishes, marks = was.marks, stars = was.stars, mixes = was.mixes, partWishes = was.partWishes, imports = was.imports, mine = was.mine, days = was.days,
                    phonePlays = was.phonePlays, phoneDays = was.phoneDays, sent = was.sent, gap = was.gap, hidden = was.hidden,
                )
            }
            showAgain()
        }
    }

    /** Hidden copies are songs of their own again. Their plays and stars stay with the one that was kept. */
    @Synchronized
    fun unhide(ids: Collection<String>) {
        moved = moved - ids.toSet()
        change { it.copy(hidden = it.hidden - ids.toSet()) }
        showAgain()
    }

    fun setApart(ids: Set<String>, on: Boolean) = change { d -> d.copy(apart = if (on) d.apart + listOf(ids) else d.apart - listOf(ids).toSet()) }

    /** Takes songs off the list, or puts them back. Playlists, plays and stars remember them. */
    @Synchronized
    fun remove(ids: Collection<String>, on: Boolean = true) {
        change { it.copy(removed = if (on) it.removed + ids else it.removed - ids.toSet()) }
        showAgain()
    }

    private fun showAgain() = show(cache.values.filter { it.folder in folders() }, _data.value.missing)

    private fun show(list: Collection<Cached>, missing: List<String>) {
        val songs = LinkedHashMap<String, Song>()
        val where = HashMap<String, File>()
        val away = HashSet<String>()
        val count = HashMap<String, Int>()
        val listed = listedSpeeds(_data.value.imports)
        val all = ArrayList<SongCopy>()
        val hidden = _data.value.hidden
        val removed = _data.value.removed
        val ids = list.mapTo(HashSet()) { it.song().id }
        // Of two copies of a song, the one that's there now.
        for (c in list.sortedBy { it.folder in missing }) {
            val s = c.song()
            count[c.folder] = (count[c.folder] ?: 0) + 1
            if (s.id in where) continue
            where[s.id] = c.file
            all += SongCopy(s, c.file.extension.lowercase())
            if (s.id in removed) continue
            // A hidden one comes back when the one that was kept is gone.
            if (hidden[s.id].let { it != null && it in ids }) continue
            val known = fame[s.id]
            songs[s.id] = s.copy(bpm = s.bpm ?: listed[s.id] ?: speeds[s.id]?.takeIf { it > 0 }, listeners = known?.listeners, rank = known?.rank)
            if (c.folder in missing) away += s.id
        }
        files = where
        _data.update { it.copy(songs = songs.values.toList(), byId = songs, files = all, folders = count, missing = missing, away = away) }
    }

    internal fun showFame(known: Map<String, Fame>) {
        fame = known
        _data.update { d ->
            var other = false
            val songs = d.songs.map { s -> known[s.id].let { f -> if (f?.listeners == s.listeners && f?.rank == s.rank) s else { other = true; s.copy(listeners = f?.listeners, rank = f?.rank) } } }
            if (other) d.copy(songs = songs, byId = songs.associateByTo(LinkedHashMap()) { it.id }) else d
        }
    }

    private fun covers(mine: Int) {
        // By album: when its files, or a picture beside them, last changed. A cover from before that is made again.
        val beside = HashMap<File, Long>()
        val changed = HashMap<String, Long>()
        for (c in cache.values) {
            if (c.folder in _data.value.missing) continue
            val s = c.song()
            val picture = if (s.album.isBlank()) 0 else beside.getOrPut(c.file.parentFile) { BookScan.pictures(c.file.parentFile).maxOfOrNull { it.lastModified() } ?: 0 }
            changed[s.albumId] = maxOf(changed[s.albumId] ?: 0, c.modifiedAt, picture)
        }
        val none = File(AppFiles.musicCovers, "none.txt")
        // The albums that had no picture, as they were then.
        val without = runCatching { none.readLines() }.getOrDefault(emptyList()).associateTo(HashMap()) { l -> l.substringBefore(' ') to l.substringAfter(' ', "").toLongOrNull() }
        val todo = _data.value.songs.filter { it.id !in _data.value.away }.distinctBy { it.albumId }.filter { s ->
            val at = changed[s.albumId] ?: 0
            if (without.containsKey(s.albumId) && without[s.albumId] == at) false
            else !cover(s, small = false).exists() || cover(s).lastModified() < at
        }
        todo.forEachIndexed { i, s ->
            if (mine != scanAsked) return
            _data.update { it.copy(scanning = "Getting covers, ${i + 1} of ${todo.size}") }
            val f = file(s.id)?.takeIf { it.exists() } ?: return@forEachIndexed
            // A picture in a folder of loose songs isn't theirs.
            val ok = runCatching { BookScan.cover(f, cover(s, small = false), cover(s), lookBeside = s.album.isNotBlank()) }.getOrDefault(false)
            if (ok) { without -= s.albumId; _data.update { it.copy(coversMade = it.coversMade + 1) } } else without[s.albumId] = changed[s.albumId] ?: 0
        }
        if (todo.isNotEmpty()) AppFiles.writeAtomic(none, without.entries.joinToString("\n") { "${it.key} ${it.value ?: ""}".trim() })
    }

    // ---------- Beats a minute ----------

    private fun listedSpeeds(imports: Map<String, ImportedList>): Map<String, Double> =
        imports.values.flatMap { it.songs }.mapNotNull { s -> s.bpm?.let { b -> s.song?.let { it to b } } }.toMap()

    /** Puts what's measured by now, and what the lists from Spotify say, with the songs. A file's own word goes first. */
    private fun showSpeeds() = _data.update { d ->
        val listed = listedSpeeds(d.imports)
        var other = false
        val songs = d.songs.map { s ->
            val bpm = listed[s.id] ?: speeds[s.id]?.takeIf { it > 0 }
            if (s.bpm != null || bpm == null) s else { other = true; s.copy(bpm = bpm) }
        }
        if (other) d.copy(songs = songs, byId = songs.associateByTo(LinkedHashMap()) { it.id }) else d
    }

    private val counting = AtomicBoolean(false)

    /** Counts the beats of the songs that nothing says it of, one at a time in the background. */
    private fun countBeats() {
        if (!counting.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "music-bpm", priority = Thread.MIN_PRIORITY) {
            try {
                var shownAt = System.currentTimeMillis()
                fun keep() {
                    runCatching { AppFiles.writeAtomic(speedFile, SyncFiles.json.encodeToString(SPEEDS, HashMap(speeds))) }
                    showSpeeds()
                    shownAt = System.currentTimeMillis()
                }
                val failed = HashSet<String>()
                var done = 0
                while (true) {
                    // Anew each time: folders come and go meanwhile.
                    val d = _data.value
                    val todo = d.songs.filter { it.bpm == null && !speeds.containsKey(it.id) && it.id !in failed && it.id !in d.away }
                    val s = todo.firstOrNull() ?: break
                    _data.update { it.copy(counting = "%,d of %,d".format(done + 1, done + todo.size)) }
                    val f = file(s.id)?.takeIf { it.exists() }
                    val bpm = f?.let { runCatching { MusicSpeed.measure(it, s.durationMs) }.getOrNull() }
                    if (bpm != null) speeds[s.id] = bpm else failed += s.id
                    done++
                    if (System.currentTimeMillis() - shownAt > 30_000) keep()
                }
                if (done > 0) keep()
                measureLoudness()
            } finally {
                counting.set(false)
                _data.update { it.copy(counting = null) }
            }
        }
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

    /** Beforehand for the songs that are likely to be played, so they start at once. */
    private fun measureLoudness() {
        if (!Prefs.value.musicLevel) return
        val d = _data.value
        var savedAt = System.currentTimeMillis()
        var new = false
        for (id in d.favourites) {
            val s = d.byId[id] ?: continue
            if (s.gainDb != null || gains.containsKey(id) || id in d.away) continue
            val f = file(id)?.takeIf { it.exists() } ?: continue
            gains[id] = Loudness.gain(runCatching { MusicLevel.measure(f, s.durationMs) }.getOrNull() ?: continue)
            new = true
            if (System.currentTimeMillis() - savedAt > 30_000) { save(); savedAt = System.currentTimeMillis(); new = false }
        }
        if (new) save()
    }

    // ---------- Playlists, plays, between podcasts ----------

    @Synchronized
    private fun change(block: (MusicData) -> MusicData) {
        val was = _data.value
        _data.update(block)
        val now = _data.value
        if (
            was.playlists != now.playlists || was.mine != now.mine || was.marks != now.marks || was.stars != now.stars || was.between != now.between || was.gap != now.gap ||
            was.gone != now.gone || was.wishes != now.wishes || was.onPhone != now.onPhone || was.phonePlays != now.phonePlays || was.sent != now.sent || was.phoneAt != now.phoneAt ||
            was.imports != now.imports || was.hidden != now.hidden || was.apart != now.apart ||
            was.mixes != now.mixes || was.partWishes != now.partWishes || was.partsOnPhone != now.partsOnPhone || was.sentParts != now.sentParts || was.removed != now.removed || was.wants != now.wants
        ) save()
        fun write(f: File, days: List<MusicDay>) = runCatching { AppFiles.writeAtomic(f, SyncFiles.json.encodeToString(ListSerializer(MusicDay.serializer()), days)) }
        if (was.days != now.days) write(daysFile, now.days)
        if (was.phoneDays != now.phoneDays) write(phoneDaysFile, now.phoneDays)
    }

    @Synchronized
    private fun save() {
        val d = _data.value
        val s = Saved(d.playlists.takeIf { made || it.isNotEmpty() }, d.mine, emptySet(), d.between, d.gap, HashMap(gains),
            d.marks, d.gone, d.wishes, d.onPhone, d.phoneBytes, d.phoneAt, d.phonePlays, d.sent, catalogueSent, d.imports, moved, d.stars, d.hidden, d.apart, d.mixes, d.partWishes, d.partsOnPhone, d.sentParts, d.removed, d.wants)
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
        d.copy(playlists = d.playlists.filter { it.id != id }, gone = d.gone + (id to System.currentTimeMillis()), between = d.between.let { b -> if (b.uses(id)) b.use(id, false) else b.copy(from = b.from - id) }.let { b -> if (b.list == id) b.copy(list = null) else b })
    }

    /** Puts a removed playlist back where it was. */
    fun putBack(p: Playlist, at: Int, between: Between) = change { d ->
        if (d.playlists.any { it.id == p.id }) d else d.copy(playlists = d.playlists.take(at) + p.copy(changedAt = System.currentTimeMillis()) + d.playlists.drop(at), between = between)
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

    /** What came of a list from Spotify. */
    class Imported(val id: String, val found: Int, val missing: Int)

    /** Makes a playlist of a list from Spotify, or brings the one it made before up to date. Null if the file isn't such a list. */
    fun importList(file: File): Imported? {
        val listed = SongLists.parse(text(file.readBytes()))?.ifEmpty { null } ?: return null
        val name = SongLists.name(file.nameWithoutExtension)
        val before = _data.value.let { d -> d.imports.entries.firstOrNull { it.value.from.equals(name, ignoreCase = true) && d.playlist(it.key) != null }?.key }
        val id = before ?: newPlaylist(name)
        val finder = SongFinder(_data.value.songs)
        change { d ->
            val old = d.imports[id]
            val list = old?.renewed(listed) ?: ImportedList(name, listed)
            // What was taken off the list in Spotify leaves the playlist too. Songs you put in yourself stay.
            val left = old?.songs.orEmpty().mapNotNull { it.song }.toSet() - list.songs.mapNotNull { it.song }.toSet()
            d.filled(id, list) { list.fill(it - left, finder, d.byId) }
        }
        showSpeeds()
        val d = _data.value
        val missing = d.missing(id).size
        return Imported(id, d.imports.getValue(id).songs.count { it.song in d.byId }, missing)
    }

    /** New files may be songs that a list from Spotify was waiting for. */
    private fun fillImports() {
        val now = _data.value
        if (now.imports.isEmpty()) return
        val finder = SongFinder(now.songs)
        change { d -> d.imports.entries.fold(d) { all, (id, list) -> all.filled(id, list) { list.fill(it, finder, all.byId) } } }
        showSpeeds()
    }

    private fun MusicData.filled(id: String, list: ImportedList, fill: (List<String>) -> Pair<ImportedList, List<String>>): MusicData {
        val p = playlist(id) ?: return this
        val (now, songs) = fill(p.songs)
        return copy(imports = imports + (id to now), playlists = if (songs == p.songs) playlists else playlists.map { if (it.id == id) p.copy(songs = songs, changedAt = System.currentTimeMillis()) else it })
    }

    /** [song] is the one that's called something else on the list. */
    fun haveIt(playlist: String, key: String, song: String) {
        change { d -> d.imports[playlist]?.let { l -> d.filled(playlist, l) { l.chosen(key, song, it, d.byId) } } ?: d }
        showSpeeds()
    }

    fun hideMissing(playlist: String, keys: Set<String>, hidden: Boolean) = change { d ->
        val l = d.imports[playlist] ?: return@change d
        d.copy(imports = d.imports + (playlist to l.copy(songs = l.songs.map { if (it.key in keys) it.copy(hidden = hidden) else it })))
    }

    internal fun text(bytes: ByteArray): String =
        runCatching { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString() }.getOrElse { String(bytes, Charset.forName("windows-1252")) }

    /** Writes down [ms] of listening to a song, and whether that made it a play. */
    fun listened(id: String, ms: Long, play: Boolean, between: Boolean) = change { d ->
        d.copy(
            days = MusicDays.add(d.days, LocalDate.now().toEpochDay(), id, ms, if (play) 1 else 0, between),
            mine = if (play) d.mine + (id to SongPlays((d.mine[id]?.count ?: 0) + 1, System.currentTimeMillis())) else d.mine,
        )
    }

    fun setNever(ids: Collection<String>, never: Boolean) = change { d -> d.copy(marks = d.marks + ids.associateWith { BookWish(never, System.currentTimeMillis()) }) }

    /** A song that isn't in the music: it's wanted, or it needn't be suggested again. Null takes that back. */
    fun want(s: NewSong, want: Boolean?) = change { d -> d.copy(wants = d.shared.want(s, want, System.currentTimeMillis()).wants) }

    fun star(ids: Map<String, Int>) = change { d -> d.shared.star(ids, System.currentTimeMillis()).let { d.copy(stars = it.stars, playlists = it.playlists) } }

    /** Other settings for between podcasts: the mix is made afresh. */
    fun setBetween(b: Between) = change { d -> if (d.between == b) d else d.copy(between = b, gap = d.gap.copy(drawn = emptyMap())) }

    // ---------- The phone ----------

    fun sendSongs(ids: Collection<String>, on: Boolean) = wish(ids.map(MusicFiles::songKey), on)

    /** Keeps a playlist on the phone: what's added to it follows, what's taken out leaves. */
    fun sendList(id: String, on: Boolean) = wish(listOf(MusicFiles.listKey(id)), on)

    private fun wish(keys: Collection<String>, on: Boolean) = change { d -> d.copy(wishes = d.wishes + keys.associateWith { BookWish(on, System.currentTimeMillis()) }) }

    /** How loud each part of a song is. */
    fun mix(id: String, mix: PartsMix) = change { d -> d.copy(mixes = d.mixes + (id to mix.copy(at = System.currentTimeMillis()))) }

    /** The parts of songs, or of all that's in a playlist, go to the phone too, or leave it. The songs themselves go along. */
    fun sendParts(keys: Collection<String>, on: Boolean) = change { d ->
        val at = System.currentTimeMillis()
        val with = keys.associateWith { BookWish(on, at) }
        d.copy(partWishes = d.partWishes + with, wishes = if (on) d.wishes + with else d.wishes)
    }

    internal fun sentParts(id: String, how: SentParts) = change { d -> d.copy(sentParts = d.sentParts + (id to how)) }

    internal fun sent(id: String, how: SentSong) = change { d -> d.copy(sent = d.sent + (id to how)) }

    internal fun fromPhone(p: MusicPhone) = change { d ->
        // It may not know yet that some songs go by another id now.
        val both = d.shared.with(SongMoves.shared(p.shared, moved))
        if (both.playlists.isNotEmpty()) made = true
        d.copy(
            playlists = both.playlists, gone = both.gone, wishes = both.wishes, marks = both.never, stars = both.stars, mixes = both.mixes, partWishes = both.parts, wants = both.wants, partsOnPhone = p.haveParts, onPhone = p.have, phoneBytes = p.usedBytes, phoneAt = p.writtenAt,
            phonePlays = MusicSync.keepPlays(d.phonePlays, SongMoves.plays(p.plays, moved)), phoneDays = MusicSync.keepDays(d.phoneDays, SongMoves.days(p.days, moved)),
        )
    }

    /** Names the list of songs the phone was last given. */
    internal var catalogue: String
        get() = catalogueSent
        set(v) { catalogueSent = v; save() }

    private companion object { val SPEEDS = MapSerializer(String.serializer(), Double.serializer()) }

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

/** Counts a song's beats, with the ffmpeg that comes with the app. */
internal object MusicSpeed {
    /** Beats a minute, from a minute around the middle; 0 when it has no clear beat, null when it can't be read. */
    fun measure(file: File, durationMs: Long): Double? {
        val from = (durationMs / 2 - 30_000).coerceAtLeast(0) / 1000.0
        val p = ProcessBuilder(
            Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "quiet", "-threads", "1", "-ss", String.format(Locale.ROOT, "%.2f", from), "-t", "60",
            "-i", file.absolutePath, "-vn", "-ac", "1", "-ar", "${Tempo.RATE}", "-f", "s16le", "-",
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        // A drive that stops answering mustn't hold up the rest.
        thread(isDaemon = true, name = "music-bpm-limit") { if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroyForcibly() }
        val bytes = p.inputStream.use { it.readBytes() }
        if (p.waitFor() != 0 || bytes.size < 2) return null
        val pcm = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        return Tempo.of(pcm) ?: 0.0
    }
}
