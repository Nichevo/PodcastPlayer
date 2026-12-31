package app.podcastplayer.pc

import app.podcastplayer.core.pc.PcFiles
import kotlinx.serialization.Serializable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where the helper keeps its files: `%LOCALAPPDATA%\PodcastPlayer` on Windows (the folder
 * Forge writes its pause file to), `~/.podcastplayer` elsewhere.
 */
object AppFiles {
    val dir: File by lazy {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        (if (local != null) File(local, "PodcastPlayer") else File(System.getProperty("user.home"), ".podcastplayer")).apply { mkdirs() }
    }

    val models: File get() = File(dir, "models").apply { mkdirs() }
    val work: File get() = File(dir, "work").apply { mkdirs() }
    val partial: File get() = File(dir, "partial").apply { mkdirs() }
    /** Copies of what the helper sent the phone, for the player's transcript pane. */
    val results: File get() = File(dir, "results").apply { mkdirs() }
    /** The phone's transcripts of Up Next episodes (sync/transcripts). */
    val phoneTranscripts: File get() = File(dir, "phone-transcripts").apply { mkdirs() }
    val art: File get() = File(dir, "art").apply { mkdirs() }
    /** Offline copies of the top of Up Next, named by episode key. */
    val offline: File get() = File(dir, "offline").apply { mkdirs() }
    /** Publisher transcripts fetched from feeds, for the player's transcript pane. */
    val feedTranscripts: File get() = File(dir, "feed-transcripts").apply { mkdirs() }
    /** Audiobook covers: <id>.jpg, and <id>-s.jpg for lists and the phone. */
    val bookCovers: File get() = File(dir, "book-covers").apply { mkdirs() }
    /** Pictures of albums, named like the book covers. */
    val musicCovers: File get() = File(dir, "music-covers").apply { mkdirs() }
    /** The words of songs, one file for each. */
    val musicLyrics: File get() = File(dir, "music-lyrics").apply { mkdirs() }
    /** Songs on their way to the phone, as smaller copies. */
    val musicPhone: File get() = File(dir, "music-phone").apply { mkdirs() }
    /** Songs taken apart into vocals, drums, bass and the rest; and those on their way to the phone. */
    val musicParts: File get() = File(dir, "music-parts").apply { mkdirs() }
    val musicPartsPhone: File get() = File(dir, "music-parts-phone").apply { mkdirs() }
    val configFile: File get() = File(dir, "config.json")
    val doneFile: File get() = File(dir, "done.json")
    val logFile: File get() = File(dir, "helper.log")

    /**
     * The folder with whisper-server.exe, ffmpeg.exe and the CUDA libraries. The installer puts it
     * next to the app; PODCASTPLAYER_TOOLS points somewhere else for testing.
     */
    val tools: File by lazy {
        System.getenv("PODCASTPLAYER_TOOLS")?.let(::File)?.takeIf { it.isDirectory }
            ?: listOfNotNull(
                System.getProperty("compose.application.resources.dir")?.let(::File),
                File(System.getProperty("java.home")).parentFile?.let { File(it, "tools") },
                File(System.getProperty("java.home")).parentFile?.parentFile?.let { File(it, "tools") },
                File("tools"),
            ).firstOrNull { File(it, exe("whisper-server")).exists() }
            ?: File(System.getProperty("java.home")).parentFile.resolve("tools")
    }

    fun exe(name: String): String = if (isWindows) "$name.exe" else name

    val isWindows: Boolean get() = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /**
     * Reads one of the app's own files. One that can't be read any more (the PC lost its power while it was written)
     * is kept under another name, so nothing is written over it, and the copy from before the last update is taken.
     */
    fun <T> read(file: File, parse: (String) -> T): T? {
        if (!file.exists()) return null
        repeat(3) { i ->
            // Another program can be holding it for a moment.
            val text = try { file.readText() } catch (_: java.io.IOException) { Thread.sleep(150L * (i + 1)); return@repeat }
            runCatching { parse(text) }.onSuccess { return it }
            file.renameTo(File(file.path + ".broken-" + System.currentTimeMillis()))
            return File(file.parentFile, "update-backups").listFiles().orEmpty().filter { it.isDirectory }.sortedByDescending { it.lastModified() }
                .firstNotNullOfOrNull { old -> runCatching { parse(File(old, file.name).readText()) }.getOrNull() }
        }
        return null
    }

    /** Writes through a temp file and a rename, so a reader never sees half a file. */
    fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun writeAtomicBytes(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    val appVersion: String by lazy { AppFiles::class.java.`package`?.implementationVersion ?: "dev" }
}

@Serializable
data class HelperConfig(
    val dropboxAppKey: String = "",
    val dropboxRefreshToken: String = "",
    /** PKCE verifier between opening the Dropbox page and pasting the code. */
    val dropboxVerifier: String = "",
    val model: String = PcModels.default.id,
    /** The helper's own pause switch (separate from Forge's). */
    val paused: Boolean = false,
    /** After transcribing, have a local Ollama model check ads and write chapters and a summary. */
    val llmEnabled: Boolean = true,
    /** The Ollama model to use; null picks the best one installed. */
    val llmModel: String? = null,
    val ollamaUrl: String = Ollama.DEFAULT_URL,
    /** The window's close button hides the app to the tray instead of minimising it to the taskbar. */
    val closeToTray: Boolean = false,
) {
    val dropboxConnected: Boolean get() = dropboxAppKey.isNotBlank() && dropboxRefreshToken.isNotBlank()

    companion object {
        fun load(): HelperConfig = AppFiles.read(AppFiles.configFile) { PcFiles.json.decodeFromString(serializer(), it) } ?: HelperConfig()

        fun save(c: HelperConfig) = AppFiles.writeAtomic(AppFiles.configFile, PcFiles.json.encodeToString(serializer(), c))
    }
}

/** Whisper models worth running on a desktop graphics card. */
data class PcModel(val id: String, val label: String, val fileName: String, val approxMb: Int, val englishOnly: Boolean) {
    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"
}

object PcModels {
    val all = listOf(
        PcModel("large-v3-turbo", "Large v3 Turbo (best, any language)", "ggml-large-v3-turbo.bin", 1620, false),
        PcModel("medium.en", "Medium (English)", "ggml-medium.en.bin", 1530, true),
        PcModel("small.en", "Small (English, fastest)", "ggml-small.en.bin", 488, true),
    )
    val default = all[0]
    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: default
    fun file(m: PcModel) = File(AppFiles.models, m.fileName)
}
