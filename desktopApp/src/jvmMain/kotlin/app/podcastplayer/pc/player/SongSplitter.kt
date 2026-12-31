package app.podcastplayer.pc.player

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.podcastplayer.core.music.SongPart
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.sqrt

/** The model that takes songs apart: HT-Demucs by Meta, as made for ONNX Runtime. Fetched the first time. */
object SplitModel {
    private const val URL = "https://huggingface.co/StemSplitio/htdemucs-onnx/resolve/d54ed9eb60e258ea82131c6ee14578628816456a/htdemucs_fp16weights.onnx"
    private const val SHA256 = "d05c269d0178d2a72ad484b10b11dd370193fc923201c3b27a99f848745db70a"
    private const val BYTES = 165_612_636L

    val file: File get() = File(AppFiles.models, "htdemucs.onnx")

    fun get(go: () -> Boolean, step: (String) -> Unit): File {
        val to = file
        if (to.length() == BYTES) return to
        val part = File(to.path + ".new")
        try {
            Net.download(URL, part) { done, total ->
                if (!go()) throw IOException("Stopped")
                step("Getting the splitter, ${done / 1_000_000} of ${(if (total > 0) total else BYTES) / 1_000_000} MB")
            }
            val sum = MessageDigest.getInstance("SHA-256").let { d ->
                part.inputStream().use { i -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
                d.digest().joinToString("") { "%02x".format(it) }
            }
            if (sum != SHA256) throw IOException("The splitter didn't arrive as it should")
            if (!part.renameTo(to)) throw IOException("Couldn't save the splitter")
        } finally {
            part.delete()
        }
        return to
    }
}

/** Takes songs apart into vocals, drums, bass and the rest. Uses about 1 GB of memory while it works. */
class SongSplitter(model: File, threads: Int) : Splits {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        // Threads that wait for work sleep instead of spinning: this runs for hours beside other things.
        o.addConfigEntry("session.intra_op.allow_spinning", "0")
        // A third slower than with everything on, but it takes 1 GB of memory instead of 10.
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
        o.setCPUArenaAllocator(false)
        o.setMemoryPatternOptimization(false)
        env.createSession(model.path, o)
    }
    private val input = session.inputNames.first()

    /** Writes the parts of [song] to [to]; [far] hears how far it is, 0 to 1. False when [go] said to stop. */
    override fun split(song: File, durationMs: Long, to: File, go: () -> Boolean, far: (Float) -> Unit): Boolean {
        val (mean, spread) = level(song)
        val part = File(to.path + ".part")
        val reader = decode(song)
        val writer = encode(part)
        try {
            val whole = (durationMs * RATE / 1000).coerceAtLeast(1)
            // The part of the song the model is given, and what it made of it, added up where two of them overlap.
            val mix = FloatArray(SIZE * 2)
            val sum = Array(CHANNELS) { FloatArray(SIZE) }
            val weight = FloatArray(SIZE)
            val bytes = ByteBuffer.allocate(HOP * CHANNELS * 4).order(ByteOrder.LITTLE_ENDIAN)
            val from = DataInputStream(reader.inputStream.buffered(1 shl 16))
            writer.outputStream.use { out ->
                var have = read(from, mix, 0)
                var done = 0L
                while (have > 0) {
                    if (!go()) return false
                    run(mix, mean, spread, sum, weight, have)
                    val last = have < SIZE
                    val n = if (last) have else HOP
                    bytes.clear()
                    for (i in 0 until min(n, HOP)) put(bytes, sum, weight, i)
                    out.write(bytes.array(), 0, bytes.position())
                    if (n > HOP) { bytes.clear(); for (i in HOP until n) put(bytes, sum, weight, i); out.write(bytes.array(), 0, bytes.position()) }
                    done += n
                    far((done.toFloat() / whole).coerceIn(0f, 1f))
                    if (last) break
                    for (c in sum) { c.copyInto(c, 0, HOP, SIZE); c.fill(0f, SIZE - HOP) }
                    weight.copyInto(weight, 0, HOP, SIZE); weight.fill(0f, SIZE - HOP)
                    for (c in 0..1) mix.copyInto(mix, c * SIZE, c * SIZE + HOP, c * SIZE + SIZE)
                    have = SIZE - HOP + read(from, mix, SIZE - HOP)
                    // Exactly at the end: what's left was made with the one before.
                }
            }
            if (!writer.waitFor(2, TimeUnit.MINUTES) || writer.exitValue() != 0 || part.length() == 0L) throw IOException("Couldn't save the parts")
            to.delete()
            if (!part.renameTo(to)) throw IOException("Couldn't save the parts")
            return true
        } finally {
            reader.destroyForcibly()
            writer.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            part.delete()
        }
    }

    private fun put(to: ByteBuffer, sum: Array<FloatArray>, weight: FloatArray, i: Int) {
        val w = weight[i].coerceAtLeast(1e-6f)
        for (c in 0 until CHANNELS) to.putFloat(sum[c][i] / w)
    }

    private fun run(mix: FloatArray, mean: Float, spread: Float, sum: Array<FloatArray>, weight: FloatArray, have: Int) {
        val x = FloatBuffer.allocate(SIZE * 2)
        for (c in 0..1) for (i in 0 until SIZE) x.put(if (i < have) (mix[c * SIZE + i] - mean) / spread else 0f)
        x.flip()
        OnnxTensor.createTensor(env, x, longArrayOf(1, 2, SIZE.toLong())).use { t ->
            session.run(mapOf(input to t)).use { r ->
                val y = (r.get(0) as OnnxTensor).floatBuffer
                for (c in 0 until CHANNELS) { val s = sum[c]; for (i in 0 until have) s[i] += y.get(c * SIZE + i) * spread * WINDOW[i] }
                for (i in 0 until have) weight[i] += WINDOW[i]
            }
        }
    }

    /** Fills both channels of [mix] from [at] on; gives how many frames there were. The rest is silence. */
    private fun read(from: InputStream, mix: FloatArray, at: Int): Int {
        val b = from.readNBytes((SIZE - at) * 8)
        val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val n = b.size / 8
        for (i in 0 until SIZE - at) { mix[at + i] = if (i < n) f.get(i * 2) else 0f; mix[SIZE + at + i] = if (i < n) f.get(i * 2 + 1) else 0f }
        return n
    }

    /** The song's own level, which the model wants taken out. */
    private fun level(song: File): Pair<Float, Float> {
        val p = decode(song)
        try {
            val b = ByteArray(1 shl 16)
            var n = 0L
            var sum = 0.0
            var squares = 0.0
            while (true) {
                val got = p.inputStream.readNBytes(b, 0, b.size)
                if (got < 8) break
                val f = ByteBuffer.wrap(b, 0, got - got % 8).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                for (i in 0 until f.remaining() / 2) { val v = (f.get(i * 2) + f.get(i * 2 + 1)) / 2.0; sum += v; squares += v * v; n++ }
            }
            if (n == 0L) throw IOException("Couldn't read the song")
            val mean = sum / n
            return mean.toFloat() to (sqrt((squares / n - mean * mean).coerceAtLeast(0.0)) + 1e-8).toFloat()
        } finally {
            p.destroyForcibly()
        }
    }

    private fun decode(song: File) = quiet("-i", song.absolutePath, "-map", "0:a:0", "-f", "f32le", "-ac", "2", "-ar", "$RATE", "-")

    private fun encode(to: File): Process {
        val names = SongPart.entries.map { it.name.lowercase() }
        val split = "[0:a]asplit=${names.size}" + names.joinToString("") { "[i$it]" } + ";" + names.withIndex().joinToString(";") { (i, n) -> "[i$n]pan=stereo|c0=c${i * 2}|c1=c${i * 2 + 1}[$n]" }
        val outs = names.flatMap { listOf("-map", "[$it]") } + SongPart.entries.flatMapIndexed { i, p -> listOf("-b:a:$i", if (p == SongPart.BASS) "64k" else if (p == SongPart.REST) "128k" else "96k") }
        return quiet(*(listOf("-y", "-f", "f32le", "-ac", "$CHANNELS", "-ar", "$RATE", "-i", "-", "-filter_complex", split) + outs + listOf("-c:a", "libopus", "-f", "matroska", to.absolutePath)).toTypedArray(), output = false)
    }

    private fun quiet(vararg args: String, output: Boolean = true): Process =
        ProcessBuilder(listOf(Ffmpeg.tool("ffmpeg"), "-hide_banner", "-loglevel", "error") + args).redirectError(ProcessBuilder.Redirect.DISCARD)
            .also { if (!output) it.redirectOutput(ProcessBuilder.Redirect.DISCARD) }.start()

    override fun close() = session.close()

    companion object {
        const val RATE = 44_100
        private const val CHANNELS = 8
        /** What the model takes at once, 7.8 seconds, and how far the next one starts after it. */
        private const val SIZE = 343_980
        private const val HOP = SIZE * 3 / 4
        /** Strong in the middle and weak at the edges, where the model knows less. */
        private val WINDOW = FloatArray(SIZE) { min(it + 1, SIZE - it).toFloat() / (SIZE / 2) }

        /** What ffmpeg needs to give a file of parts as one sound of 8 channels. */
        val JOIN = SongPart.entries.indices.joinToString("") { "[0:a:$it]" } + "amerge=inputs=${SongPart.entries.size}"
    }
}
