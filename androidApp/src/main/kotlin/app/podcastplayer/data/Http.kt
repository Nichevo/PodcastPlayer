package app.podcastplayer.data

import app.podcastplayer.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

object Http {
    val userAgent = "PodcastPlayer/${BuildConfig.VERSION_NAME} (Android)"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }
        .build()

    /**
     * For episode and model downloads. HTTP/1.1 gives each download its own connection, so a
     * download the app reads slowly is held back by the network. Over HTTP/2, many downloads share
     * one connection and OkHttp buffers up to 16 MB per download in memory, which ran the app out
     * of memory with many episodes downloading at once.
     */
    val downloadClient: OkHttpClient = client.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()

    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            decode(resp)
        }
    }

    /** A downloaded feed and what the server says identifies this version of it. */
    class Feed(val text: String, val validator: FeedValidator?)

    /** The ETag and Last-Modified of a feed version, sent back so an unchanged feed isn't downloaded again. */
    data class FeedValidator(val etag: String?, val lastModified: String?)

    /**
     * Downloads a feed. With [known] (the version already stored), the server is asked only for
     * something newer: null means the feed hasn't changed.
     */
    suspend fun getFeed(url: String, known: FeedValidator? = null): Feed? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).apply {
            known?.etag?.let { header("If-None-Match", it) }
            known?.lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        client.newCall(req).execute().use { resp ->
            if (known != null && resp.code == 304) return@withContext null
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            val validator = FeedValidator(resp.header("ETag"), resp.header("Last-Modified"))
                .takeIf { it.etag != null || it.lastModified != null }
            Feed(decode(resp), validator)
        }
    }

    /**
     * The body as text. When the server doesn't name a character set, an XML file's own
     * encoding declaration is used (some feeds are Latin-1 and would otherwise show garbled accents).
     */
    private fun decode(resp: Response): String {
        val body = resp.body
        if (body.contentType()?.charset() != null) return body.string()
        val bytes = body.bytes()
        val hasBom = bytes.size >= 2 && ((bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte()) ||
            (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) || (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()))
        val declared = if (hasBom) null else {
            val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
            if (head.trimStart().startsWith("<?xml")) {
                Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']").find(head.substringBefore("?>"))?.groupValues?.get(1)
            } else null
        }
        val charset = declared?.let { runCatching { Charset.forName(it) }.getOrNull() }
        return when {
            charset != null -> String(bytes, charset)
            hasBom && bytes[0] == 0xEF.toByte() -> String(bytes, 3.coerceAtMost(bytes.size), (bytes.size - 3).coerceAtLeast(0), Charsets.UTF_8)
            hasBom -> String(bytes, Charsets.UTF_16)
            else -> String(bytes, Charsets.UTF_8)
        }
    }
}
