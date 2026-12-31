package app.podcastplayer.pc.player

import app.podcastplayer.core.music.ForYou
import app.podcastplayer.core.music.LikedArtist
import app.podcastplayer.core.music.ListenBrainz
import app.podcastplayer.core.music.MusicText
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.NewSongs
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** How many people played a song, and its place among its artist's. Both null when it was looked up and isn't there. */
@Serializable
data class Fame(val listeners: Int? = null, val rank: Int? = null)

data class FameState(
    /** Artists that were looked up, of all there are. */
    val done: Int = 0,
    val of: Int = 0,
    val busy: Boolean = false,
    /** ListenBrainz only answers people with an account: its code isn't there yet, or isn't taken any more. */
    val needsCode: Boolean = false,
    val problem: String? = null,
)

/**
 * How well known the songs are, and songs you don't have that you might like. Asks for one artist after another in the
 * background: MusicBrainz who it is, ListenBrainz what people play of them, and for the artists you like most who is
 * played by the same people. Apple has half a minute of the songs that are suggested. All of it is kept.
 */
class SongFame(
    private val music: Music,
    private val names: String = System.getenv("PODCASTPLAYER_MUSICBRAINZ") ?: ListenBrainz.NAMES,
    private val site: String = System.getenv("PODCASTPLAYER_LISTENBRAINZ") ?: ListenBrainz.SITE,
    /** Between two questions: these are free services, and MusicBrainz wants no more than one a second. */
    private val restMs: Long = 1_100,
    /** Apple allows about 20 a minute. */
    private val appleRestMs: Long = 3_500,
    private val now: () -> Long = System::currentTimeMillis,
    /** There's news for the phone. */
    private val soon: () -> Unit = {},
) {
    @Serializable
    private data class Artist(
        /** Its id at MusicBrainz; null when it isn't there, or none of that name has your songs. */
        val id: String? = null,
        val name: String = "",
        val askedAt: Long = 0,
        /** Its best known songs. */
        val top: List<ListenBrainz.Heard> = emptyList(),
        val near: List<ListenBrainz.Similar> = emptyList(),
        val nearAt: Long = 0,
    )

    @Serializable private data class Sample(val preview: String? = null, val cover: String? = null, val link: String? = null, val askedAt: Long = 0)

    @Serializable
    private data class Saved(
        /** By [ListenBrainz.artist]; the ones that are only like yours by their id. */
        val artists: Map<String, Artist> = emptyMap(),
        val songs: Map<String, Fame> = emptyMap(),
        val samples: Map<String, Sample> = emptyMap(),
    )

    private val file get() = File(AppFiles.dir, "music-popularity.json")
    @Volatile private var known = AppFiles.read(file) { SyncFiles.json.decodeFromString(Saved.serializer(), it) } ?: Saved()

    private val _state = MutableStateFlow(FameState())
    val state: StateFlow<FameState> = _state
    private val _news = MutableStateFlow<List<NewSong>>(emptyList())
    /** Songs you don't have, the ones to show first. The same all day. */
    val news: StateFlow<List<NewSong>> = _news

    init { music.showFame(known.songs) }

    // ---------- In the background ----------

    private val bell = Object()
    @Volatile private var quietUntil = 0L
    @Volatile private var appleQuietUntil = 0L

    fun start() {
        thread(isDaemon = true, name = "music-popularity", priority = Thread.MIN_PRIORITY) {
            Thread.sleep(5_000)
            while (true) {
                val from = now()
                val more = try { step() } catch (_: IOException) { false } catch (e: Exception) { note(e); false }
                if (!more) synchronized(bell) { bell.wait(if (quietUntil > from) (quietUntil - now()).coerceIn(0, 60_000) + 100 else 60_000) }
            }
        }
    }

    private fun note(what: Any) { runCatching { AppFiles.logFile.appendText("${java.time.Instant.now()} Popularity: $what\n") } }

    fun wake() = synchronized(bell) { bell.notifyAll() }

    @Volatile private var badCode: String? = null

    /** Takes the code of someone's ListenBrainz account when it works; else says what's wrong. Null when it's fine. */
    fun useCode(text: String): String? {
        val code = text.trim()
        if (code.isEmpty()) { Prefs.change { it.copy(listenBrainz = "") }; wake(); return null }
        if (!CODE.matches(code)) return "That doesn't look like the code: it's letters and digits with dashes in between."
        val r = try { ask("$site/1/validate-token", code) } catch (_: Exception) { return "ListenBrainz can't be reached now. Try again in a while." }
        if (r.statusCode() !in listOf(200, 400, 401)) return "ListenBrainz doesn't answer well now (${r.statusCode()}). Try again in a while."
        if (!ListenBrainz.valid(unpacked(r))) return "ListenBrainz doesn't know this code. Copy it again from its settings page."
        badCode = null
        quietUntil = 0
        Prefs.change { it.copy(listenBrainz = code) }
        _state.update { it.copy(needsCode = false, problem = null) }
        wake()
        return null
    }

    /** Which artist each song is by, as it's worked out for thousands of songs time and again. */
    private val by = HashMap<String, String>()
    private var likedAt = 0L
    private var liked: List<LikedArtist> = emptyList()

    /** Does the next question; false when there's none for now. */
    internal fun step(): Boolean {
        if (!Prefs.value.songFame) { save(); _news.value = emptyList(); _state.update { it.copy(busy = false, problem = null) }; return false }
        val code = Prefs.value.listenBrainz
        if (code.isBlank() || code == badCode) {
            save(); refresh()
            _state.update { it.copy(busy = false, needsCode = true, problem = if (code.isBlank()) null else "ListenBrainz doesn't take the code any more") }
            return false
        }
        val d = music.data.value
        val artists = d.songs.groupBy { s -> by.getOrPut(s.id) { ListenBrainz.artist(s) } }.filterKeys { it.isNotEmpty() && !MusicText.various(it) }
        if (now() - likedAt > 60_000) {
            likedAt = now()
            liked = ForYou(d.songs, d.plays, d.never, now(), 0).likedArtists().take(LIKED)
            refresh()
        }
        val due = artists.filter { (k, l) -> known.artists[k].let { it == null || it.askedAt < now() - AGAIN } || l.any { it.id !in known.songs } }
        _state.value = _state.value.copy(needsCode = false, done = artists.size - due.size, of = artists.size)
        fun rest(why: String?): Boolean { save(); show(); _state.update { it.copy(busy = false, problem = why) }; return false }
        if (now() < quietUntil) return sample() || rest(_state.value.problem)
        fun <T> doing(act: () -> T): Boolean { _state.update { it.copy(busy = true) }; act(); _state.update { it.copy(problem = null) }; keep(); return true }

        // The artists of the songs that matter most go first.
        val turns = due.entries.map { it to it.value.count { s -> s.id in d.favourites } }.sortedByDescending { it.second }
        val next = turns.drop(1).take(TOGETHER * 2).map { (e) -> ListenBrainz.names(e.value.first().under).first() }
        turns.firstOrNull()?.takeIf { it.second > 0 }?.let { (e) -> return doing { ask(e.key, e.value, next) } }
        val mine = liked.mapNotNull { a -> known.artists[a.key]?.takeIf { it.id != null }?.let { a.key to it } }
        mine.firstOrNull { it.second.nearAt < now() - NEAR_AGAIN }?.let { (k, a) -> return doing { near(k, a) } }
        mine.asSequence().flatMap { it.second.near }.firstOrNull { n -> MusicText.order(n.name) !in artists && known.artists[n.id].let { it == null || it.askedAt < now() - AGAIN } }?.let { n ->
            return doing { put(n.id, Artist(n.id, n.name, now(), songsOf(n.id).take(TOP))) }
        }
        if (sample()) return true
        turns.firstOrNull()?.let { (e) -> return doing { ask(e.key, e.value, next) } }
        return rest(null)
    }

    /** Finds an artist, and what's played of your songs by them. */
    private fun ask(key: String, songs: List<Song>, next: List<String>) {
        val titles = songs.associateWith { s -> ListenBrainz.title(s.title) }
        var first: Artist? = null
        for (name in ListenBrainz.names(songs.first().under)) {
            val found = who(name, next)
            // Several can go by one name: it's the one who has your songs.
            for (a in found.take(3)) {
                val all = songsOf(a.id)
                val at = HashMap<String, Int>()
                all.forEachIndexed { i, h -> at.putIfAbsent(ListenBrainz.title(h.title), i) }
                val hits = titles.mapValues { (s, t) -> (at[t] ?: at[ListenBrainz.title(s.title.substringBefore(" (").ifBlank { s.title })].takeIf { ASIDE.containsMatchIn(s.title) })?.let { Fame(all[it].listeners, it + 1) } }
                val artist = Artist(a.id, a.name, now(), all.take(TOP), known.artists[key]?.takeIf { it.id == a.id }?.near.orEmpty(), known.artists[key]?.takeIf { it.id == a.id }?.nearAt ?: 0)
                if (hits.values.any { it != null }) { put(key, artist, hits.map { (s, f) -> s.id to (f ?: Fame()) }.toMap()); return }
                if (first == null) first = artist
            }
        }
        // Nobody of that name has them: it's not known whose songs these are.
        put(key, Artist(null, first?.name.orEmpty(), now()), songs.associate { it.id to Fame() })
    }

    /** Artists MusicBrainz was asked about along with another, until it's their turn. */
    private val told = HashMap<String, List<ListenBrainz.Artist>>()

    /** Who goes by [name]. It's often busy, so [next] are asked for in the same question. */
    private fun who(name: String, next: List<String>): List<ListenBrainz.Artist> {
        told.remove(name)?.let { if (it.isNotEmpty()) return it }
        fun of(all: List<String>) = get(names + ListenBrainz.findArtists(all), "MusicBrainz")
        fun read(text: String?, n: String) = if (text == null) emptyList() else ListenBrainz.artists(text, n) ?: wait(60_000, "MusicBrainz is busy")
        val more = next.filter { it != name && it !in told }.distinct().take(TOGETHER)
        if (more.isNotEmpty()) {
            val text = of(listOf(name) + more)
            for (n in more) told[n] = read(text, n)
            read(text, name).let { if (it.isNotEmpty()) return it }
        }
        // Names that many others have in theirs can crowd it out.
        return read(of(listOf(name)), name)
    }

    private fun songsOf(id: String): List<ListenBrainz.Heard> =
        get(site + ListenBrainz.songsOf(id), "ListenBrainz")?.let { ListenBrainz.songs(it) ?: wait(10 * 60_000, "ListenBrainz doesn't answer well now") }.orEmpty()

    private fun near(key: String, a: Artist) {
        val list = get(site + ListenBrainz.near(a.id!!), "ListenBrainz")?.let { ListenBrainz.similar(it, a.id) ?: wait(10 * 60_000, "ListenBrainz doesn't answer well now") }.orEmpty()
        put(key, a.copy(near = list.take(8), nearAt = now()))
    }

    /** Looks for half a minute of a song that's suggested. False when there's none to look for. */
    private fun sample(): Boolean {
        if (now() < appleQuietUntil) return false
        val s = _news.value.take(SHOWN + 8).firstOrNull { n -> known.samples[n.key].let { it == null || it.askedAt < now() - SAMPLE_AGAIN } } ?: return false
        val got = try {
            NewSongs.apple(apple(NewSongs.appleUrl(s.title, s.artist, ShopPrices.COUNTRY)), s.copy(preview = null, cover = null, link = null))
        } catch (_: Exception) {
            appleQuietUntil = now() + 30 * 60_000
            return false
        }
        synchronized(this) { known = known.copy(samples = known.samples + (s.key to Sample(got.preview, got.cover, got.link, now()))); changed = true }
        refresh()
        Thread.sleep(appleRestMs)
        return true
    }

    /** Apple's answer; for tests it can be another. */
    internal var apple: (String) -> String = { Net.text(it) }

    // ---------- Songs you don't have ----------

    /** Works out anew what to suggest. */
    @Synchronized
    private fun refresh() {
        val d = music.data.value
        val k = known
        val list = NewSongs.pick(
            liked, d.songs, { a -> k.artists[a]?.top.orEmpty() }, { a -> k.artists[a]?.near.orEmpty().mapNotNull { n -> k.artists[n.id]?.let { n.name to it.top } } }, d.wants, LocalDate.now().toEpochDay(),
        ).take(60).map { s -> k.samples[s.key]?.let { s.copy(preview = it.preview, cover = it.cover, link = it.link) } ?: s }
        if (list != _news.value) _news.value = list
    }

    fun want(s: NewSong, want: Boolean?) {
        music.want(s, want)
        refresh()
        wake()
        soon()
    }

    // ---------- Keeping it ----------

    @Volatile private var changed = false
    @Volatile private var savedAt = 0L
    private var shown = known.songs

    @Synchronized
    private fun put(key: String, a: Artist, songs: Map<String, Fame> = emptyMap()) {
        known = known.copy(artists = known.artists + (key to a), songs = known.songs + songs)
        changed = true
    }

    /** Now and then: the list of songs is made anew for it. */
    private fun keep() { if (now() - savedAt > 30_000) { save(); show(); refresh() } }

    private fun show() { if (shown !== known.songs) { shown = known.songs; music.showFame(shown); soon() } }

    @Synchronized
    internal fun save() {
        if (!changed) return
        changed = false
        savedAt = now()
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Saved.serializer(), known)) }.onFailure { changed = true }
    }

    // ---------- Asking ----------

    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build() }

    /** How often in a row they were too busy. */
    private var refused = 0

    private fun wait(ms: Long, why: String, from: Exception? = null): Nothing {
        quietUntil = now() + ms
        // Once for each time it goes wrong, not for each try.
        if (_state.value.problem != why) note("$why, for ${ms / 1000} s" + (from?.let { " ($it)" } ?: ""))
        _state.update { it.copy(problem = why) }
        throw IOException(why)
    }

    /** Null when it has no such thing. */
    private fun get(url: String, who: String): String? {
        val code = Prefs.value.listenBrainz.takeIf { who == "ListenBrainz" }
        val r = try {
            ask(url, code)
        } catch (e: IOException) {
            val ms = 60_000L shl refused
            refused = minOf(refused + 1, 8)
            wait(minOf(ms, 10 * 60_000), "$who can't be reached now", e)
        }
        fun header(name: String) = r.headers().firstValue(name).orElse("")
        // MusicBrainz is often too busy for a moment, and says to come back in a second: each time in a row it's left alone for longer.
        fun after() = maxOf(header("Retry-After").ifEmpty { header("X-RateLimit-Reset-In") }.toLongOrNull() ?: 4, minOf(1L shl refused, 30)).coerceIn(1, 3_600) * 1000
        when (r.statusCode()) {
            200 -> {}
            401 -> if (code != null) {
                badCode = code
                _state.update { it.copy(busy = false, needsCode = true) }
                wait(60_000, "$who doesn't take the code any more")
            } else wait(10 * 60_000, "$who doesn't answer well now (401)")
            404, 400 -> { Thread.sleep(restMs); return null }
            429, 503 -> { val ms = after(); refused = minOf(refused + 1, 8); wait(ms, "$who asks to wait a while") }
            else -> wait(10 * 60_000, "$who doesn't answer well now (${r.statusCode()})")
        }
        refused = 0
        Thread.sleep(if (header("X-RateLimit-Remaining") == "0") maxOf(restMs, after()) else restMs)
        return unpacked(r)
    }

    /** The code goes to ListenBrainz only. */
    private fun ask(url: String, code: String?): HttpResponse<ByteArray> = http.send(
        HttpRequest.newBuilder(URI(url)).header("User-Agent", "PodcastPlayer ${AppFiles.appVersion}").header("Accept", "application/json").header("Accept-Encoding", "gzip")
            .also { if (code != null) it.header("Authorization", "Token $code") }.timeout(Duration.ofSeconds(60)).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray(),
    )

    private fun unpacked(r: HttpResponse<ByteArray>): String =
        if (r.headers().firstValue("Content-Encoding").orElse("").equals("gzip", ignoreCase = true)) GZIPInputStream(r.body().inputStream()).use { it.readBytes() }.decodeToString() else r.body().decodeToString()

    companion object {
        /** How many songs you don't have are shown at a time. */
        const val SHOWN = 12
        private val CODE = Regex("[A-Za-z0-9-]{16,80}")
        /** Where someone's code is. */
        const val CODE_PAGE = "https://listenbrainz.org/settings/"
        private const val DAY = 86_400_000L
        private const val AGAIN = 90 * DAY
        private const val NEAR_AGAIN = 30 * DAY
        private const val SAMPLE_AGAIN = 30 * DAY
        private const val LIKED = 40
        private const val TOP = 15
        private const val TOGETHER = 11
        /** "Song (from the film)" is the song; "Song (live)" is another. */
        private val ASIDE = Regex("""\s\((?!.*\b(?:live|remix|mix|acoustic|demo|instrumental|karaoke)\b)""", RegexOption.IGNORE_CASE)
    }
}

/** Plays half a minute of a song that you don't have, straight from Apple. Whatever else plays is paused for it. */
class SongSample(private val turn: Turn, scope: CoroutineScope) {
    private val audio = AudioEngine("song")
    private val _key = MutableStateFlow<String?>(null)
    /** The song that's heard now, by [NewSong.key]. */
    val key: StateFlow<String?> = _key
    private val _failed = MutableStateFlow<String?>(null)
    /** The one that couldn't be played. */
    val failed: StateFlow<String?> = _failed

    init {
        turn.onChange { if (turn.holder != Turn.Who.SAMPLE) stop() }
        scope.launch { audio.state.collect { if (it.error != null) _failed.value = _key.value; if (it.ended || it.error != null) stop() } }
    }

    @Synchronized
    fun toggle(s: NewSong) {
        val link = s.preview ?: return
        if (_key.value == s.key) { stop(); return }
        _failed.value = null
        _key.value = s.key
        turn.take(Turn.Who.SAMPLE)
        audio.load(link, 0, 1f, play = true)
    }

    @Synchronized
    fun stop() { if (_key.value != null) { _key.value = null; audio.close() } }
}
