package app.podcastplayer.pc.player

import app.podcastplayer.core.export.TranscriptFiles
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** A place where the words were said. */
data class SpokenHit(val startMs: Long, val text: String, val timed: Boolean)

/** An episode with those words in it. */
data class SpokenIn(val episode: SyncEpisode, val hits: List<SpokenHit>, /** It's in none of your shows any more, so it can only be read. */ val lost: Boolean = false)

data class SpokenFound(val episodes: List<SpokenIn>, val places: Int, /** How many episodes' words were looked through. */ val looked: Int)

/**
 * Search in what was said, in every transcript this PC has: the ones it made, the publishers' ones it fetched, the
 * phone's of Up Next, and all others the phone ever had, from the text files that its nightly backup puts in Dropbox.
 */
object Spoken {
    private val lines = ListSerializer(TranscriptSegment.serializer())
    /** The phone's text files; each is named after its path there. */
    internal val texts: File get() = File(AppFiles.dir, "phone-texts").apply { mkdirs() }

    /** An episode's transcript, without going online for it. */
    fun lines(key: String): List<TranscriptSegment> =
        Net.result(key)?.segments?.map { TranscriptSegment(it.startMs, it.endMs, it.text) }
            ?: File(AppFiles.feedTranscripts, "$key.json").takeIf { it.exists() }?.let(::feedLines)?.ifEmpty { null }
            ?: phoneLines(key)

    /** Which of the phone's text files is whose, as found while searching. */
    private val textOf = ConcurrentHashMap<String, File>()
    fun phoneLines(key: String): List<TranscriptSegment> = textOf[key]?.let { f -> runCatching { PhoneText.lines(f.readText()) }.getOrNull() }.orEmpty()

    private fun feedLines(f: File): List<TranscriptSegment> = runCatching { PcFiles.json.decodeFromString(lines, f.readText()) }.getOrDefault(emptyList())

    // ---------- Looking ----------

    /**
     * Where [query]'s words were said: all of them in one line, or in two that follow each other. Words in "quotes" have
     * to follow each other. [stop] is asked now and then, for when something else was typed meanwhile.
     */
    fun find(query: String, known: Known, only: Set<String>? = null, stop: () -> Boolean = { false }): SpokenFound? {
        val words = words(query)
        if (words.isEmpty()) return SpokenFound(emptyList(), 0, 0)
        val found = ArrayList<SpokenIn>()
        val seen = HashSet<String>()
        fun look(key: String, text: String, read: (String) -> List<TranscriptSegment>) {
            // Quicker than reading them all as transcripts: most don't have the words at all.
            val plain = fold(text)
            if (!words.all { it.split(' ').all(plain::contains) }) return
            val hits = hits(read(text), words)
            if (hits.isEmpty()) return
            val e = known.episode(key)
            found += SpokenIn(e ?: SyncEpisode(key, "", "", "An episode that isn't in your shows any more"), hits, lost = e == null)
        }
        for ((dir, json) in listOf(AppFiles.results to true, AppFiles.phoneTranscripts to true, AppFiles.feedTranscripts to false)) {
            for (f in dir.listFiles().orEmpty()) {
                if (stop()) return null
                if (f.extension != "json") continue
                val key = f.nameWithoutExtension
                if (only != null && key !in only || key in seen) continue
                val text = runCatching { f.readText() }.getOrNull() ?: continue
                // A feed without a transcript is written down as an empty list.
                if (text.length < 5) continue
                seen += key
                look(key, text) { t -> if (json) PcResult.parse(t)?.segments.orEmpty().map { TranscriptSegment(it.startMs, it.endMs, it.text) } else runCatching { PcFiles.json.decodeFromString(lines, t) }.getOrDefault(emptyList()) }
            }
        }
        for (f in texts.listFiles().orEmpty()) {
            if (stop()) return null
            if (f.extension != "txt") continue
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            val head = PhoneText.head(text)
            val e = known.named(head.show, head.title)
            val key = e?.key ?: f.nameWithoutExtension
            if (only != null && key !in only || !seen.add(key)) continue
            val plain = fold(text)
            if (!words.all { it.split(' ').all(plain::contains) }) continue
            val hits = hits(PhoneText.lines(text), words)
            if (hits.isNotEmpty()) textOf[key] = f
            if (hits.isNotEmpty()) found += SpokenIn(e ?: SyncEpisode(key, "", "", head.title, head.show, head.audioUrl.orEmpty()), hits, lost = e == null)
        }
        return SpokenFound(found.sortedByDescending { it.episode.publishedAt }, found.sumOf { it.hits.size }, seen.size)
    }

    internal fun hits(all: List<TranscriptSegment>, words: List<String>): List<SpokenHit> {
        val plain = all.map { fold(it.text) }
        val out = ArrayList<SpokenHit>()
        var i = 0
        while (i < all.size) {
            if (words.all { said(plain[i], it) >= 0 }) out += SpokenHit(all[i].startMs, all[i].text.trim(), all[i].timed)
            else if (i + 1 < all.size) {
                // The words are in two lines, and not all in the second: that one would be found by itself.
                val both = plain[i] + " " + plain[i + 1]
                if (words.all { said(both, it) >= 0 } && !words.all { said(plain[i + 1], it) >= 0 } && words.any { said(plain[i], it) >= 0 }) {
                    out += SpokenHit(all[i].startMs, all[i].text.trim() + " " + all[i + 1].text.trim(), all[i].timed)
                    i++
                }
            }
            i++
        }
        return out
    }

    /** What's asked for: each word, or a few together in "quotes". */
    fun words(query: String): List<String> =
        Regex("\"([^\"]+)\"?|(\\S+)").findAll(fold(query)).map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim(' ', '"', ',', '.', '?', '!').replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }.distinct().toList()

    /** Where in [text] a word starts with [word], or -1. Both folded. */
    internal fun said(text: String, word: String, from: Int = 0): Int {
        var at = text.indexOf(word, from)
        while (at > 0 && text[at - 1].isLetterOrDigit()) at = text.indexOf(word, at + 1)
        return at
    }

    /** The parts of [text] to mark. */
    fun marks(text: String, words: List<String>): List<IntRange> {
        val plain = fold(text)
        return words.flatMap { w -> generateSequence(said(plain, w)) { said(plain, w, it + w.length) }.takeWhile { it >= 0 }.map { it until it + w.length }.toList() }
    }

    /** Capitals and curly quotes make no difference. As long as the text itself, so a place in one is a place in the other. */
    internal fun fold(s: String): String = buildString(s.length) { for (c in s) append(when (c) { '’', '‘' -> '\''; '“', '”' -> '"'; '\u00a0', '\n' -> ' '; else -> c.lowercaseChar() }) }

    // ---------- The phone's text files ----------

    private var listedAt = 0L
    private var wanted: List<Dropbox.Entry> = emptyList()

    /** Fetches what's new of the phone's text files, some at a time so that the rest of the sync isn't held up. */
    fun sync(dropbox: Dropbox) {
        val now = System.currentTimeMillis()
        if (now - listedAt > LIST_MS) {
            val have = texts.listFiles().orEmpty().associate { it.name to it.length() }
            wanted = dropbox.list(TranscriptFiles.FOLDER, deep = true).filter { it.path.endsWith(".txt") && have[name(it.path)] != it.size }
            listedAt = now
        }
        val part = wanted.take(PART)
        for (e in part) {
            dropbox.readText(e.path)?.let { AppFiles.writeAtomic(File(texts, name(e.path)), it) }
            wanted = wanted - e
        }
    }

    private fun name(path: String) = MessageDigest.getInstance("SHA-256").digest(path.lowercase().toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ".txt"
    private const val LIST_MS = 60 * 60_000L
    private const val PART = 40
}

/** A transcript as [TranscriptFiles] writes it. */
internal object PhoneText {
    class Head(val title: String, val show: String, val audioUrl: String?)
    private val timed = Regex("""^\[(?:(\d+):)?(\d+):(\d\d)] (.*)$""")

    fun head(text: String): Head {
        val top = text.lineSequence().takeWhile { it.isNotBlank() }.take(8).toList()
        return Head(top.getOrNull(0).orEmpty(), top.getOrNull(1)?.substringBefore(" · ").orEmpty(), top.firstOrNull { it.startsWith("Audio: ") }?.removePrefix("Audio: "))
    }

    fun lines(text: String): List<TranscriptSegment> {
        val out = ArrayList<TranscriptSegment>()
        for (l in text.lineSequence().dropWhile { it.isNotBlank() }) {
            if (l.isBlank()) continue
            val m = timed.matchEntire(l)
            if (m == null) { out += TranscriptSegment(TranscriptSegment.UNTIMED, TranscriptSegment.UNTIMED, l); continue }
            val (h, min, s, said) = m.destructured
            val at = ((h.toLongOrNull() ?: 0) * 3600 + min.toLong() * 60 + s.toLong()) * 1000
            out += TranscriptSegment(at, at, said)
        }
        return out
    }
}

/** Which episodes there are, by key and by name: the library's, and those in the phone's listening history. */
class Known(episodes: Map<String, SyncEpisode>, infos: Collection<EpisodeInfo>, starred: Collection<SyncEpisode>, artwork: (String) -> String?) {
    private val byKey = HashMap<String, SyncEpisode>()
    private val byName = HashMap<String, SyncEpisode>()

    init {
        for (i in infos) if (i.feedUrl.isNotBlank()) {
            val key = PcFiles.key(i.feedUrl, i.guid)
            byKey[key] = SyncEpisode(
                key, i.feedUrl, i.guid, i.title, i.podcastTitle, artworkUrl = artwork(i.feedUrl), publishedAt = i.publishedAt, durationMs = i.durationMs, played = i.played, favourite = i.favourite,
            )
        }
        for (e in starred) byKey[e.key] = e
        byKey += episodes
        for (e in byKey.values) byName[name(e.podcastTitle, e.title)] = e
    }

    private fun name(show: String, title: String) = "${show.trim().lowercase()}\n${title.trim().lowercase()}"
    private val byPlace by lazy { byKey.values.associateBy { it.feedUrl to it.guid } }
    fun episode(key: String): SyncEpisode? = byKey[key]
    fun of(clip: ClipRecord): SyncEpisode? = byPlace[clip.feedUrl to clip.episodeGuid]
    fun named(show: String, title: String): SyncEpisode? = byName[name(show, title)]
}
