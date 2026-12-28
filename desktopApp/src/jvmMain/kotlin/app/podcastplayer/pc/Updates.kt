package app.podcastplayer.pc

import app.podcastplayer.core.sync.SyncFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipFile

/** A published version of the app. [what] is what's new in it, in one line. */
@Serializable
data class Release(val version: String, val what: String, val publishedAt: String, val files: List<ReleaseFile>) {
    /**
     * The file to fetch. Whisper and ffmpeg are nearly all of the app's size and seldom change, so
     * each version also comes without them, named after the [tools] it goes with.
     */
    fun fileFor(tools: String?): ReleaseFile? =
        (if (tools.isNullOrEmpty()) null else files.firstOrNull { it.name.endsWith("-tools-$tools.zip") }) ?: files.firstOrNull { it.whole }
}

@Serializable
data class ReleaseFile(val name: String, val url: String, val size: Long, val sha256: String) {
    val whole: Boolean get() = name.endsWith("-windows.zip")
}

/** Where versions come from: the project's releases on GitHub, or a stand-in on this PC for testing. */
class ReleaseSource(test: String? = System.getenv("PODCASTPLAYER_UPDATE_TEST")) {
    private val standIn = test?.takeIf { Regex("""http://127\.0\.0\.1:\d{1,5}""").matches(it) }
    val testing: Boolean get() = standIn != null
    val list = (standIn ?: "https://api.github.com") + "/repos/$REPO/releases?per_page=50"
    private val files = (standIn ?: "https://github.com") + "/$REPO/releases/download/"

    /** GitHub writes the owner's name as it was typed at sign-up. */
    fun ours(url: String): Boolean = url.startsWith(files, ignoreCase = true) && ".." !in url

    companion object {
        const val REPO = "Nichevo/PodcastPlayer"
        const val PAGE = "https://github.com/$REPO/releases"
    }
}

object Updates {
    /** 1.10.0 is newer than 1.9.0. Null if it isn't three numbers. */
    fun parts(version: String): List<Int>? = Regex("""(\d{1,6})\.(\d{1,6})\.(\d{1,6})""").matchEntire(version)?.groupValues?.drop(1)?.map { it.toInt() }

    fun newer(a: String, b: String): Boolean {
        val x = parts(a) ?: return false
        val y = parts(b) ?: return false
        return x.zip(y).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: false
    }

    /** GitHub's list, newest first, without the ones that can't be installed. */
    fun read(json: String, source: ReleaseSource): List<Release> =
        (SyncFiles.json.parseToJsonElement(json) as? JsonArray ?: throw IOException("GitHub's answer wasn't a list")).mapNotNull { e ->
            val r = e as? JsonObject ?: return@mapNotNull null
            fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
            fun yes(name: String) = (r[name] as? JsonPrimitive)?.booleanOrNull == true
            val version = r.text("tag_name").removePrefix("v")
            if (yes("draft") || yes("prerelease") || parts(version) == null) return@mapNotNull null
            val files = (r["assets"] as? JsonArray).orEmpty().mapNotNull { a ->
                val f = a as? JsonObject ?: return@mapNotNull null
                val sha = f.text("digest").removePrefix("sha256:").lowercase()
                val size = (f["size"] as? JsonPrimitive)?.longOrNull ?: 0
                if (!Regex("[0-9a-f]{64}").matches(sha) || size <= 0 || !source.ours(f.text("browser_download_url"))) null
                else ReleaseFile(f.text("name"), f.text("browser_download_url"), size, sha)
            }
            if (files.none { it.whole }) null
            else Release(version, r.text("body").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "Small fixes", r.text("published_at"), files)
        }.sortedWith { a, b -> if (newer(a.version, b.version)) -1 else if (newer(b.version, a.version)) 1 else 0 }

    private val http by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build() }

    private fun get(url: String, from: Long = 0): HttpRequest = HttpRequest.newBuilder(URI(url)).header("User-Agent", "PodcastPlayer")
        .timeout(Duration.ofSeconds(60)).apply { if (from > 0) header("Range", "bytes=$from-") }.GET().build()

    fun list(source: ReleaseSource): List<Release> {
        val r = http.send(
            HttpRequest.newBuilder(URI(source.list)).header("User-Agent", "PodcastPlayer").header("Accept", "application/vnd.github+json").timeout(Duration.ofSeconds(30)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        val text = Stalls.guard(r.body()).use { it.readNBytes(8 * 1024 * 1024).toString(Charsets.UTF_8) }
        if (r.statusCode() != 200) throw IOException("GitHub answered ${r.statusCode()}")
        return read(text, source)
    }

    /**
     * Fetches [file] to [dest], and keeps it only if it's exactly what was published. A connection
     * that's cut off is taken up again where it stopped.
     */
    fun download(file: ReleaseFile, dest: File, retryMs: Long = 3_000, progress: (Long) -> Unit = {}) {
        val part = File(dest.parentFile, dest.name + ".part")
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var failures = 0
        try {
            part.outputStream().use { out ->
                while (done < file.size) {
                    val before = done
                    try {
                        val r = http.send(get(file.url, done), HttpResponse.BodyHandlers.ofInputStream())
                        Stalls.guard(r.body()).use { input ->
                            if (r.statusCode() != (if (done > 0) 206 else 200)) throw IOException("The download answered ${r.statusCode()}")
                            val buf = ByteArray(256 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                sha.update(buf, 0, n)
                                done += n
                                if (done > file.size) throw Refused("The file is bigger than the one that was published")
                                progress(done)
                            }
                        }
                        if (done < file.size) throw IOException("The connection was cut off")
                    } catch (e: Refused) {
                        throw e
                    } catch (e: IOException) {
                        failures = if (done > before) 1 else failures + 1
                        if (failures >= 5) throw e
                        Thread.sleep(retryMs * failures)
                    }
                }
            }
            val got = sha.digest().joinToString("") { "%02x".format(it) }
            if (got != file.sha256) throw Refused("The file that came isn't the one that was published, so it was thrown away")
            dest.delete()
            if (!part.renameTo(dest)) throw IOException("Couldn't keep the download")
        } finally {
            part.delete()
        }
    }

    class Refused(message: String) : IOException(message)

    /** Unpacks the one folder in [zip] as [dest]. */
    fun unpack(zip: File, dest: File) {
        ZipFile(zip).use { z ->
            // Windows PowerShell writes zips with backslashes.
            val entries = z.entries().toList().map { it to it.name.replace('\\', '/') }
            val need = entries.sumOf { it.first.size.coerceAtLeast(0) } + 200_000_000
            dest.parentFile.usableSpace.let { if (it < need) throw IOException("There isn't enough room on the drive: it takes ${need / 1_000_000} MB, and ${it / 1_000_000} MB is free") }
            if (!dest.mkdirs()) throw IOException("Couldn't make the folder $dest")
            File(dest, MARK).writeText("")
            val root = dest.canonicalFile.toPath()
            for ((e, name) in entries) {
                val inside = name.substringAfter('/', "")
                if (inside.isEmpty()) continue
                val to = File(dest, inside).canonicalFile
                if (!to.toPath().startsWith(root)) throw Refused("The download has a file that belongs elsewhere")
                if (e.isDirectory || name.endsWith("/")) { to.mkdirs(); continue }
                to.parentFile.mkdirs()
                z.getInputStream(e).use { i -> to.outputStream().use { i.copyTo(it) } }
            }
        }
    }

    /** In a folder that an update made, and that the next one may delete. */
    const val MARK = ".podcastplayer-update"
}
