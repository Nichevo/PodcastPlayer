package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.pc.AppFiles
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** Feeds, artwork and saved transcripts for the player. */
object Net {
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(20)).build()

    /** GET with redirects followed by hand (podcast hosts hop between https and http). */
    fun bytes(url: String, maxBytes: Long = 64L * 1024 * 1024): ByteArray {
        var uri = URI(url.trim())
        repeat(10) {
            val r = http.send(
                HttpRequest.newBuilder(uri).header("User-Agent", "PodcastPlayer").timeout(Duration.ofSeconds(60)).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val loc = r.headers().firstValue("Location").orElse(null)
            if (r.statusCode() in 300..399 && loc != null) { r.body().close(); uri = uri.resolve(loc.trim().replace(" ", "%20")); return@repeat }
            if (r.statusCode() !in 200..299) { r.body().close(); throw IOException("HTTP ${r.statusCode()}") }
            return r.body().use { it.readNBytes(maxBytes.toInt()) }
        }
        throw IOException("Too many redirects")
    }

    private val feeds = ConcurrentHashMap<String, Pair<Long, ParsedPodcast>>()

    /** A podcast's feed, kept for 15 minutes. */
    fun feed(feedUrl: String): ParsedPodcast {
        feeds[feedUrl]?.takeIf { System.currentTimeMillis() - it.first < 15 * 60_000 }?.let { return it.second }
        val parsed = RssParser.parse(feedUrl, bytes(feedUrl).toString(Charsets.UTF_8))
        feeds[feedUrl] = System.currentTimeMillis() to parsed
        return parsed
    }

    /** What the helper made for an episode on this PC (transcript, ads, chapters, summary), if anything. */
    fun result(key: String): PcResult? =
        PcResult.parse(File(AppFiles.results, "$key.json").takeIf { it.exists() }?.readText())
}
