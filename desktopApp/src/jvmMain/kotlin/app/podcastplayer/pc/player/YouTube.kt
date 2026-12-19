package app.podcastplayer.pc.player

import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.video.VideoSource
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit

@Serializable
data class YtVideo(
    val id: String,
    val title: String,
    val channel: String = "",
    val channelId: String? = null,
    val durationMs: Long? = null,
)

@Serializable
data class YtLists(
    val signedIn: Boolean = false,
    val watchLater: List<YtVideo> = emptyList(),
    /** Recent uploads from subscribed channels, newest first. */
    val subscriptions: List<YtVideo> = emptyList(),
    /** Subscribed channels: id to name. */
    val channels: Map<String, String> = emptyMap(),
    val checkedAt: Long = 0,
    val error: String? = null,
)

/**
 * The person's own YouTube account, used through the video window's browser profile (a separate
 * Edge profile kept in the app's folder). They sign in there once; videos then play as them, and
 * every few hours the PC reads Watch Later and their subscriptions with yt-dlp, using that
 * profile's cookies (read over the browser's local debugging port into a file only this app uses).
 * Saving videos never uses the account.
 */
class YouTube {
    private val file = File(AppFiles.dir, "youtube.json")
    private val _lists = MutableStateFlow(
        runCatching { SyncFiles.json.decodeFromString(YtLists.serializer(), file.readText()) }.getOrDefault(YtLists())
    )
    val lists: StateFlow<YtLists> = _lists
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val wake = Channel<Unit>(Channel.CONFLATED)

    val profile: File get() = File(AppFiles.dir, "video-browser").apply { mkdirs() }
    private val cookies: File get() = File(AppFiles.dir, "youtube-cookies.txt")

    fun refresh() { wake.trySend(Unit) }

    /** Opens YouTube's sign-in in the video window's profile. */
    fun signIn() {
        val url = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"
        val edge = edge()
        if (edge != null) ProcessBuilder(edge.absolutePath, "--user-data-dir=${profile.absolutePath}", "--no-first-run", url).start()
        else java.awt.Desktop.getDesktop().browse(URI(url))
    }

    /** Forgets the account: the profile (sign-in) and the lists. */
    fun signOut() {
        profile.deleteRecursively()
        cookies.delete()
        save(YtLists(checkedAt = System.currentTimeMillis()))
    }

    /** Reads the lists every six hours, or when asked. */
    fun start(scope: CoroutineScope, videos: Videos) = scope.launch(Dispatchers.IO) {
        while (isActive) {
            val l = _lists.value
            if (Prefs.value.youtubeAccount && File(profile, "Local State").exists() && System.currentTimeMillis() - l.checkedAt > 6 * 60 * 60_000L) check(videos)
            if (withTimeoutOrNull(30 * 60_000L) { wake.receive() } != null && Prefs.value.youtubeAccount) check(videos)
        }
    }

    private fun check(videos: Videos) {
        _busy.value = true
        try {
            val result = runCatching {
                exportCookies()
                VideoTools.ensure()
                val wl = list("https://www.youtube.com/playlist?list=WL", 200)
                val subs = list("https://www.youtube.com/feed/subscriptions", 80)
                val channels = subs.mapNotNull { v -> v.channelId?.let { it to v.channel } }.toMap()
                YtLists(true, wl, subs, channels, System.currentTimeMillis())
            }
            val l = result.getOrElse { e ->
                _lists.value.copy(checkedAt = System.currentTimeMillis(), error = e.message ?: e.javaClass.simpleName,
                    signedIn = (e as? NotSignedIn)?.let { false } ?: _lists.value.signedIn)
            }
            save(l)
            if (result.isSuccess) videos.useChannels(l.channels)
        } finally {
            _busy.value = false
        }
    }

    private fun save(l: YtLists) {
        _lists.value = l
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(YtLists.serializer(), l)) }
    }

    private fun list(url: String, max: Int): List<YtVideo> {
        val out = VideoTools.run(
            VideoTools.baseArgs() + listOf("--cookies", cookies.absolutePath, "--flat-playlist", "-J", "--playlist-end", max.toString(), url),
            240,
        )
        val root = Json.parseToJsonElement(out.substring(out.indexOf('{'))).jsonObject
        return root["entries"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it.length == 11 } ?: return@mapNotNull null
            YtVideo(
                id = id,
                title = o.str("title").orEmpty(),
                channel = o.str("channel") ?: o.str("uploader").orEmpty(),
                channelId = o.str("channel_id"),
                durationMs = o["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).toLong() },
            )
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    private class NotSignedIn : IOException("Not signed in to YouTube in the video window yet")

    /**
     * Starts the profile's browser hidden with a local debugging port, reads its YouTube and
     * Google cookies, and writes them in the cookies.txt format yt-dlp reads. Fails while the
     * video window is open (the profile is in use).
     */
    private fun exportCookies() {
        val edge = edge() ?: throw IOException("Microsoft Edge wasn't found")
        val portFile = File(profile, "DevToolsActivePort")
        portFile.delete()
        val p = ProcessBuilder(
            edge.absolutePath, "--headless=new", "--user-data-dir=${profile.absolutePath}", "--remote-debugging-port=0",
            "--no-first-run", "--disable-gpu", "about:blank",
        ).redirectErrorStream(true).start()
        try {
            val deadline = System.currentTimeMillis() + 20_000
            while (!portFile.exists() || portFile.readLines().size < 2) {
                if (System.currentTimeMillis() > deadline) throw IOException("Close the video window, then try again (the browser profile is in use)")
                Thread.sleep(200)
            }
            val (port, path) = portFile.readLines().let { it[0].trim() to it[1].trim() }
            val text = cdp("ws://127.0.0.1:$port$path", """{"id":1,"method":"Storage.getCookies"}""")
            val all = Json.parseToJsonElement(text).jsonObject["result"]?.jsonObject?.get("cookies")?.jsonArray.orEmpty()
            val wanted = all.map { it.jsonObject }.filter { c ->
                val d = c.str("domain").orEmpty()
                d.endsWith("youtube.com") || d.endsWith("google.com")
            }
            if (wanted.none { it.str("domain").orEmpty().endsWith("youtube.com") && it.str("name") in setOf("SAPISID", "__Secure-3PAPISID", "LOGIN_INFO") }) throw NotSignedIn()
            val lines = wanted.map { c ->
                val d = c.str("domain").orEmpty()
                val expires = c["expires"]?.jsonPrimitive?.doubleOrNull?.toLong()?.coerceAtLeast(0) ?: 0
                listOf(
                    d, if (d.startsWith(".")) "TRUE" else "FALSE", c.str("path") ?: "/",
                    if (c["secure"]?.jsonPrimitive?.booleanOrNull == true) "TRUE" else "FALSE",
                    expires.toString(), c.str("name").orEmpty(), c.str("value").orEmpty(),
                ).joinToString("\t")
            }
            AppFiles.writeAtomic(cookies, "# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
        } finally {
            p.descendants().forEach { it.destroyForcibly() }
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
        }
    }

    /** One DevTools request over a WebSocket; returns the reply with the same id. */
    private fun cdp(ws: String, request: String): String {
        val reply = CompletableFuture<String>()
        val buf = StringBuilder()
        val socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI(ws), object : WebSocket.Listener {
            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                buf.append(data)
                if (last) {
                    val msg = buf.toString(); buf.setLength(0)
                    if (Json.parseToJsonElement(msg).jsonObject["id"]?.jsonPrimitive?.longOrNull == 1L) reply.complete(msg)
                }
                webSocket.request(1)
                return null
            }
            override fun onError(webSocket: WebSocket, error: Throwable) { reply.completeExceptionally(error) }
        }).get(10, TimeUnit.SECONDS)
        socket.sendText(request, true)
        return try { reply.get(15, TimeUnit.SECONDS) } finally { runCatching { socket.abort() } }
    }

    companion object {
        /** Edge, which every Windows PC has. */
        fun edge(): File? = listOf(
            System.getenv("ProgramFiles(x86)")?.let { File(it, "Microsoft\\Edge\\Application\\msedge.exe") },
            System.getenv("ProgramFiles")?.let { File(it, "Microsoft\\Edge\\Application\\msedge.exe") },
        ).firstOrNull { it?.exists() == true }

        /** A YouTube video that isn't a podcast episode, as an episode the video window can play. */
        fun episode(v: YtVideo): SyncEpisode = SyncEpisode(
            key = PcFiles.key("youtube", v.id), feedUrl = "youtube:${v.channelId.orEmpty()}", guid = v.id, title = v.title,
            podcastTitle = v.channel, artworkUrl = "https://i.ytimg.com/vi/${v.id}/mqdefault.jpg", durationMs = v.durationMs,
        )

        fun isYouTubeOnly(e: SyncEpisode) = e.feedUrl.startsWith("youtube:")

        fun source(v: YtVideo) = VideoSource.youtube(v.id, v.title, "account")
    }
}
