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
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) { p.destroyForcibly(); throw IOException("yt-dlp took too long") }
        if (p.exitValue() != 0) throw IOException(out.lines().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim() ?: "yt-dlp failed")
        return out
    }
}
