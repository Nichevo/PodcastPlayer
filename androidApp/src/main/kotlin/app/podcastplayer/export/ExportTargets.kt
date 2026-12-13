package app.podcastplayer.export

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.podcastplayer.core.export.DropboxAuth
import app.podcastplayer.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Where the export goes. Paths are relative, with "/" between folders. */
interface ExportTarget {
    /** A stable id, so each target remembers what it already has. */
    val id: String
    suspend fun write(path: String, bytes: ByteArray)
    suspend fun delete(path: String)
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

    override suspend fun delete(path: String) {
        call(okCodes = setOf(409)) { tok ->
            Request.Builder().url(DropboxAuth.DELETE)
                .header("Authorization", "Bearer $tok")
                .post(DropboxAuth.deleteBody("/$path").toRequestBody("application/json".toMediaType()))
                .build()
        }
    }

    /** Runs a request, refreshing the token once on 401 and waiting once when rate limited. */
    private suspend fun call(okCodes: Set<Int> = emptySet(), build: (String) -> Request) = withContext(Dispatchers.IO) {
        var refreshed = false
        var waited = false
        while (true) {
            val resp = Http.client.newCall(build(token())).execute()
            resp.use {
                when {
                    it.isSuccessful || it.code in okCodes -> return@withContext
                    it.code == 401 && !refreshed -> { refreshed = true; token(force = true) }
                    it.code == 429 && !waited -> {
                        waited = true
                        delay((it.header("Retry-After")?.toLongOrNull() ?: 5).coerceIn(1, 60) * 1000)
                    }
                    else -> throw IOException("Dropbox: HTTP ${it.code} ${it.body.string().take(200)}")
                }
            }
        }
    }

    companion object {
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
