package app.podcastplayer.pc.player

import app.podcastplayer.pc.AppFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A running homepod-sender: a small program on this PC that plays sound on HomePods, over AirPlay. Only its starter knows [token]. */
class SenderLink(val port: Int, val token: String, val alive: () -> Boolean = { true }, val end: () -> Unit = {}) {
    /** It answered, but no. */
    class Refused(val code: String, message: String) : IOException(message)

    fun connect(method: String, path: String, readMs: Int): HttpURLConnection =
        (URI("http://127.0.0.1:$port$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 2_000
            readTimeout = readMs
            setRequestProperty("X-HomePod-Sender", token)
        }

    fun call(method: String, path: String, body: JsonObject? = null, readMs: Int = 5_000): JsonObject {
        val c = connect(method, path, readMs)
        try {
            if (method == "POST") {
                val bytes = (body ?: JsonObject(emptyMap())).toString().toByteArray()
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val ok = c.responseCode in 200..299
            val text = (if (ok) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            if (!ok) throw Refused(json.text("code").orEmpty(), json.text("error") ?: "HTTP ${c.responseCode}")
            return json
        } finally {
            c.disconnect()
        }
    }
}

private fun JsonObject.value(name: String): JsonPrimitive? = (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
private fun JsonObject.text(name: String): String? = value(name)?.contentOrNull
private fun JsonObject.long(name: String): Long? = value(name)?.longOrNull
private fun JsonObject.list(name: String): List<JsonObject> = this[name]?.let { l: JsonElement -> runCatching { l.jsonArray.map { it.jsonObject } }.getOrNull() }.orEmpty()

/**
 * Plays on HomePods through homepod-sender. What it's told goes through one thread, in order: so a pause never makes
 * the window wait, and never cuts off what was started after it.
 */
class HomePods(private val program: () -> File? = { find() }, private val launch: (List<String>) -> SenderLink = { start(program() ?: throw NoSpeaker("The HomePod sender isn't on this PC"), it) }) {
    private val desk = Executors.newSingleThreadExecutor { r -> Thread(r, "homepods").apply { isDaemon = true } }
    private var link: SenderLink? = null
    private var allowed: Set<String> = emptySet()
    /** The stream that plays now. Only touched by [desk]. */
    private var current = -1L
    /** Set here, and given again when they're connected anew: they go back to their own loudness when they're released. */
    private val volumes = HashMap<String, Int>()

    @Volatile var onVolumes: (Map<String, Int>) -> Unit = {}

    val available: Boolean by lazy { program() != null }

    /** Starts a new stream on [names]. [known]: the others that may be picked later, so the sender needn't start again for them. */
    fun open(names: List<String>, known: List<String> = names): SoundOut = try {
        desk.submit<SoundOut> {
            val l = sender((known + names).toSet(), names)
            val answer = l.call("POST", "/v1/play", buildJsonObject {
                putJsonArray("devices") {
                    for (n in names) add(buildJsonObject { put("name", n); volumes[n]?.let { put("volume", it) } })
                }
            }, CONNECT_MS)
            tellVolumes(answer)
            val stream = answer.long("stream") ?: throw IOException("no stream")
            current = stream
            Out(l, stream)
        }.get()
    } catch (e: ExecutionException) {
        val why = e.cause
        throw why as? NoSpeaker ?: NoSpeaker("Couldn't play on ${if (names.size == 1) names.single() else "the HomePods"}: ${why?.message ?: "no answer"}")
    }

    /** Lets go of the HomePods: they're as loud as before, and free for others. */
    fun release() = later { volumes.clear(); current = -1; link?.call("POST", "/v1/stop") }

    /** Volumes that still have to be sent. A slider moves faster than HomePods follow: only its last place counts. */
    private val wanted = ConcurrentHashMap<String, Int>()

    fun volume(name: String, to: Int) { if (wanted.put(name, to.coerceIn(0, 100)) == null) later { sendVolume(name) } }

    private fun sendVolume(name: String) {
        val v = wanted.remove(name) ?: return
        volumes[name] = v
        link?.call("POST", "/v1/volume", buildJsonObject { put("device", name); put("volume", v) })
    }

    fun look(known: List<String>, done: (Result<List<String>>) -> Unit) {
        desk.execute {
            done(runCatching {
                val l = sender(known.toSet(), emptyList())
                // One look can miss some of them.
                List(2) { l.call("GET", "/v1/devices", readMs = 15_000).list("devices") }.flatten()
                    .filter { it.value("homepod")?.booleanOrNull == true }.mapNotNull { it.text("name") }.distinct().sorted()
            })
        }
    }

    fun close() {
        runCatching { desk.submit { link?.end?.invoke(); link = null }.get(8, TimeUnit.SECONDS) }
        desk.shutdown()
    }

    private fun later(act: () -> Unit) { runCatching { desk.execute { runCatching(act) } } }

    /** The running sender, started (again) if it doesn't run or if [need] has one that it wasn't told about. */
    private fun sender(may: Set<String>, need: List<String>): SenderLink {
        link?.let { l ->
            if (l.alive() && allowed.containsAll(need)) return l
            l.end()
            link = null
        }
        current = -1
        return launch(may.toList()).also { link = it; allowed = may }
    }

    private fun tellVolumes(status: JsonObject) {
        val v = status.list("devices").mapNotNull { d -> d.text("name")?.let { n -> d.value("volume")?.intOrNull?.let { n to it } } }.toMap()
        if (v.isNotEmpty()) onVolumes(v)
    }

    /** One stream. What has been heard is asked for a few times a second, and counted on in between. */
    private inner class Out(private val link: SenderLink, private val stream: Long) : SoundOut {
        private inner class Seen(val heard: Long, val at: Long, val moving: Boolean)
        @Volatile private var seen = Seen(0, System.nanoTime(), false)
        @Volatile private var written = 0L
        @Volatile private var closed = false
        @Volatile override var problem: String? = null
            private set
        private var last = 0L
        private val pipe = link.connect("POST", "/v1/pcm?stream=$stream", 5_000).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/octet-stream")
            setChunkedStreamingMode(16 * 1024)
        }
        private val out = pipe.outputStream

        init { thread(name = "homepod-place", isDaemon = true) { watch() } }

        private fun watch() {
            var missed = 0
            while (!closed && problem == null) {
                try {
                    val s = link.call("GET", "/v1/status")
                    if (closed) return
                    missed = 0
                    val state = s.text("state")
                    if (s.long("stream") != stream || state == "failed") {
                        problem = "The HomePods stopped answering. Press play to carry on."
                        return
                    }
                    val heard = s.long("frames_heard") ?: 0
                    // It says "playing" once the sound is on its way, a second and a half before it's heard.
                    seen = Seen(heard, System.nanoTime(), state == "playing" && heard > seen.heard)
                    tellVolumes(s)
                } catch (_: IOException) {
                    if (++missed >= 5) { problem = "The HomePod sender stopped. Press play to carry on."; return }
                }
                Thread.sleep(if (seen.heard == 0L) START_POLL_MS else POLL_MS)
            }
        }

        override val frames: Long
            @Synchronized get() {
                val s = seen
                val since = if (s.moving) minOf(System.nanoTime() - s.at, MOST_AHEAD_NS) * AudioEngine.RATE / 1_000_000_000L else 0L
                last = maxOf(last, minOf(written, s.heard + since))
                return last
            }

        override fun write(buf: ByteArray, at: Int, size: Int) {
            // Not all that the sender would take: the EQ and the parts of a song would be heard so much later.
            while (written - frames > AHEAD_FRAMES) { check(); Thread.sleep(20) }
            check()
            out.write(buf, at, size)
            out.flush()
            written += size / 4
        }

        override fun drain() {
            check()
            val answer = link.call("POST", "/v1/drain", buildJsonObject { put("stream", stream); put("frames", written) }, 30_000)
            if (answer.value("drained")?.booleanOrNull != true) { check(); throw IOException("not all of it was heard") }
            seen = Seen(written, System.nanoTime(), false)
        }

        private fun check() {
            if (closed) throw IOException("closed")
            problem?.let { throw IOException(it) }
        }

        override fun close() {
            if (closed) return
            closed = true
            later {
                // Silence, but only if nothing else was started since.
                if (current == stream) { current = -1; runCatching { link.call("POST", "/v1/flush") } }
                pipe.disconnect()
            }
        }
    }

    companion object {
        private const val CONNECT_MS = 45_000
        private const val POLL_MS = 200L
        /** Until it's heard: what follows it, such as this PC, joins in sooner. */
        private const val START_POLL_MS = 50L
        private const val AHEAD_FRAMES = AudioEngine.RATE * 4L
        private const val MOST_AHEAD_NS = 600_000_000L

        /** With the app's other tools, or in a folder homepod-sender next to the app, where updates leave it alone. */
        fun find(): File? {
            val exe = AppFiles.exe("homepod-sender")
            System.getenv("PODCASTPLAYER_HOMEPOD_SENDER")?.let(::File)?.takeIf { it.isFile }?.let { return it }
            return (sequenceOf(File(AppFiles.tools, exe)) +
                generateSequence(File(System.getProperty("java.home")).parentFile) { it.parentFile }.take(3).map { File(File(it, "homepod-sender"), exe) })
                .firstOrNull { it.isFile }
        }

        private fun start(exe: File, allow: List<String>): SenderLink {
            val token = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val p = ProcessBuilder(listOf(exe.path, "serve", "--port", "0", "--exit-with-stdin", "yes") + allow.flatMap { listOf("--allow", it) })
                .redirectError(File(AppFiles.dir, "homepod-sender.log"))
                .apply { environment()["HOMEPOD_SENDER_TOKEN"] = token }
                .start()
            // Closing its input lets it put the HomePods back as they were; ending it by force wouldn't.
            fun end() { runCatching { p.outputStream.close() }; if (!p.waitFor(7, TimeUnit.SECONDS)) p.destroy() }
            val line = p.inputStream.bufferedReader().readLine()
            val ready = line?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
            val port = ready?.value("port")?.intOrNull
            if (ready?.value("ready")?.booleanOrNull != true || port == null) {
                end()
                throw NoSpeaker(if (ready?.text("code") == "already_running") "Another program is using the HomePod sender" else "The HomePod sender didn't start: ${ready?.text("error") ?: "see homepod-sender.log"}")
            }
            return SenderLink(port, token, p::isAlive, ::end)
        }
    }
}
