package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.FeedText
import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.transcript.TranscriptParsers
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Stalls
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.Locale
import java.util.zip.GZIPInputStream

/** Feeds, artwork and saved transcripts for the player. */
object Net {
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(20)).build()

    /** A reply being read: its size (-1 when the server doesn't say) and what the server calls it. */
    private class Reply(val body: InputStream, val size: Long, val type: String?)

    /** GET with redirects followed by hand (podcast hosts hop between https and http). */
    private fun open(url: String, packed: Boolean = false): Reply {
        var uri = address(url)
        repeat(10) {
            val r = http.send(
                HttpRequest.newBuilder(uri).header("User-Agent", "PodcastPlayer").also { if (packed) it.header("Accept-Encoding", "gzip") }.timeout(Duration.ofSeconds(60)).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val loc = r.headers().firstValue("Location").orElse(null)
            if (r.statusCode() in 300..399 && loc != null) { r.body().close(); uri = uri.resolve(address(loc)); return@repeat }
            if (r.statusCode() !in 200..299) { r.body().close(); throw IOException("HTTP ${r.statusCode()}") }
            val body = Stalls.guard(r.body()).let { if (r.headers().firstValue("Content-Encoding").orElse("") == "gzip") GZIPInputStream(it, 64 * 1024) else it }
            return Reply(body, r.headers().firstValueAsLong("Content-Length").orElse(-1), r.headers().firstValue("Content-Type").orElse(null))
        }
        throw IOException("Too many redirects")
    }

    /** Feeds have links with spaces, accents and stray characters in them, which [URI] refuses or sends wrongly. */
    internal fun address(link: String): URI {
        val clean = link.trim()
            .replace(Regex("%(?![0-9A-Fa-f]{2})"), "%25")
            .replace(Regex("""[\s"<>\\^`{|}\[\]]""")) { "%%%02X".format(it.value[0].code) }
        return URI(URI(clean).toASCIIString())
    }

    fun bytes(url: String, maxBytes: Long = 64L * 1024 * 1024): ByteArray = open(url).body.use { it.readNBytes(maxBytes.toInt()) }

    /** A big file that the server packs for the way here. The one who asks closes it. */
    fun packed(url: String): InputStream = open(url, packed = true).body

    fun text(url: String): String = bytes(url, 16L * 1024 * 1024).toString(Charsets.UTF_8)

    /**
     * Streams [url] to [dest] through a .part file, so a half download never looks finished.
     * [progress] hears how much is in, and the whole size (-1 if not known), every few megabytes.
     */
    fun download(url: String, dest: File, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        try {
            val reply = open(url)
            reply.body.use { input ->
                // An expired link, or a Wi-Fi sign-in page: saved as the episode, it would be kept and never play.
                if (reply.type?.startsWith("text/html", ignoreCase = true) == true) throw IOException("The link opened a web page, not a file")
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var told = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - told > 4_000_000) { told = done; progress(done, reply.size) }
                    }
                }
            }
            if (tmp.length() == 0L) throw IOException("Empty download")
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    // A few recent feeds stay in memory (a big show's whole back catalogue is several megabytes).
    private val feeds = object : LinkedHashMap<String, Pair<Long, ParsedPodcast>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, ParsedPodcast>>) = size > 12
    }

    /** A podcast's feed, kept for 15 minutes; [keep] false skips the memory cache. */
    fun feed(feedUrl: String, keep: Boolean = true): ParsedPodcast {
        synchronized(feeds) { feeds[feedUrl] }?.takeIf { System.currentTimeMillis() - it.first < 15 * 60_000 }?.let { return it.second }
        val reply = open(feedUrl)
        val parsed = RssParser.parse(feedUrl, FeedText.decode(reply.body.use { it.readNBytes(64 * 1024 * 1024) }, FeedText.charsetOf(reply.type)))
        if (keep) synchronized(feeds) { feeds[feedUrl] = System.currentTimeMillis() to parsed }
        return parsed
    }

    /** The feed's own entry for an episode: show notes, publisher transcript links, chapters. */
    fun feedEpisode(feedUrl: String, guid: String): ParsedEpisode? =
        feed(feedUrl).episodes.firstOrNull { it.guid == guid }

    /**
     * The publisher's transcript for an episode, if the feed links one. Saved on disk, so it's
     * only fetched once. "The feed has none" is saved too, but only for a few hours: publishers
     * often add the transcript some time after the episode.
     */
    fun feedTranscript(key: String, feedUrl: String, guid: String): List<TranscriptSegment> {
        val cache = File(AppFiles.feedTranscripts, "$key.json")
        val kept = if (cache.exists()) runCatching { PcFiles.json.decodeFromString(segs, cache.readText()) }.getOrNull() else null
        if (kept != null && (kept.isNotEmpty() || System.currentTimeMillis() - cache.lastModified() < NONE_FOR_MS)) return kept
        val ep = feedEpisode(feedUrl, guid) ?: return emptyList()
        val link = TranscriptParsers.bestLink(ep.transcripts, Locale.getDefault().language)
        val format = link?.let { TranscriptParsers.formatOf(it) }
        val out = if (link == null || format == null) emptyList()
            else TranscriptParsers.parse(bytes(link.url, 16L * 1024 * 1024).toString(Charsets.UTF_8), format)
        runCatching { AppFiles.writeAtomic(cache, PcFiles.json.encodeToString(segs, out)) }
        return out
    }
    private val segs = ListSerializer(TranscriptSegment.serializer())
    private const val NONE_FOR_MS = 6 * 60 * 60_000L

    /** Goes up when a transcript arrives (made here or shared by the phone), so open pages reload. */
    val resultsChanged = MutableStateFlow(0)

    fun resultArrived() { resultsChanged.update { it + 1 } }

    /**
     * The transcript for an episode: what the helper made on this PC (with ads, chapters, summary),
     * else the phone's. The phone's ad times are only kept when the PC's copy of the audio is the
     * same file (same size): otherwise its ads are in other places.
     */
    fun result(key: String): PcResult? {
        PcResult.parse(File(AppFiles.results, "$key.json").takeIf { it.exists() }?.readText())?.let { return it }
        val phone = PcResult.parse(File(AppFiles.phoneTranscripts, "$key.json").takeIf { it.exists() }?.readText()) ?: return null
        val sameFile = phone.audioBytes > 0 && Offline.file(key)?.length() == phone.audioBytes
        return if (sameFile) phone else phone.copy(ads = null, chapters = null)
    }
}
