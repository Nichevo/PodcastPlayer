package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.transcript.TranscriptParsers
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.pc.AppFiles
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

/** Feeds, artwork and saved transcripts for the player. */
object Net {
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(20)).build()

    /** GET with redirects followed by hand (podcast hosts hop between https and http). */
    private fun open(url: String, timeout: Duration): HttpResponse<InputStream> {
        var uri = URI(url.trim())
        repeat(10) {
            val r = http.send(
                HttpRequest.newBuilder(uri).header("User-Agent", "PodcastPlayer").timeout(timeout).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val loc = r.headers().firstValue("Location").orElse(null)
            if (r.statusCode() in 300..399 && loc != null) { r.body().close(); uri = uri.resolve(loc.trim().replace(" ", "%20")); return@repeat }
            if (r.statusCode() !in 200..299) { r.body().close(); throw IOException("HTTP ${r.statusCode()}") }
            return r
        }
        throw IOException("Too many redirects")
    }

    fun bytes(url: String, maxBytes: Long = 64L * 1024 * 1024): ByteArray =
        open(url, Duration.ofSeconds(60)).body().use { it.readNBytes(maxBytes.toInt()) }

    fun text(url: String): String = bytes(url, 16L * 1024 * 1024).toString(Charsets.UTF_8)

    /** Streams [url] to [dest] through a .part file, so a half download never looks finished. */
    fun download(url: String, dest: File) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        try {
            open(url, Duration.ofHours(1)).body().use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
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
        val parsed = RssParser.parse(feedUrl, bytes(feedUrl).toString(Charsets.UTF_8))
        if (keep) synchronized(feeds) { feeds[feedUrl] = System.currentTimeMillis() to parsed }
        return parsed
    }

    /** The feed's own entry for an episode: show notes, publisher transcript links, chapters. */
    fun feedEpisode(feedUrl: String, guid: String): ParsedEpisode? =
        feed(feedUrl).episodes.firstOrNull { it.guid == guid }

    /**
     * The publisher's transcript for an episode, if the feed links one. Saved on disk, so it's
     * only fetched once (an empty list is saved too: "the feed has none").
     */
    fun feedTranscript(key: String, feedUrl: String, guid: String): List<TranscriptSegment> {
        val cache = File(AppFiles.feedTranscripts, "$key.json")
        if (cache.exists()) runCatching { return PcFiles.json.decodeFromString(segs, cache.readText()) }
        val ep = feedEpisode(feedUrl, guid) ?: return emptyList()
        val link = TranscriptParsers.bestLink(ep.transcripts, Locale.getDefault().language)
        val format = link?.let { TranscriptParsers.formatOf(it) }
        val out = if (link == null || format == null) emptyList()
            else TranscriptParsers.parse(bytes(link.url, 16L * 1024 * 1024).toString(Charsets.UTF_8), format)
        runCatching { AppFiles.writeAtomic(cache, PcFiles.json.encodeToString(segs, out)) }
        return out
    }
    private val segs = ListSerializer(TranscriptSegment.serializer())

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
