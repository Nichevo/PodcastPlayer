package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookBuilder
import app.podcastplayer.core.books.BookChapter
import app.podcastplayer.core.books.ProbedFile
import app.podcastplayer.pc.Ffmpeg
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Reads audiobook files with the ffprobe and ffmpeg that come with the app. Never changes them. */
object BookScan {
    class Found(val audio: List<File>, val locked: Int, /** Folders that couldn't be looked in now: a drive that dropped out halfway. */ val unread: List<File> = emptyList())

    /** The audio files in [folder] and the folders in it, leaving out the folders in [skip]. */
    fun files(folder: File, skip: Set<String> = emptySet(), kinds: Set<String> = BookBuilder.AUDIO, lockedKinds: Set<String> = BookBuilder.LOCKED): Found {
        var locked = 0
        val unread = ArrayList<File>()
        val audio = folder.walkTopDown()
            .onFail { f, _ -> unread += f }
            .onEnter { !it.name.startsWith(".") && !it.name.startsWith("$") && (it == folder || it.path !in skip) }
            .filter { it.isFile && !it.name.startsWith(".") }
            .filter { f ->
                val ext = f.extension.lowercase()
                if (ext in lockedKinds) locked++
                ext in kinds
            }.toList()
        if (gone(folder)) unread += folder
        return Found(audio, locked, unread)
    }

    /** It isn't there now, or nothing at all is in it: that's how a drive that isn't connected can look too. */
    fun gone(folder: File): Boolean = !folder.isDirectory || folder.list().isNullOrEmpty()

    /** What was [known] of a folder's files, where it couldn't be looked now: that's no reason to forget them. */
    fun <T> keep(known: Collection<T>, unread: List<File>, seen: Set<String>, file: (T) -> File): List<T> =
        if (unread.isEmpty()) emptyList() else known.filter { k -> file(k).let { f -> f.path !in seen && unread.any { f.startsWith(it) } } }

    /** What [file] says about itself, or null if it can't be read. [path] is its place below the chosen folder. */
    fun probe(file: File, path: String): ProbedFile? {
        val out = File.createTempFile("probe", ".json")
        try {
            val p = ProcessBuilder(Ffmpeg.tool("ffprobe"), "-v", "error", "-show_format", "-show_chapters", "-show_streams", "-of", "json", file.absolutePath)
                .redirectOutput(out).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            // A folder on a sleeping network drive mustn't hold up the rest for good.
            if (!p.waitFor(90, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
            if (p.exitValue() != 0) return null
            return read(out.readText(), path, file.length(), file.lastModified())
        } finally {
            out.delete()
        }
    }

    internal fun read(json: String, path: String, bytes: Long, modifiedAt: Long): ProbedFile? {
        val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
        fun JsonObject.tags() = (get("tags") as? JsonObject).orEmpty()
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k.lowercase() to it } }.toMap()
        fun ms(s: String?) = s?.toDoubleOrNull()?.let { (it * 1000).toLong() }
        val format = root["format"] as? JsonObject ?: return null
        val audio = (root["streams"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().firstOrNull { it.text("codec_type") == "audio" } ?: return null
        val duration = ms(format.text("duration")) ?: ms(audio.text("duration")) ?: return null
        val chapters = (root["chapters"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapIndexedNotNull { i, c ->
            ms(c.text("start_time"))?.let { BookChapter(c.tags()["title"]?.trim()?.ifBlank { null } ?: "Chapter ${i + 1}", it) }
        }
        // Ogg and Opus keep their tags with the sound.
        return ProbedFile(path, bytes, modifiedAt, duration, audio.tags().filterKeys { it != "language" } + format.tags(), chapters)
    }

    private val PICTURES = setOf("jpg", "jpeg", "png", "webp")

    /** The pictures in a folder. */
    fun pictures(folder: File): List<File> = folder.listFiles().orEmpty().filter { it.extension.lowercase() in PICTURES }

    /** Makes [big] (600 px) and [small] (240 px) from the picture in the book's file, or the one beside it. */
    fun cover(audio: File, big: File, small: File, lookBeside: Boolean = true): Boolean {
        val beside = if (!lookBeside) null else audio.parentFile?.let(::pictures).orEmpty()
            .minByOrNull { f -> listOf("cover", "folder", "front").indexOf(f.nameWithoutExtension.lowercase()).let { if (it < 0) 9 else it } }
        return listOfNotNull(audio, beside).any { from ->
            val a = File(big.path + ".part")
            val b = File(small.path + ".part")
            fun size(px: Int) = "scale=$px:$px:force_original_aspect_ratio=decrease"
            val p = ProcessBuilder(
                Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "error", "-y", "-i", from.absolutePath,
                "-map", "0:v:0", "-frames:v", "1", "-vf", size(600), "-q:v", "4", "-f", "mjpeg", a.absolutePath,
                "-map", "0:v:0", "-frames:v", "1", "-vf", size(240), "-q:v", "5", "-f", "mjpeg", b.absolutePath,
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val done = p.waitFor(60, TimeUnit.SECONDS)
            if (!done) p.destroyForcibly()
            val ok = done && p.exitValue() == 0 && a.length() > 0 && b.length() > 0
            if (ok) { big.delete(); small.delete() }
            (ok && a.renameTo(big) && b.renameTo(small)).also { a.delete(); b.delete() }
        }
    }
}
