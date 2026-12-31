package app.podcastplayer.music

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.books.BookWish
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.ForYou
import app.podcastplayer.core.music.GapState
import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.MusicCatalogue
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.MusicDay
import app.podcastplayer.core.music.MusicDays
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.MusicPc
import app.podcastplayer.core.music.MusicPhone
import app.podcastplayer.core.music.MusicSync
import app.podcastplayer.core.music.PhoneMusicState
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.SentParts
import app.podcastplayer.core.music.SentSong
import app.podcastplayer.core.music.SharedMusic
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongMoves
import app.podcastplayer.core.music.SongPlays
import app.podcastplayer.core.music.SongQueue
import app.podcastplayer.export.DropboxTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.zip.GZIPInputStream

/** What the Music tab shows. */
data class PhoneMusic(
    /** False until it's been read from the phone's storage. */
    val loaded: Boolean = false,
    /** Everything the PC has. */
    val songs: List<Song> = emptyList(),
    /** Albums that have a picture on the PC. */
    val covers: Set<String> = emptySet(),
    val shared: SharedMusic = SharedMusic(),
    /** Songs whose files are here. */
    val files: Map<String, File> = emptyMap(),
    val usedBytes: Long = 0,
    /** Songs the PC has ready to fetch. */
    val ready: Map<String, SentSong> = emptyMap(),
    /** The song that's coming in now, and why the rest is waiting. */
    val coming: String? = null,
    val waiting: String? = null,
    val mine: Map<String, SongPlays> = emptyMap(),
    val pcPlays: Map<String, SongPlays> = emptyMap(),
    val days: List<MusicDay> = emptyList(),
    val pcDays: List<MusicDay> = emptyList(),
    val between: Between = Between(),
    val gap: GapState = GapState(),
    val queue: SongQueue = SongQueue(),
    val eq: MusicEq = MusicEq(),
    /** When the PC last said something about music; 0 if it never did. */
    val pcAt: Long = 0,
    /** Goes up when pictures arrive, so they're loaded again. */
    val pictures: Int = 0,
    /** Songs whose words are here, and the ones the PC has words for, each with the name of its words (see [MusicPc.lyrics]). */
    val lyrics: Map<String, String> = emptyMap(),
    val lyricsReady: Map<String, String> = emptyMap(),
    /** Songs whose parts (vocals, drums, bass and the rest) are here; those the PC has ready, and those it has split. */
    val parts: Map<String, File> = emptyMap(),
    val partsReady: Map<String, SentParts> = emptyMap(),
    val split: Set<String> = emptySet(),
    /** Songs that aren't in the music, as the PC suggests them. */
    val news: List<NewSong> = emptyList(),
) {
    val byId: Map<String, Song> by lazy { songs.associateBy { it.id } }
    val have: Set<String> get() = files.keys
    /** The songs that are here. */
    val here: List<Song> by lazy { songs.filter { it.id in files } }
    val plays: Map<String, SongPlays> by lazy { shared.withStars(MusicSync.plays(mine, pcPlays)) }
    val never: Set<String> by lazy { shared.never.filterValues { it.onPhone }.keys }
    /** The songs to suggest now: nothing was said of them yet. */
    val suggested: List<NewSong> by lazy { news.filter { shared.wants[it.key]?.want == null } }
    /** Picks mixes from the songs that are here, by all that's known of your music. */
    fun forYou(now: Long, day: Long) = ForYou(songs, plays, never, now, day)
    /** The songs with stars: how many each has. */
    val given: Map<String, Int> get() = shared.given
    val playlists: List<Playlist> get() = shared.playlists
    /** Songs that should be here, whether they are yet or not. */
    val wanted: Set<String> by lazy { if (shared.wishes.isEmpty()) emptySet() else shared.onPhone(byId, plays, System.currentTimeMillis()) }
    val partsWanted: Set<String> by lazy { shared.partsOnPhone(byId, plays, System.currentTimeMillis()) }
    /** Its parts were taken off by hand: they aren't used any more, also while it still plays. */
    private fun partsOff(id: String) = shared.parts[MusicFiles.songKey(id)]?.onPhone == false
    val usableParts: Set<String> by lazy { parts.keys.filterNotTo(HashSet(), ::partsOff) }
    /** The ones that can be fetched now. */
    val partsMissing: List<String> by lazy { partsWanted.filter { it !in parts && it in partsReady } }
    val missing: List<String> by lazy { wanted.filter { it !in files } }

    fun playlist(id: String?): Playlist? = playlists.firstOrNull { it.id == id }
    fun songs(p: Playlist): List<Song> = p.songs(byId, plays, System.currentTimeMillis())
    fun played(p: Playlist): List<Song> = songs(p).filter { it.id in files }
}

/**
 * The phone's music. The list of songs, the playlists and what should be on the phone are shared with the PC
 * through Dropbox; the files come straight from the PC (see [MusicReceiver]). What's between podcasts, and the
 * queue, are the phone's own.
 */
class MusicStore(private val context: Context, private val scope: CoroutineScope) {
    private val dir get() = File(context.filesDir, "music").apply { mkdirs() }
    private val coverDir get() = File(dir, "covers").apply { mkdirs() }
    private val lyricsDir get() = File(dir, "lyrics").apply { mkdirs() }
    private val audioDir get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "music").apply { mkdirs() }
    private val partsDir get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "music-parts").apply { mkdirs() }
    private val savedFile get() = File(dir, "state.json")
    private val catalogueFile get() = File(dir, "catalogue.json")

    private val _data = MutableStateFlow(PhoneMusic())
    val data: StateFlow<PhoneMusic> = _data
    private val ready = CompletableDeferred<Unit>()

    @Volatile private var catalogue = ""
    @Volatile var server: BookServerInfo? = null
        private set

    init {
        scope.launch(Dispatchers.IO) {
            try {
                val s = PhoneMusicState.parse(runCatching { savedFile.readText() }.getOrNull()) ?: PhoneMusicState()
                val list = MusicCatalogue.parse(runCatching { catalogueFile.readText() }.getOrNull()) ?: MusicCatalogue()
                catalogue = s.catalogue
                server = s.server
                val files = onDisk()
                val parts = partsDir.listFiles().orEmpty().filter { !it.name.endsWith(PART) }.associateBy { it.nameWithoutExtension }
                _data.value = PhoneMusic(
                    loaded = true, songs = list.songs, covers = list.covers, shared = s.shared, files = files, usedBytes = (files.values + parts.values).sumOf { it.length() }, ready = s.ready,
                    parts = parts, partsReady = s.parts, split = s.split, news = s.news,
                    mine = s.mine, pcPlays = s.pcPlays, days = s.days, pcDays = s.pcDays, between = s.between, gap = s.gap, queue = s.queue, pcAt = s.pcAt, eq = s.eq,
                    lyrics = lyricsDir.list().orEmpty().filter { it.endsWith(LYRICS) }.associate { it.substringBefore('-') to it.substringAfter('-').removeSuffix(LYRICS) }, lyricsReady = s.lyrics,
                )
            } finally {
                ready.complete(Unit)
            }
        }
    }

    suspend fun ready() = ready.await()

    // ---------- Files ----------

    /** A song gets its name only once it's here whole. */
    private fun onDisk(): Map<String, File> = audioDir.listFiles().orEmpty().filter { !it.name.endsWith(PART) }.associateBy { it.nameWithoutExtension }

    val folder: File get() = audioDir

    fun part(id: String) = File(audioDir, id + PART)

    fun arrived(id: String, ext: String) {
        val to = File(audioDir, "$id.${ext.filter { it.isLetterOrDigit() }.ifEmpty { "mp3" }}")
        if (!part(id).renameTo(to)) return
        _data.getAndUpdate { it.copy(files = it.files + (id to to), usedBytes = it.usedBytes + to.length()) }
    }

    fun partsPart(id: String) = File(partsDir, id + PART)

    fun partsArrived(id: String) {
        val to = File(partsDir, "$id.flac")
        if (!partsPart(id).renameTo(to)) return
        _data.getAndUpdate { it.copy(parts = it.parts + (id to to), usedBytes = it.usedBytes + to.length()) }
    }

    /** Parts this phone couldn't play: their songs play as they were made. */
    private val badParts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun partsFailed(id: String) { badParts += id }

    /** The file a song plays from: its parts when one is louder or softer, or else the song itself. */
    fun source(id: String): File? = _data.value.let { d -> d.parts[id]?.takeIf { id in d.usableParts && !d.shared.mix(id).asMade && id !in badParts } ?: d.files[id] }

    fun coming(id: String?, waiting: String? = null) { _data.getAndUpdate { it.copy(coming = id, waiting = waiting) } }

    fun coverFile(albumId: String) = File(coverDir, "$albumId.jpg")
    fun cover(s: Song): File? = coverFile(s.albumId).takeIf { it.exists() }
    fun coverUrl(albumId: String): String? = coverFile(albumId).takeIf { it.exists() }?.toUri()?.toString()
    fun pictureCame() { _data.getAndUpdate { it.copy(pictures = it.pictures + 1) } }

    /** Albums with songs that are here or coming, whose picture isn't here yet. */
    fun picturesMissing(): List<String> = _data.value.let { d -> (d.here.map { it.albumId } + d.missing.mapNotNull { d.byId[it]?.albumId }).distinct().filter { it in d.covers && !coverFile(it).exists() } }

    private fun lyricsFile(id: String, name: String) = File(lyricsDir, "$id-${name.filter { it.isLetterOrDigit() }}$LYRICS")

    /** A song's words, if they're here. Reads a file. */
    fun lyrics(id: String): Lyrics? = _data.value.lyrics[id]?.let { name -> runCatching { Lyrics.parse(lyricsFile(id, name).readText()) }.getOrNull() }

    /** Songs that are here or coming, whose words aren't here yet or are others now. */
    fun lyricsMissing(): Map<String, String> = _data.value.let { d -> d.lyricsReady.filter { (id, name) -> d.lyrics[id] != name && (id in d.files || id in d.wanted) } }

    fun lyricsPart(id: String) = File(lyricsDir, id + PART)

    /** Words came in, by song: the name they go by. */
    fun lyricsCame(names: Map<String, String>) {
        val came = names.filter { (id, name) -> lyricsPart(id).renameTo(lyricsFile(id, name)) }
        val was = _data.getAndUpdate { it.copy(lyrics = it.lyrics + came) }.lyrics
        came.forEach { (id, name) -> was[id]?.takeIf { it != name }?.let { lyricsFile(id, it).delete() } }
    }

    /** What the player opens, under [mediaId]; null for a song that isn't here. */
    fun playable(id: String, mediaId: String = MEDIA + id): MediaItem? {
        val d = _data.value
        val s = d.byId[id] ?: return null
        val file = d.files[id]?.let { source(id) } ?: return null
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(file.toUri())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album)
                    .setArtworkUri(cover(s)?.toUri())
                    .setIsPlayable(true).setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setDurationMs(s.durationMs.takeIf { it > 0 })
                    .build(),
            )
            .build()
    }

    /** How loud a song is played, so it's about as loud as the podcasts: 1 or less. */
    fun volume(id: String): Float = Math.pow(10.0, (_data.value.ready[id]?.gainDb ?: _data.value.byId[id]?.gainDb ?: 0.0).coerceIn(-20.0, 0.0) / 20).toFloat()

    // ---------- Changes ----------

    private val saveTurn = Any()

    private fun change(block: (PhoneMusic) -> PhoneMusic) {
        _data.getAndUpdate(block)
        save()
    }

    private fun save() {
        scope.launch(Dispatchers.IO) {
            synchronized(saveTurn) {
                val d = _data.value
                if (!d.loaded) return@launch
                write(savedFile, PhoneMusicState(d.shared, d.ready, d.mine, d.pcPlays, d.days, d.pcDays, d.between, d.gap, d.queue, d.pcAt, catalogue, server, d.eq, d.lyricsReady, d.partsReady, d.split, d.news).toJson())
            }
        }
    }

    private fun write(f: File, text: String) {
        val part = File(f.path + PART)
        part.writeText(text)
        part.renameTo(f)
    }

    /** Counts listening, and a play once enough of a song was heard. */
    fun listened(id: String, ms: Long, play: Boolean, between: Boolean) = change { d ->
        d.copy(
            days = MusicDays.add(d.days, LocalDate.now().toEpochDay(), id, ms, if (play) 1 else 0, between),
            mine = if (play) d.mine + (id to SongPlays((d.mine[id]?.count ?: 0) + 1, System.currentTimeMillis())) else d.mine,
        )
    }

    fun send(ids: Collection<String>, on: Boolean) = wish(ids.map(MusicFiles::songKey), on)
    fun keep(playlist: String, on: Boolean) = wish(listOf(MusicFiles.listKey(playlist)), on)

    private fun wish(keys: List<String>, on: Boolean) {
        change { d -> d.copy(shared = d.shared.copy(wishes = d.shared.wishes + keys.associateWith { BookWish(on, System.currentTimeMillis()) })) }
        if (!on) scope.launch(Dispatchers.IO) { tidy() }
    }

    fun mix(id: String, mix: PartsMix) = change { d -> d.copy(shared = d.shared.copy(mixes = d.shared.mixes + (id to mix.copy(at = System.currentTimeMillis())))) }

    fun sendParts(ids: Collection<String>, on: Boolean) {
        change { d ->
            val at = System.currentTimeMillis()
            // The song itself has to stay as well: one that's only here until it has played comes along.
            val stay = if (on) ids.filter { it !in d.wanted } else emptyList()
            d.copy(shared = d.shared.copy(
                parts = d.shared.parts + ids.associate { MusicFiles.songKey(it) to BookWish(on, at) },
                wishes = d.shared.wishes + stay.associate { MusicFiles.songKey(it) to BookWish(true, at) },
            ))
        }
        if (!on) scope.launch(Dispatchers.IO) { tidy() }
    }

    fun setNever(ids: Collection<String>, never: Boolean) = change { d -> d.copy(shared = d.shared.copy(never = d.shared.never + ids.associateWith { BookWish(never, System.currentTimeMillis()) })) }

    fun star(ids: Collection<String>, stars: Int) = change { d -> d.copy(shared = d.shared.star(ids.associateWith { stars }, System.currentTimeMillis())) }

    /** A song that isn't in the music: it's wanted, or it needn't be suggested again. Null takes that back. */
    fun want(s: NewSong, want: Boolean?) = change { d -> d.copy(shared = d.shared.want(s, want, System.currentTimeMillis())) }

    fun setEq(block: (MusicEq) -> MusicEq) = change { it.copy(eq = block(it.eq)) }

    fun newPlaylist(name: String, ids: List<String>): String {
        val id = UUID.randomUUID().toString().take(12)
        change { d -> d.copy(shared = d.shared.copy(playlists = d.shared.playlists + Playlist(id, name.trim().ifBlank { "New playlist" }, ids.distinct(), changedAt = System.currentTimeMillis()))) }
        return id
    }

    fun changePlaylist(id: String, block: (Playlist) -> Playlist) = change { d ->
        d.copy(shared = d.shared.copy(playlists = d.shared.playlists.map { p -> if (p.id == id) block(p).let { if (it == p) p else it.copy(changedAt = System.currentTimeMillis()) } else p }))
    }

    fun deletePlaylist(id: String) = change { d ->
        d.copy(
            shared = d.shared.copy(playlists = d.shared.playlists.filter { it.id != id }, gone = d.shared.gone + (id to System.currentTimeMillis())),
            between = if (d.between.uses(id)) d.between.use(id, false) else d.between,
        )
    }

    fun setBetween(block: (Between) -> Between) = change { d -> block(d.between).let { b -> d.copy(between = b, gap = if (b == d.between) d.gap else d.gap.copy(drawn = emptyMap())) } }
    fun changeGap(block: (GapState) -> GapState) = change { it.copy(gap = block(it.gap)) }
    fun changeQueue(block: (SongQueue) -> SongQueue) = change { it.copy(queue = block(it.queue)) }

    /** What "play" gets from a list: from [start] on, with the ones before it above. */
    fun line(ids: List<String>, start: String? = null, shuffle: Boolean = false) {
        val here = ids.distinct().filter { it in _data.value.files }
        // A queue of thousands would only slow the player down.
        val list = if (here.size <= MOST) here else if (shuffle) here.shuffled().take(MOST) else here.drop((here.indexOf(start) - 100).coerceIn(0, here.size - MOST)).take(MOST)
        change { d ->
            val q = SongQueue(ids = list, index = list.indexOf(start).coerceAtLeast(0), repeat = d.queue.repeat)
            d.copy(queue = when { !shuffle -> q; start != null -> q.shuffle(true); else -> list.shuffled().let { q.copy(ids = it, unshuffled = list, index = 0) } })
        }
    }

    /**
     * Deletes songs that shouldn't be here any more. What fell out of a playlist waits until what came in is here,
     * so the phone isn't short of songs away from home; what was taken off by hand, or is gone on the PC, goes now.
     */
    fun tidy() {
        val d = _data.value
        if (!d.loaded || d.songs.isEmpty()) return
        val playing = if (d.queue.loaded) d.queue.ids.toSet() else emptySet()
        val gone = d.have.filter { id ->
            id !in d.wanted && id !in playing && (d.missing.isEmpty() || id !in d.byId || d.shared.wishes[MusicFiles.songKey(id)]?.onPhone == false || d.playlists.none { d.shared.keeps(it.id) })
        }.toSet()
        // Parts of songs that aren't wanted any more.
        audioDir.listFiles().orEmpty().filter { it.name.endsWith(PART) && it.name.removeSuffix(PART) !in d.wanted }.forEach { it.delete() }
        if (gone.isNotEmpty()) {
            _data.getAndUpdate { x -> x.copy(files = x.files - gone).let { it.copy(usedBytes = (it.files.values + it.parts.values).sumOf(File::length)) } }
            gone.forEach { d.files[it]?.delete() }
        }
        val apart = _data.value.let { x -> x.parts.filterKeys { it !in x.partsWanted && (it !in playing || it !in x.usableParts) } }
        partsDir.listFiles().orEmpty().filter { it.name.endsWith(PART) && it.name.removeSuffix(PART) !in d.partsWanted }.forEach { it.delete() }
        if (apart.isNotEmpty()) {
            _data.getAndUpdate { x -> x.copy(parts = x.parts - apart.keys).let { it.copy(usedBytes = (it.files.values + it.parts.values).sumOf(File::length)) } }
            apart.values.forEach { it.delete() }
        }
        // Words of songs that left, and ones that were taken away on the PC.
        val words = _data.value.let { x -> x.lyrics.filterKeys { it !in x.lyricsReady || it !in x.files && it !in x.wanted } }
        if (words.isNotEmpty()) {
            _data.getAndUpdate { it.copy(lyrics = it.lyrics - words.keys) }
            words.forEach { (id, name) -> lyricsFile(id, name).delete() }
        }
        val albums = _data.value.let { x -> x.here.mapTo(HashSet()) { it.albumId } + x.missing.mapNotNull { x.byId[it]?.albumId } }
        coverDir.listFiles().orEmpty().filter { it.nameWithoutExtension !in albums }.forEach { it.delete() }
    }

    // ---------- The PC ----------

    /** Songs that go by another id since their tags were changed on the PC: what's known here, and their files, go along. */
    internal fun moved(to: Map<String, String>) {
        // What's in the player goes by the old ids: that waits until it's put away.
        if (to.isEmpty() || _data.value.queue.loaded) return
        for ((was, id) in to) {
            val from = _data.value.files[was] ?: continue
            val file = File(audioDir, "$id.${from.extension}")
            if (id in _data.value.files || !from.renameTo(file)) continue
            _data.getAndUpdate { it.copy(files = it.files - was + (id to file)) }
        }
        for ((was, id) in to) {
            val from = _data.value.parts[was] ?: continue
            val file = File(partsDir, "$id.flac")
            if (id in _data.value.parts || !from.renameTo(file)) continue
            _data.getAndUpdate { it.copy(parts = it.parts - was + (id to file)) }
        }
        fun go(d: PhoneMusic) = d.copy(
            shared = SongMoves.shared(d.shared, to), mine = SongMoves.plays(d.mine, to), pcPlays = SongMoves.plays(d.pcPlays, to), days = SongMoves.days(d.days, to), pcDays = SongMoves.days(d.pcDays, to),
            gap = SongMoves.gap(d.gap, to), queue = SongMoves.queue(d.queue, to), ready = d.ready.mapKeys { to[it.key] ?: it.key },
        )
        if (_data.value.let { go(it) != it }) change(::go)
    }

    private val syncTurn = Mutex()
    private var lastSent: MusicPhone? = null

    /** Takes the PC's news about music and gives it the phone's. */
    suspend fun sync(target: DropboxTarget) = syncTurn.withLock {
        ready()
        withContext(Dispatchers.IO) {
            val pc = MusicPc.parse(target.readText(MusicFiles.PC))
            if (pc != null) {
                moved(pc.moved)
                if (pc.catalogue.isNotEmpty() && pc.catalogue != catalogue) {
                    val zip = File(dir, "catalogue.gz")
                    if (target.download(MusicFiles.CATALOGUE, zip)) {
                        val text = runCatching { GZIPInputStream(zip.inputStream()).bufferedReader().use { it.readText() } }.getOrNull()
                        zip.delete()
                        MusicCatalogue.parse(text)?.let { list ->
                            write(catalogueFile, text!!)
                            catalogue = pc.catalogue
                            change { it.copy(songs = list.songs, covers = list.covers) }
                        }
                    }
                }
                server = pc.server
                change {
                    it.copy(
                        shared = it.shared.with(pc.shared), ready = pc.ready, lyricsReady = pc.lyrics, partsReady = pc.parts, split = pc.split, news = pc.news, pcAt = pc.writtenAt,
                        pcPlays = MusicSync.keepPlays(it.pcPlays, pc.plays), pcDays = MusicSync.keepDays(it.pcDays, pc.days),
                    )
                }
                tidy()
            }
            val d = _data.value
            // Nothing to say to a PC that has no music.
            if (pc != null || d.songs.isNotEmpty()) {
                val out = MusicPhone(shared = d.shared, have = d.have, usedBytes = d.usedBytes, haveParts = d.parts.keys, plays = d.mine, days = d.days)
                if (out != lastSent) {
                    target.write(MusicFiles.PHONE, out.copy(writtenAt = System.currentTimeMillis()).toJson().toByteArray())
                    lastSent = out
                }
            }
            if (d.missing.isNotEmpty() || (picturesMissing().isNotEmpty() || lyricsMissing().isNotEmpty() || d.partsMissing.isNotEmpty()) && server != null) MusicReceiver.start(context)
        }
    }

    companion object {
        /** Music played by itself. */
        const val MEDIA = "song:"
        /** A song after an episode: "gap:<episode>:<song>". */
        const val GAP = "gap:"
        private const val PART = ".part"
        private const val LYRICS = ".json"
        private const val MOST = 1000

        fun gapId(episodeId: Long, song: String) = "$GAP$episodeId:$song"
        fun idOf(mediaId: String?): String? = when {
            mediaId == null -> null
            mediaId.startsWith(MEDIA) -> mediaId.removePrefix(MEDIA)
            mediaId.startsWith(GAP) -> mediaId.substringAfterLast(':')
            else -> null
        }
        fun gapOf(mediaId: String?): Long? = mediaId?.takeIf { it.startsWith(GAP) }?.split(':')?.getOrNull(1)?.toLongOrNull()
    }
}

/** The song in this item, or null for an episode or a book. */
val MediaItem.songId: String? get() = MusicStore.idOf(mediaId)

/** The episode that a song comes after, or null for music played by itself. */
val MediaItem.gapOf: Long? get() = MusicStore.gapOf(mediaId)
