package app.podcastplayer.books.data

import android.content.Context
import app.podcastplayer.books.BuildConfig
import app.podcastplayer.core.export.DropboxAuth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object Http {
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "PodcastPlayerBooks/${BuildConfig.VERSION_NAME} (Android)").build()) }.build()
}

/** The key of your own Dropbox app and what lets this phone in. */
data class DropboxLogin(val appKey: String, val refreshToken: String)

object Logins {
    private fun prefs(context: Context) = context.getSharedPreferences("dropbox", Context.MODE_PRIVATE)

    /** The connection of the podcast app on this phone, or null if it isn't there, too old, or not connected. */
    fun fromPodcastApp(context: Context): DropboxLogin? = runCatching {
        context.contentResolver.query(android.net.Uri.parse("content://${BuildConfig.PODCAST_APP}.link/dropbox"), null, null, null, null)?.use { c -> if (c.moveToFirst()) DropboxLogin(c.getString(0), c.getString(1)) else null }
    }.getOrNull()

    fun own(context: Context): DropboxLogin? = prefs(context).let { p -> p.getString("refresh", null)?.ifEmpty { null }?.let { DropboxLogin(p.getString("key", "")!!, it) } }

    fun find(context: Context): DropboxLogin? = fromPodcastApp(context) ?: own(context)

    /** Starts connecting this app by itself. Returns the page to open; Dropbox shows a code there for [finish]. */
    fun start(context: Context, appKey: String): String {
        val random = java.security.SecureRandom()
        val verifier = DropboxAuth.verifier { random.nextInt(it) }
        prefs(context).edit().putString("key", appKey).putString("verifier", verifier).apply()
        return DropboxAuth.authorizeUrl(appKey, DropboxAuth.challenge(verifier) { java.security.MessageDigest.getInstance("SHA-256").digest(it) })
    }

    fun started(context: Context): Boolean = prefs(context).getString("verifier", null) != null

    fun finish(context: Context, code: String) {
        val p = prefs(context)
        val token = Dropbox.requestToken(DropboxAuth.exchangeForm(p.getString("key", "")!!, code.trim(), p.getString("verifier", "")!!))["refresh_token"] ?: throw IOException("Dropbox didn't let this app in")
        p.edit().putString("refresh", token).remove("verifier").apply()
    }

    fun forget(context: Context) = prefs(context).edit().clear().apply()
}

/** The app's folder in Dropbox. Every call waits for the network. */
class Dropbox(private val login: DropboxLogin) {
    private var token: String? = null

    private fun token(new: Boolean): String = token.takeIf { !new } ?: (requestToken(DropboxAuth.refreshForm(login.appKey, login.refreshToken))["access_token"] ?: throw IOException("Dropbox didn't let this app in")).also { token = it }

    /** False if the file isn't there. */
    private fun <T> download(path: String, use: (Response) -> T): T? = call({ t ->
        Request.Builder().url("https://content.dropboxapi.com/2/files/download").header("Authorization", "Bearer $t")
            .header("Dropbox-API-Arg", DropboxAuth.asciiJson("{\"path\":${DropboxAuth.jsonString("/$path")}}")).post(ByteArray(0).toRequestBody(OCTETS)).build()
    }, use)

    fun readText(path: String): String? = download(path) { it.body.string() }
    fun download(path: String, to: File): Boolean = download(path) { r -> to.outputStream().use { out -> r.body.byteStream().use { it.copyTo(out) } }; true } ?: false

    fun write(path: String, text: String) {
        call({ t ->
            Request.Builder().url(DropboxAuth.UPLOAD).header("Authorization", "Bearer $t").header("Dropbox-API-Arg", DropboxAuth.uploadArg("/$path")).post(text.toByteArray().toRequestBody(OCTETS)).build()
        }) {} ?: throw IOException("Dropbox couldn't save $path")
    }

    private fun <T> call(build: (String) -> Request, use: (Response) -> T): T? {
        var fresh = false
        var waited = false
        while (true) {
            Http.client.newCall(build(token(fresh))).execute().use { r ->
                when {
                    r.isSuccessful -> return use(r)
                    // What Dropbox answers when there's no such file.
                    r.code == 409 -> return null
                    r.code == 401 && !fresh -> { fresh = true }
                    r.code == 429 && !waited -> { waited = true; Thread.sleep((r.header("Retry-After")?.toLongOrNull() ?: 5).coerceIn(1, 30) * 1000) }
                    else -> throw IOException("Dropbox answered with error ${r.code}")
                }
            }
        }
    }

    companion object {
        private val OCTETS = "application/octet-stream".toMediaType()

        internal fun requestToken(form: Map<String, String>): Map<String, String> {
            val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            Http.client.newCall(Request.Builder().url(DropboxAuth.TOKEN).post(body).build()).execute().use { r ->
                val text = r.body.string()
                if (!r.isSuccessful) throw IOException(if (r.code == 400) "Dropbox doesn't know this connection any more" else "Dropbox answered with error ${r.code}")
                return Json.parseToJsonElement(text).jsonObject.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }.toMap()
            }
        }
    }
}
