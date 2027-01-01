package app.podcastplayer.pc

import app.podcastplayer.core.export.DropboxAuth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration

/** The same Dropbox app folder the phone exports to, signed in with the same app key. */
class Dropbox(private val appKey: String, private val refreshToken: String) {
    private var accessToken: String? = null

    data class Entry(val path: String, val size: Long)

    private fun token(force: Boolean = false): String {
        if (!force) accessToken?.let { return it }
        // The sync loop and the helper each make a new Dropbox every minute or so: share the access
        // token between them until shortly before it runs out, rather than asking for a new one each time.
        val now = System.currentTimeMillis()
        if (!force) tokens[refreshToken]?.takeIf { it.second > now }?.let { accessToken = it.first; return it.first }
        val reply = requestToken(DropboxAuth.refreshForm(appKey, refreshToken))
        val t = reply["access_token"] ?: throw IOException("Dropbox didn't return an access token")
        val lifeMs = (reply["expires_in"]?.toLongOrNull() ?: 4 * 3600L) * 1000
        tokens[refreshToken] = t to now + lifeMs - 10 * 60_000L
        accessToken = t
        return t
    }

    /** A small file's text, or null if it isn't there. */
    fun readText(path: String): String? {
        val r = send(okCodes = setOf(409)) { tok ->
            HttpRequest.newBuilder(URI(DOWNLOAD))
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.asciiJson("""{"path":${DropboxAuth.jsonString("/$path")}}"""))
                .POST(HttpRequest.BodyPublishers.noBody())
        }
        val text = r.text()
        return if (r.code == 409) null else text
    }

    /** Downloads a file of any size to [dest]. Returns its size. */
    fun download(path: String, dest: File): Long {
        val tmp = File(dest.parentFile, dest.name + ".part")
        try {
            val r = send { tok ->
                HttpRequest.newBuilder(URI(DOWNLOAD))
                    .header("Authorization", "Bearer $tok")
                    .header("Dropbox-API-Arg", DropboxAuth.asciiJson("""{"path":${DropboxAuth.jsonString("/$path")}}"""))
                    .POST(HttpRequest.BodyPublishers.noBody())
            }
            r.body.use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return dest.length()
        } finally {
            tmp.delete()
        }
    }

    /** Names the file's current version, without fetching it; null when it isn't there. */
    fun version(path: String): String? =
        (rpc(METADATA, """{"path":${DropboxAuth.jsonString("/$path")}}""", okCodes = setOf(409))?.get("rev") as? JsonPrimitive)?.content

    fun write(path: String, text: String) = write(path, text.toByteArray())

    fun write(path: String, bytes: ByteArray) {
        send { tok ->
            HttpRequest.newBuilder(URI(DropboxAuth.UPLOAD))
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.uploadArg("/$path"))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
        }.text()
    }

    /** Files directly in [folder]; empty if the folder doesn't exist yet. */
    /** The files in [folder]; [deep]: also those in folders inside it. */
    fun list(folder: String, deep: Boolean = false): List<Entry> {
        val out = ArrayList<Entry>()
        var resp = rpc(LIST, """{"path":${DropboxAuth.jsonString("/" + folder.trimEnd('/'))},"recursive":$deep,"limit":2000}""", okCodes = setOf(409))
            ?: return out
        while (true) {
            (resp["entries"] as? JsonArray)?.forEach { e ->
                val o = e as? JsonObject ?: return@forEach
                if ((o[".tag"] as? JsonPrimitive)?.content != "file") return@forEach
                val p = (o["path_display"] as? JsonPrimitive)?.content ?: return@forEach
                out += Entry(p.removePrefix("/"), (o["size"] as? JsonPrimitive)?.longOrNull ?: 0)
            }
            if ((resp["has_more"] as? JsonPrimitive)?.booleanOrNull != true) break
            val cursor = (resp["cursor"] as? JsonPrimitive)?.content ?: break
            resp = rpc(LIST_CONTINUE, """{"cursor":${DropboxAuth.jsonString(cursor)}}""") ?: break
        }
        return out
    }

    fun delete(path: String) {
        rpc(DropboxAuth.DELETE, DropboxAuth.deleteBody("/$path"), okCodes = setOf(409))
    }

    private fun rpc(url: String, json: String, okCodes: Set<Int> = emptySet()): JsonObject? {
        val r = send(okCodes = okCodes) { tok ->
            HttpRequest.newBuilder(URI(url))
                .header("Authorization", "Bearer $tok")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
        }
        val text = r.text()
        if (r.code in okCodes && r.code !in 200..299) return null
        return Json.parseToJsonElement(text).jsonObject
    }

    /** Dropbox's reply; whoever gets it reads [body] to its end or closes it. */
    private class Reply(val code: Int, val body: InputStream) {
        fun text(): String = body.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** Runs a request, refreshing the token once on 401 and waiting once when rate limited. */
    private fun send(okCodes: Set<Int> = emptySet(), build: (String) -> HttpRequest.Builder): Reply {
        var refreshed = false
        var waited = false
        while (true) {
            val r = http.send(build(token()).timeout(Duration.ofMinutes(2)).build(), HttpResponse.BodyHandlers.ofInputStream())
            val reply = Reply(r.statusCode(), Stalls.guard(r.body()))
            if (reply.code in 200..299 || reply.code in okCodes) return reply
            val said = reply.text()
            when {
                reply.code == 401 && !refreshed -> { refreshed = true; token(force = true) }
                reply.code == 429 && !waited -> {
                    waited = true
                    val wait = r.headers().firstValue("Retry-After").orElse(null)?.toLongOrNull() ?: 5
                    Thread.sleep(wait.coerceIn(1, 60) * 1000)
                }
                else -> throw IOException("Dropbox: HTTP ${reply.code} ${said.take(200)}")
            }
        }
    }

    companion object {
        private const val DOWNLOAD = "https://content.dropboxapi.com/2/files/download"
        private const val METADATA = "https://api.dropboxapi.com/2/files/get_metadata"
        private const val LIST = "https://api.dropboxapi.com/2/files/list_folder"
        private const val LIST_CONTINUE = "https://api.dropboxapi.com/2/files/list_folder/continue"

        /** Access tokens by refresh token, with when to stop using them. */
        private val tokens = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

        val http: HttpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build()

        /** Swaps the code the user pasted for a long-lived refresh token. */
        fun exchange(appKey: String, code: String, verifier: String): String =
            requestToken(DropboxAuth.exchangeForm(appKey, code, verifier))["refresh_token"]
                ?: throw IOException("Dropbox didn't return a refresh token")

        private fun requestToken(form: Map<String, String>): Map<String, String> {
            val body = form.entries.joinToString("&") { (k, v) -> URLEncoder.encode(k, Charsets.UTF_8) + "=" + URLEncoder.encode(v, Charsets.UTF_8) }
            val r = http.send(
                HttpRequest.newBuilder(URI(DropboxAuth.TOKEN))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val text = Reply(r.statusCode(), Stalls.guard(r.body())).text()
            if (r.statusCode() !in 200..299) throw IOException("Dropbox sign-in failed (HTTP ${r.statusCode()}): ${text.take(200)}")
            return Json.parseToJsonElement(text).jsonObject.entries
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }.toMap()
        }
    }
}
