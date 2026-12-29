package app.podcastplayer.pc.player

import app.podcastplayer.core.reader.Spoken
import app.podcastplayer.core.reader.SpokenChapter
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.serialization.Serializable
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.net.URLClassLoader
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.system.exitProcess

/** One of the voices. [number] is its place in the voice file, and [english] the word list it goes with. */
enum class Reader(val label: String, val from: String, val number: Int, val english: String) {
    HEART("Heart", "American", 3, "us"), BELLA("Bella", "American", 2, "us"), MICHAEL("Michael", "American", 16, "us"), FENRIR("Fenrir", "American", 14, "us"),
    EMMA("Emma", "British", 21, "gb"), GEORGE("George", "British", 26, "gb");

    /** A few seconds of it, made beforehand. */
    val sample: String get() = "voices/${name.lowercase()}.m4a"
}

/**
 * The files of the computer voice: Kokoro, a free voice, and sherpa-onnx, the program that runs it on the
 * processor. They aren't part of the app: they're fetched when the first audiobook is made.
 */
object VoiceKit {
    class Piece(val name: String, val url: String, val sha256: String, val bytes: Long)

    private const val VERSION = "1.12.39"
    private const val FROM = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
    private val java = Piece("sherpa-onnx-v$VERSION.jar", "$FROM/v$VERSION/sherpa-onnx-v$VERSION.jar", "de3a318274fadaf52bfdb24a44a263f47e510b75212562d6815b5fcf143048f8", 170_000)
    private val native = if (AppFiles.isWindows) Piece("sherpa-onnx-native-lib-win-x64-v$VERSION.jar", "$FROM/v$VERSION/sherpa-onnx-native-lib-win-x64-v$VERSION.jar", "41e2421fb7ee67cc420ca66e6ff1d405b95e25575506c3ee52673cb4b184f79d", 7_600_000)
        else Piece("sherpa-onnx-native-lib-linux-x64-v$VERSION.jar", "$FROM/v$VERSION/sherpa-onnx-native-lib-linux-x64-v$VERSION.jar", "7647ac14fc2febe9044438b85498d52e95733d9444120cb2caf57bcdc7205a3f", 9_000_000)
    private val voices = Piece("kokoro-multi-lang-v1_0.tar.bz2", "$FROM/tts-models/kokoro-multi-lang-v1_0.tar.bz2", "554078e536e7f426be00f3bda601307dbc26b3baa3607af962abe61fe167c25c", 350_000_000)

    val dir: File get() = File(AppFiles.models, "read-aloud").apply { mkdirs() }
    val model: File get() = File(dir, "kokoro-v1_0")
    val jars: List<File> get() = listOf(java, native).map { File(dir, it.name) }
    private val pieces get() = listOf(java, native)

    val ready: Boolean get() = model.isDirectory && jars.all { it.exists() }

    /** Fetches what isn't here yet. [step] hears what's going on; [go] is asked if it should go on. */
    fun install(go: () -> Boolean = { true }, step: (String) -> Unit) {
        for (p in pieces) if (!File(dir, p.name).exists()) fetch(p, go, step)
        if (model.isDirectory) return
        val pack = File(dir, voices.name)
        if (!pack.exists()) fetch(voices, go, step)
        step("Unpacking the voice")
        val tmp = File(dir, "unpacking").apply { deleteRecursively(); mkdirs() }
        try {
            unpack(pack, tmp, go)
            if (!tmp.renameTo(model)) throw IOException("Couldn't put the voice in its folder")
        } finally {
            tmp.deleteRecursively()
        }
        pack.delete()
    }

    private fun fetch(p: Piece, go: () -> Boolean, step: (String) -> Unit) {
        step("Getting the voice")
        val file = File(dir, p.name + ".new")
        try {
            Net.download(p.url, file) { done, total ->
                if (!go()) throw IOException("Stopped")
                step("Getting the voice, ${done / 1_000_000} of ${(if (total > 0) total else p.bytes) / 1_000_000} MB")
            }
            if (sha256(file) != p.sha256) throw IOException("The voice didn't arrive as it should. Try again later.")
            if (!file.renameTo(File(dir, p.name))) throw IOException("Couldn't save the voice")
        } finally {
            file.delete()
        }
    }

    private fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").let { d ->
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Only what English needs. */
    internal fun unpack(pack: File, to: File, go: () -> Boolean) {
        val want = setOf("model.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-gb-en.txt", "LICENSE")
        TarArchiveInputStream(BZip2CompressorInputStream(pack.inputStream().buffered(1 shl 16))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val name = e.name.removePrefix("./").substringAfter('/')
                if (!e.isFile || name !in want && !name.startsWith("espeak-ng-data/")) continue
                val f = File(to, name)
                if (!f.canonicalPath.startsWith(to.canonicalPath + File.separator)) continue
                f.parentFile.mkdirs()
                f.outputStream().use { out -> val b = ByteArray(1 shl 16); while (true) { if (!go()) throw IOException("Stopped"); val n = tar.read(b); if (n < 0) break; out.write(b, 0, n) } }
            }
        }
        if (!File(to, "model.onnx").exists()) throw IOException("The voice's files are incomplete")
    }
}

/** What to say, and how. Written in the folder the sound goes in. */
@Serializable
data class SayJob(val reader: Reader, val kit: String, val parts: List<Part>, /** The app that asked: without it there's no use in going on. */ val app: Long) {
    @Serializable data class Part(val number: Int, val text: List<String>)
}

/**
 * Says the chapters of a book. It runs as a second copy of this program, without a window: what
 * goes wrong in the voice, which isn't ours, can't take the player down, and stopping it is just
 * ending it. It says one chapter after the other in files named by their number, and how far it is in "far".
 */
object Reciter {
    const val WORD = "--read-aloud"
    const val RATE = 24_000
    private const val QUIET = .004f

    /** The command that starts it for the job in [folder]. */
    fun command(folder: File): List<String> = System.getProperty("jpackage.app-path")?.let { listOf(it, WORD, folder.path) }
        ?: listOf(ProcessHandle.current().info().command().orElse("java"), "-Xmx512m", "-cp", System.getProperty("java.class.path"), "app.podcastplayer.pc.MainKt", WORD, folder.path)

    fun file(folder: File, number: Int) = File(folder, "%04d.pcm".format(number))
    fun problem(folder: File) = File(folder, "problem.txt")
    fun far(folder: File) = File(folder, "far.txt")

    /** The second copy's main. */
    fun run(folder: File): Nothing {
        try {
            // The voice puts its libraries in the folder for temporary files, and on Windows can't take them away again.
            System.setProperty("java.io.tmpdir", File(folder, "tmp").apply { mkdirs() }.path)
            say(SyncFiles.json.decodeFromString(SayJob.serializer(), File(folder, "say.json").readText()), folder)
        } catch (e: Throwable) {
            val why = generateSequence(e) { it.cause }.last()
            problem(folder).writeText(why.message ?: why.javaClass.simpleName)
            exitProcess(1)
        }
        // Its own threads would keep it alive.
        Runtime.getRuntime().halt(0)
        throw IllegalStateException()
    }

    private fun say(job: SayJob, folder: File) {
        // Half of what the processor can do: the rest of the PC stays quick, and the other half gives little.
        val cores = Runtime.getRuntime().availableProcessors()
        val use = maxOf(cores / 2, minOf(cores - 1, 4), 1)
        val together = (use / 4).coerceIn(1, 6)
        val voice = Voice(File(job.kit), job.reader, maxOf(use / together, 1))
        val app = ProcessHandle.of(job.app).orElse(null)
        val pool: ExecutorService = Executors.newFixedThreadPool(together)
        // Sentences are made a few at a time, also across the end of a chapter, and written in their order.
        class Piece(val part: SayJob.Part, val letters: Int, val gap: Float, val last: Boolean, val sound: Future<FloatArray>?)
        val pieces = sequence {
            for (p in job.parts) {
                p.text.forEachIndexed { i, paragraph ->
                    val all = Spoken.sentences(Spoken.say(paragraph)).filter { s -> s.any { it.isLetterOrDigit() } }
                    val heading = i < 3 && paragraph.length < 90
                    all.forEachIndexed { n, s -> yield(Piece(p, if (n == 0) paragraph.length else 0, if (n < all.lastIndex) .42f else if (heading) 1.1f else .8f, false, pool.submit<FloatArray> { voice.say(s) })) }
                }
                yield(Piece(p, 0, 0f, true, null))
            }
        }.iterator()
        val waiting = ArrayDeque<Piece>()
        var out: BufferedOutputStream? = null
        var letters = 0L
        while (true) {
            while (waiting.size < together * 3 && pieces.hasNext()) waiting += pieces.next()
            val p = waiting.removeFirstOrNull() ?: break
            if (app?.isAlive == false) exitProcess(2)
            val file = file(folder, p.part.number)
            val part = File(file.path + ".part")
            val to = out ?: part.outputStream().buffered(1 shl 16).also { out = it; it.write(ByteArray(RATE)) }
            p.sound?.let { to.write(bytes(tidy(it.get()))); to.write(ByteArray((p.gap * RATE).toInt() * 2)) }
            letters += p.letters
            if (p.last) {
                to.write(ByteArray(RATE * 2)); to.close(); out = null
                if (!part.renameTo(file)) throw IOException("Couldn't save the sound")
            }
            if (p.letters > 0 || p.last) runCatching { far(folder).writeText("$letters") }
        }
        pool.shutdown()
    }

    private fun bytes(x: FloatArray) = ByteArray(x.size * 2).also { b -> x.forEachIndexed { i, v -> val s = (v.coerceIn(-1f, 1f) * 32_767).toInt(); b[i * 2] = s.toByte(); b[i * 2 + 1] = (s shr 8).toByte() } }

    /** Without the silence around it, and with no long one in it: the pauses are ours, and always the same. */
    internal fun tidy(x: FloatArray): FloatArray {
        val pad = RATE / 50
        val from = x.indexOfFirst { abs(it) > QUIET }
        if (from < 0) return FloatArray(0)
        val to = x.indexOfLast { abs(it) > QUIET }
        val out = FloatArray(x.size)
        var n = 0; var still = 0
        for (i in maxOf(from - pad, 0)..minOf(to + pad, x.lastIndex)) {
            still = if (abs(x[i]) > QUIET) 0 else still + 1
            if (still < RATE * 45 / 100) out[n++] = x[i]
        }
        return out.copyOf(n)
    }

    /** sherpa-onnx, through its own jar, which isn't there when the app is built. */
    private class Voice(kit: File, reader: Reader, threads: Int) {
        private val jars = URLClassLoader(kit.listFiles().orEmpty().filter { it.extension == "jar" }.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader())
        private val voice: Any
        private val number = reader.number

        init {
            val m = File(kit, "kokoro-v1_0")
            val kokoro = make("OfflineTtsKokoroModelConfig", "Model" to "$m/model.onnx", "Voices" to "$m/voices.bin", "Tokens" to "$m/tokens.txt", "DataDir" to "$m/espeak-ng-data", "Lexicon" to "$m/lexicon-${reader.english}-en.txt")
            val config = make("OfflineTtsConfig", "Model" to make("OfflineTtsModelConfig", "Kokoro" to kokoro, "NumThreads" to threads), "MaxNumSentences" to 1, "SilenceScale" to 1f)
            voice = type("OfflineTts").getConstructor(config.javaClass).newInstance(config)
        }

        private fun type(name: String) = jars.loadClass("com.k2fsa.sherpa.onnx.$name")

        private fun make(name: String, vararg values: Pair<String, Any>): Any {
            val b = type(name).getMethod("builder").invoke(null)
            for ((k, v) in values) b.javaClass.methods.first { it.name == "set$k" }.invoke(b, v)
            return b.javaClass.getMethod("build").invoke(b)
        }

        private val say = voice.javaClass.getMethod("generate", String::class.java, Int::class.java, Float::class.java)

        fun say(text: String): FloatArray = say.invoke(voice, text, number, 1f).let { it.javaClass.getMethod("getSamples").invoke(it) as FloatArray? } ?: FloatArray(0)
    }
}
