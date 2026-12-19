package app.podcastplayer.pc

import app.podcastplayer.core.pc.LlmAsk
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** Thrown when a request was cut off by a pause. */
class LlmStopped : Exception("Stopped for a pause")

/**
 * A small client for the local Ollama server. Remembers which models it loaded, so a pause
 * that asks for the graphics memory back unloads only those (keep_alive 0) and never someone
 * else's.
 */
class Ollama(private val baseUrl: String) {
    @Volatile private var http = newClient()
    private fun newClient() = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
    private val loaded = HashSet<String>()
    @Volatile private var inFlight: CompletableFuture<*>? = null
    /** Models that refused the think option (not a thinking model): don't send it again. */
    private val noThink = HashSet<String>()

    private fun uri(path: String) = URI(baseUrl.trimEnd('/') + path)

    /** Installed models and their sizes in bytes, sorted by name, or null when Ollama isn't running. */
    fun models(): Map<String, Long>? = runCatching {
        // A one-off connection, closed straight away: a kept-alive idle connection looks to GPU
        // monitors like the app is still using Ollama.
        val conn = uri("/api/tags").toURL().openConnection() as java.net.HttpURLConnection
        val body = try {
            conn.connectTimeout = 3_000
            conn.readTimeout = 5_000
            conn.setRequestProperty("Connection", "close")
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val arr = AppJson.parseToJsonElement(body).jsonObject["models"] as? JsonArray ?: return emptyMap()
        arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            name to (o["size"]?.jsonPrimitive?.longOrNull ?: 0L)
        }.sortedBy { it.first }.toMap()
    }.getOrNull()

    /** Sends one request and returns the model's answer text. Throws [LlmStopped] if [cancel] cut it off. */
    fun chat(model: String, ask: LlmAsk, contextTokens: Int = CONTEXT): String {
        val thinkOff = model !in noThink
        val first = send(model, ask, contextTokens, thinkOff)
        if (thinkOff && first.statusCode() == 400 && first.body().contains("think", ignoreCase = true)) {
            noThink += model
            return answer(send(model, ask, contextTokens, thinkOff = false))
        }
        return answer(first)
    }

    private fun answer(r: HttpResponse<String>): String {
        if (r.statusCode() !in 200..299) throw IOException("Ollama: HTTP ${r.statusCode()} ${r.body().take(200)}")
        val msg = AppJson.parseToJsonElement(r.body()).jsonObject["message"]?.jsonObject
        return msg?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    /** [thinkOff] asks thinking models to answer straight away (models that can't think refuse the option). */
    private fun send(model: String, ask: LlmAsk, contextTokens: Int, thinkOff: Boolean): HttpResponse<String> {
        val body = buildJsonObject {
            put("model", model)
            put("stream", false)
            put("keep_alive", KEEP_ALIVE)
            if (thinkOff) put("think", false)
            put("format", ask.schema)
            putJsonObject("options") {
                put("temperature", 0)
                put("num_ctx", contextTokens)
            }
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", ask.system) })
                add(buildJsonObject { put("role", "user"); put("content", ask.user) })
            }
        }
        val req = HttpRequest.newBuilder(uri("/api/chat"))
            .timeout(Duration.ofMinutes(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        synchronized(loaded) { loaded += model }
        val f = http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
        inFlight = f
        try {
            return f.get()
        } catch (e: CancellationException) {
            throw LlmStopped()
        } catch (e: ExecutionException) {
            throw (e.cause as? IOException) ?: IOException(e.cause?.message ?: "Ollama request failed", e.cause)
        } finally {
            inFlight = null
        }
    }

    /** Cuts off the running request (a pause with now: true). */
    fun cancel() {
        inFlight?.cancel(true)
    }

    /** Frees the graphics memory of the models this helper loaded. */
    fun unloadOurs() {
        val models = synchronized(loaded) { loaded.toList().also { loaded.clear() } }
        for (m in models) runCatching {
            val body = buildJsonObject { put("model", m); put("keep_alive", 0) }.toString().toByteArray()
            val conn = uri("/api/generate").toURL().openConnection() as java.net.HttpURLConnection
            try {
                conn.connectTimeout = 3_000
                conn.readTimeout = 30_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Connection", "close")
                conn.outputStream.use { it.write(body) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
        // Drop the chat connection too, rather than leaving it open (and looking busy) for minutes.
        if (inFlight == null) {
            val old = http
            http = newClient()
            runCatching { (old as? AutoCloseable)?.close() }
        }
    }

    companion object {
        const val DEFAULT_URL = "http://localhost:11434"
        /** Room for an ad window (about 3,500 tokens) or a chapter (up to about 2,500) with plenty to spare. */
        const val CONTEXT = 8192
        /** Ollama frees the model by itself this long after the last request. */
        const val KEEP_ALIVE = "5m"
    }
}

private val AppJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
