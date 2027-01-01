package app.podcastplayer.export

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.podcastplayer.core.export.DropboxAuth
import app.podcastplayer.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Where the export goes. Paths are relative, with "/" between folders. */
interface ExportTarget {
    /** A stable id, so each target remembers what it already has. */
    val id: String
    suspend fun write(path: String, bytes: ByteArray)
    suspend fun delete(path: String)

    /** Paths of the files directly in [folder]; empty when the folder isn't there yet. */
    suspend fun list(folder: String): List<String>

    /** A file's text, or null when it isn't there. */
    suspend fun readText(path: String): String?

    /** Streams a big file (episode audio) without holding it in memory. Returns the bytes sent. */
    suspend fun upload(path: String, input: InputStream, onProgress: suspend (Long) -> Unit = {}): Long
}

/** Reads up to [buf].size bytes, stopping early only at the end of the stream. */
internal fun InputStream.readChunk(buf: ByteArray): Int {
    var n = 0
    while (n < buf.size) {
        val r = read(buf, n, buf.size - n)
        if (r < 0) break
        n += r
    }
    return n
}

/**
 * A folder chosen with the system picker: on the phone, an SD card, or any app that offers
 * folders to the picker (a sync app can then copy it to a computer or cloud drive).
 */
class FolderTarget(context: Context, private val tree: Uri) : ExportTarget {
    private val resolver: ContentResolver = context.contentResolver
    override val id: String = "folder:" + tree.toString()

    private val root: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    private val dirs = mutableMapOf("" to root)
    private val listings = mutableMapOf<Uri, MutableMap<String, Uri>>()

    private fun children(dir: Uri): MutableMap<String, Uri> = listings.getOrPut(dir) {
        val out = mutableMapOf<String, Uri>()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
        resolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                out[c.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        out
    }

    private fun dir(path: String): Uri {
        dirs[path]?.let { return it }
        val parentPath = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val parent = dir(parentPath)
        val kids = children(parent)
        val made = kids[name] ?: DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Couldn't create the folder $path")
        kids[name] = made
        dirs[path] = made
        return made
    }

    override suspend fun write(path: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val parent = dir(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        val kids = children(parent)
        // Octet-stream keeps the file name exactly as given (no extension added by the provider).
        val doc = kids[name] ?: DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name)
            ?.also { kids[name] = it }
            ?: throw IOException("Couldn't create $path")
        val os = runCatching { resolver.openOutputStream(doc, "wt") }.getOrNull() ?: resolver.openOutputStream(doc, "w")
        (os ?: throw IOException("Couldn't write $path")).use { it.write(bytes) }
    }

    override suspend fun upload(path: String, input: InputStream, onProgress: suspend (Long) -> Unit): Long = withContext(Dispatchers.IO) {
        val parent = dir(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        val kids = children(parent)
        val doc = kids[name] ?: DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name)
            ?.also { kids[name] = it }
            ?: throw IOException("Couldn't create $path")
        val os = runCatching { resolver.openOutputStream(doc, "wt") }.getOrNull() ?: resolver.openOutputStream(doc, "w")
        var sent = 0L
        (os ?: throw IOException("Couldn't write $path")).use { out ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                sent += n
                if (sent % (8L * 1024 * 1024) < n) onProgress(sent)
            }
        }
        sent
    }

    /** Looks without making the folder. */
    private fun existing(path: String): Uri? = path.split('/').filter { it.isNotEmpty() }.fold(root as Uri?) { at, name -> at?.let { children(it)[name] } }

    override suspend fun list(folder: String): List<String> = withContext(Dispatchers.IO) {
        existing(folder)?.let { children(it).keys.map { name -> "${folder.trimEnd('/')}/$name" } }.orEmpty()
    }

    override suspend fun readText(path: String): String? = withContext(Dispatchers.IO) {
        existing(path)?.let { doc -> resolver.openInputStream(doc)?.use { it.readBytes().toString(Charsets.UTF_8) } }
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val parentPath = path.substringBeforeLast('/', "")
        val parent = runCatching { dir(parentPath) }.getOrNull() ?: return@withContext
        val name = path.substringAfterLast('/')
        val kids = children(parent)
        val doc = kids[name] ?: return@withContext
        runCatching { DocumentsContract.deleteDocument(resolver, doc) }
        kids.remove(name)
        Unit
    }
}

/** The app folder of the user's own Dropbox app, through the HTTP API. */
class DropboxTarget(private val appKey: String, private val refreshToken: String) : ExportTarget {
    override val id: String = "dropbox:$appKey"
    private var accessToken: String? = null

    private suspend fun token(force: Boolean = false): String {
        if (!force) accessToken?.let { return it }
        val t = requestToken(DropboxAuth.refreshForm(appKey, refreshToken))["access_token"]
            ?: throw IOException("Dropbox didn't return an access token")
        accessToken = t
        return t
    }

    override suspend fun write(path: String, bytes: ByteArray) {
        call { tok ->
            Request.Builder().url(DropboxAuth.UPLOAD)
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.uploadArg("/$path"))
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
        }
    }

    /** Sends the file in 8 MB pieces through an upload session, so any size works. */
    override suspend fun upload(path: String, input: InputStream, onProgress: suspend (Long) -> Unit): Long = withContext(Dispatchers.IO) {
        val buf = ByteArray(CHUNK)
        var n = input.readChunk(buf)
        val first = buf.copyOf(n)
        val started = call(client = Http.downloadClient) { tok ->
            Request.Builder().url(DropboxAuth.SESSION_START)
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.sessionStartArg())
                .post(first.toRequestBody(OCTETS))
                .build()
        }
        val session = (Json.parseToJsonElement(started).jsonObject["session_id"] as? JsonPrimitive)?.content
            ?: throw IOException("Dropbox didn't start the upload")
        var offset = n.toLong()
        onProgress(offset)
        while (true) {
            coroutineContext.ensureActive()
            n = input.readChunk(buf)
            if (n <= 0) break
            val piece = buf.copyOf(n)
            val at = offset
            call(client = Http.downloadClient) { tok ->
                Request.Builder().url(DropboxAuth.SESSION_APPEND)
                    .header("Authorization", "Bearer $tok")
                    .header("Dropbox-API-Arg", DropboxAuth.sessionAppendArg(session, at))
                    .post(piece.toRequestBody(OCTETS))
                    .build()
            }
            offset += n
            onProgress(offset)
        }
        val total = offset
        call(client = Http.downloadClient) { tok ->
            Request.Builder().url(DropboxAuth.SESSION_FINISH)
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.sessionFinishArg(session, total, "/$path"))
                .post(ByteArray(0).toRequestBody(OCTETS))
                .build()
        }
        total
    }

    override suspend fun readText(path: String): String? {
        var missing = false
        val text = call(okCodes = setOf(409), onCode = { missing = it == 409 }) { tok ->
            Request.Builder().url(DOWNLOAD)
                .header("Authorization", "Bearer $tok")
                .header("Dropbox-API-Arg", DropboxAuth.asciiJson("{\"path\":${DropboxAuth.jsonString("/$path")}}"))
                .post(ByteArray(0).toRequestBody(OCTETS))
                .build()
        }
        return if (missing) null else text
    }

    /** Names the file's current version, without fetching it; null when it isn't there. */
    suspend fun version(path: String): String? {
        var missing = false
        val text = call(okCodes = setOf(409), onCode = { missing = it == 409 }) { tok ->
            Request.Builder().url(METADATA)
                .header("Authorization", "Bearer $tok")
                .post("{\"path\":${DropboxAuth.jsonString("/$path")}}".toRequestBody(JSON))
                .build()
        }
        return if (missing) null else (Json.parseToJsonElement(text).jsonObject["rev"] as? JsonPrimitive)?.content
    }

    /** Fetches a bigger file into [to]; false when it isn't there. */
    suspend fun download(path: String, to: File): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(DOWNLOAD)
            .header("Authorization", "Bearer ${token()}")
            .header("Dropbox-API-Arg", DropboxAuth.asciiJson("{\"path\":${DropboxAuth.jsonString("/$path")}}"))
            .post(ByteArray(0).toRequestBody(OCTETS))
            .build()
        Http.downloadClient.newCall(req).execute().use { resp ->
            if (resp.code == 409) return@withContext false
            if (!resp.isSuccessful) throw IOException("Dropbox: HTTP ${resp.code}")
            to.outputStream().use { out -> resp.body.byteStream().use { it.copyTo(out) } }
            true
        }
    }

    override suspend fun list(folder: String): List<String> {
        val out = ArrayList<String>()
        var missing = false
        var body = call(okCodes = setOf(409), onCode = { missing = it == 409 }) { tok ->
            Request.Builder().url(LIST)
                .header("Authorization", "Bearer $tok")
                .post("{\"path\":${DropboxAuth.jsonString("/" + folder.trimEnd('/'))},\"recursive\":false,\"limit\":2000}".toRequestBody(JSON))
                .build()
        }
        if (missing) return out
        while (true) {
            val o = Json.parseToJsonElement(body).jsonObject
            (o["entries"] as? JsonArray)?.forEach { e ->
                val entry = e as? JsonObject ?: return@forEach
                if ((entry[".tag"] as? JsonPrimitive)?.content == "file") {
                    (entry["path_display"] as? JsonPrimitive)?.content?.let { out += it.removePrefix("/") }
                }
            }
            if ((o["has_more"] as? JsonPrimitive)?.content != "true") break
            val cursor = (o["cursor"] as? JsonPrimitive)?.content ?: break
            body = call { tok ->
                Request.Builder().url(LIST_CONTINUE)
                    .header("Authorization", "Bearer $tok")
                    .post("{\"cursor\":${DropboxAuth.jsonString(cursor)}}".toRequestBody(JSON))
                    .build()
            }
        }
        return out
    }

    override suspend fun delete(path: String) {
        call(okCodes = setOf(409)) { tok ->
            Request.Builder().url(DropboxAuth.DELETE)
                .header("Authorization", "Bearer $tok")
                .post(DropboxAuth.deleteBody("/$path").toRequestBody("application/json".toMediaType()))
                .build()
        }
    }

    /** Runs a request, refreshing the token once on 401 and waiting once when rate limited. */
    private suspend fun call(
        okCodes: Set<Int> = emptySet(),
        client: OkHttpClient = Http.client,
        onCode: (Int) -> Unit = {},
        build: (String) -> Request,
    ): String = withContext(Dispatchers.IO) {
        var refreshed = false
        var waited = false
        var result: String? = null
        while (result == null) {
            val resp = client.newCall(build(token())).execute()
            resp.use {
                when {
                    it.isSuccessful || it.code in okCodes -> { onCode(it.code); result = it.body.string() }
                    it.code == 401 && !refreshed -> { refreshed = true; token(force = true) }
                    it.code == 429 && !waited -> {
                        waited = true
                        delay((it.header("Retry-After")?.toLongOrNull() ?: 5).coerceIn(1, 60) * 1000)
                    }
                    else -> throw IOException("Dropbox: HTTP ${it.code} ${it.body.string().take(200)}")
                }
            }
        }
        result!!
    }

    companion object {
        private const val CHUNK = 8 * 1024 * 1024
        private val OCTETS = "application/octet-stream".toMediaType()
        private val JSON = "application/json".toMediaType()
        private const val DOWNLOAD = "https://content.dropboxapi.com/2/files/download"
        private const val METADATA = "https://api.dropboxapi.com/2/files/get_metadata"
        private const val LIST = "https://api.dropboxapi.com/2/files/list_folder"
        private const val LIST_CONTINUE = "https://api.dropboxapi.com/2/files/list_folder/continue"

        /** Swaps the code the user pasted for a long-lived refresh token. */
        suspend fun exchange(appKey: String, code: String, verifier: String): String =
            requestToken(DropboxAuth.exchangeForm(appKey, code, verifier))["refresh_token"]
                ?: throw IOException("Dropbox didn't return a refresh token")

        private suspend fun requestToken(form: Map<String, String>): Map<String, String> = withContext(Dispatchers.IO) {
            val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            Http.client.newCall(Request.Builder().url(DropboxAuth.TOKEN).post(body).build()).execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) throw IOException("Dropbox sign-in failed (HTTP ${resp.code}): ${text.take(200)}")
                Json.parseToJsonElement(text).jsonObject.entries
                    .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }.toMap()
            }
        }
    }
}
