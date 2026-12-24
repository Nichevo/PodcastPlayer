package app.podcastplayer.pc

import app.podcastplayer.core.pc.PcSegment
import app.podcastplayer.core.pc.WhisperOutput
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * whisper.cpp's server on the graphics card (CUDA build), kept running between pieces so the
 * model loads once. Stopping the process is how a pause frees the GPU and its memory at once.
 */
class WhisperServer(val modelFile: File) {
    @Volatile private var process: Process? = null
    private var port = 0
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    val running: Boolean get() = process?.isAlive == true

    private val log = File(AppFiles.dir, "whisper-server.log")

    /** Starts the server and waits for its model to load. Null if it was stopped meanwhile (a pause). */
    @Synchronized
    private fun started(): Process? {
        process?.takeIf { it.isAlive }?.let { return it }
        val exe = File(AppFiles.tools, AppFiles.exe("whisper-server"))
        if (!exe.exists()) throw IOException("whisper-server isn't installed (looked in ${AppFiles.tools})")
        port = ServerSocket(0).use { it.localPort }
        val p = ProcessBuilder(
            exe.absolutePath, "-m", modelFile.absolutePath,
            "--host", "127.0.0.1", "--port", port.toString(),
            "-t", Runtime.getRuntime().availableProcessors().coerceIn(2, 8).toString(),
        ).directory(AppFiles.tools).redirectErrorStream(true).redirectOutput(log).start()
        process = p
        // Loading a 1.6 GB model takes a few seconds.
        val deadline = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) return if (process === p) throw crashed() else null
            try {
                client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/")).timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.discarding())
                return p
            } catch (_: ConnectException) {
                Thread.sleep(500)
            } catch (_: IOException) {
                Thread.sleep(500)
            }
        }
        stop()
        throw IOException("whisper-server didn't start")
    }

    /** Transcribes a 16 kHz mono WAV file; times are moved by [offsetMs]. Null if stopped part-way. */
    fun transcribe(wav: File, offsetMs: Long, language: String?): List<PcSegment>? {
        val p = started() ?: return null
        val boundary = "----pp" + UUID.randomUUID().toString().replace("-", "")
        fun field(name: String, value: String) = "--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray()
        val parts = listOf(
            field("response_format", "verbose_json"),
            field("temperature", "0.0"),
            field("language", language ?: "auto"),
            "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray(),
            wav.readBytes(),
            "\r\n--$boundary--\r\n".toByteArray(),
        )
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/inference"))
            .header("Content-Type", "multipart/form-data; boundary=$boundary")
            .timeout(Duration.ofMinutes(30))
            .POST(HttpRequest.BodyPublishers.ofByteArrays(parts))
            .build()
        val resp = try {
            client.send(req, HttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            if (process !== p) return null
            if (p.waitFor(2, TimeUnit.SECONDS)) throw crashed()
            stop() // It doesn't answer: the next piece gets a fresh one.
            throw e
        }
        if (resp.statusCode() !in 200..299) throw IOException("whisper-server: HTTP ${resp.statusCode()} ${resp.body().take(200)}")
        return WhisperOutput.parse(resp.body(), offsetMs)
    }

    private fun crashed() = WhisperCrashed("whisper-server stopped by itself: " + runCatching { log.readLines().takeLast(3).joinToString(" ") }.getOrDefault(""))

    /**
     * Stops the server: running work ends at once and the model leaves graphics memory. Doesn't wait
     * its turn behind a model that's still loading: that held up a pause (and froze the window).
     */
    fun stop() {
        val p = process ?: return
        process = null
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
        p.waitFor(10, TimeUnit.SECONDS)
    }
}

/** The Whisper server went down by itself, usually because another program has the graphics memory. */
class WhisperCrashed(message: String) : IOException(message)

/** ffmpeg or ffprobe couldn't make anything of a file: it's cut off, or not audio at all. */
class BadAudio(message: String) : IOException(message)

/** ffmpeg and ffprobe, shipped next to the Whisper server. */
object Ffmpeg {
    fun tool(name: String): String =
        File(AppFiles.tools, AppFiles.exe(name)).takeIf { it.exists() }?.absolutePath ?: name

    /** The audio's length in ms, or null if ffprobe can't tell. */
    fun durationMs(file: File): Long? {
        val out = run(listOf(tool("ffprobe"), "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", file.absolutePath))
        // Remarks about small faults in the file can come before the number.
        return out.lineSequence().mapNotNull { it.trim().toDoubleOrNull() }.lastOrNull()?.let { (it * 1000).toLong() }
    }

    /**
     * Cuts [lengthMs] from [startMs] as 16 kHz mono 16-bit WAV, what Whisper wants. False if there's
     * no sound left there: a file's length is sometimes an estimate, a little past its real end.
     */
    fun slice(input: File, startMs: Long, lengthMs: Long, out: File): Boolean {
        run(listOf(
            tool("ffmpeg"), "-nostdin", "-v", "error", "-y",
            "-ss", "%.3f".format(java.util.Locale.ROOT, startMs / 1000.0),
            "-t", "%.3f".format(java.util.Locale.ROOT, lengthMs / 1000.0),
            "-i", input.absolutePath,
            "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", out.absolutePath,
        ))
        // Less than a tenth of a second counts as none (32 bytes for each millisecond, after a short header).
        return out.exists() && out.length() > 3_300
    }

    private fun run(cmd: List<String>): String {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(10, TimeUnit.MINUTES)) { p.destroyForcibly(); throw IOException("${cmd.first()} took too long") }
        if (p.exitValue() != 0) throw BadAudio("${File(cmd.first()).name} failed: ${text.take(300)}")
        return text
    }
}
