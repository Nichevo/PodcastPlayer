package app.podcastplayer.pc.player

import app.podcastplayer.pc.AppFiles
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * The tools for saving YouTube videos, fetched on first use into `video-tools`: yt-dlp, and Deno,
 * the JavaScript runtime yt-dlp needs for YouTube. yt-dlp updates itself once a week, because
 * YouTube changes often.
 */
object VideoTools {
    private val dir: File get() = File(AppFiles.dir, "video-tools").apply { mkdirs() }
    val ytDlp: File get() = File(dir, AppFiles.exe("yt-dlp"))
    val deno: File get() = File(dir, AppFiles.exe("deno"))
    private val updated: File get() = File(dir, "updated-at")

    private const val YT_DLP_WIN = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe"
    private const val YT_DLP_OTHER = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
    private const val DENO_WIN = "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-pc-windows-msvc.zip"
    private const val DENO_LINUX = "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-unknown-linux-gnu.zip"
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    /** Makes sure both tools are there (and yt-dlp is fresh); throws when they can't be fetched. */
    @Synchronized
    fun ensure() {
        if (!ytDlp.exists()) {
            Net.download(if (AppFiles.isWindows) YT_DLP_WIN else YT_DLP_OTHER, ytDlp)
            ytDlp.setExecutable(true)
            updated.writeText(System.currentTimeMillis().toString())
        }
        if (!deno.exists()) {
            val zip = File(dir, "deno.zip")
            Net.download(if (AppFiles.isWindows) DENO_WIN else DENO_LINUX, zip)
            ZipInputStream(zip.inputStream()).use { z ->
                while (true) {
                    val en = z.nextEntry ?: break
                    if (en.name.substringAfterLast('/') == deno.name) deno.outputStream().use { z.copyTo(it) }
                }
            }
            zip.delete()
            if (!deno.exists()) throw IOException("Deno wasn't in its download")
            deno.setExecutable(true)
        }
        val last = updated.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() ?: 0
        if (System.currentTimeMillis() - last > WEEK_MS) {
            runCatching { run(listOf(ytDlp.absolutePath, "-U"), 120) }
            updated.writeText(System.currentTimeMillis().toString())
        }
    }

    /** The arguments every yt-dlp call needs: Deno for YouTube's scripts, the bundled ffmpeg for merging. */
    fun baseArgs(): List<String> = listOf(
        ytDlp.absolutePath, "--no-playlist", "--no-warnings", "--newline",
        "--js-runtimes", "deno:${deno.absolutePath}",
        "--ffmpeg-location", AppFiles.tools.absolutePath,
    )

    fun run(cmd: List<String>, timeoutSec: Long): String {
        val p = start(cmd)
        // Read on a thread of its own: reading here waited for yt-dlp to finish, so the time limit
        // never applied and a stuck yt-dlp held up video saving for good.
        val buf = StringBuilder()
        val reader = Thread({ runCatching { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { synchronized(buf) { buf.append(it).append('\n') } } } }, "yt-dlp-output")
            .apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly(); throw IOException("yt-dlp took too long") }
        reader.join(5_000)
        val out = synchronized(buf) { buf.toString() }
        if (p.exitValue() != 0) throw YtDlpError(out.lines().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim() ?: "yt-dlp failed")
        return out
    }

    /**
     * Starts yt-dlp with its output in UTF-8. On Windows it otherwise writes in the console's
     * code page, and a ’ in its messages came out as a garbled character.
     */
    fun start(cmd: List<String>): Process = ProcessBuilder(cmd).redirectErrorStream(true).apply {
        environment()["PYTHONIOENCODING"] = "utf-8"
        environment()["PYTHONUTF8"] = "1"
    }.start()

    /** A yt-dlp failure: [raw] is its own message; the exception's message is a short one for people. */
    class YtDlpError(val raw: String) : IOException(friendly(raw)) {
        /** YouTube wants a signed-in viewer ("Sign in to confirm you're not a bot"). */
        val needsSignIn: Boolean get() = isBotCheck(raw)
    }

    private fun isBotCheck(raw: String): Boolean =
        raw.contains("not a bot", ignoreCase = true) || raw.contains("Sign in to confirm", ignoreCase = true)

    /** yt-dlp's message without its "[youtube] id:" prefix and its advice about command-line options. */
    fun friendly(raw: String): String {
        if (isBotCheck(raw)) return "YouTube asked to confirm you're not a bot"
        return raw.replace(Regex("""^\[[^\]]+]\s*[\w-]+:\s*"""), "")
            .substringBefore(" Use --")
            .replace(Regex("""\s+See\s+https?://.*$"""), "")
            .trim()
            .ifBlank { "yt-dlp failed" }
    }
}
