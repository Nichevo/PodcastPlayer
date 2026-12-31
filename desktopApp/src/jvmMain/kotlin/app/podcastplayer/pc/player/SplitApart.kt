package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import com.sun.jna.Function
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Splits songs in a second copy of this program, without a window: it's busy for days, with a lot of memory, and in the
 * player's own copy that held up the music. The copy gives way to everything else on the PC, and ends by itself
 * when it isn't wanted or the player is gone, so an update never waits for it.
 */
class SplitApart(private val model: File, private val threads: Int) : Splits {
    /** [app]: the player that asked. */
    @Serializable
    data class Job(val model: String, val threads: Int, val song: String, val durationMs: Long, val to: String, val app: Long)

    override fun split(song: File, durationMs: Long, to: File, go: () -> Boolean, far: (Float) -> Unit): Boolean {
        val folder = File(AppFiles.dir, "music-split").apply { deleteRecursively(); mkdirs() }
        File(folder, JOB).writeText(SyncFiles.json.encodeToString(Job.serializer(), Job(model.path, threads, song.absolutePath, durationMs, to.absolutePath, ProcessHandle.current().pid())))
        val command = ProcessBuilder(command(folder)).directory(folder).redirectErrorStream(true).redirectOutput(File(folder, "split.log"))
        // Left there by the program that started this one, it would confuse the second.
        command.environment().keys.removeIf { it.startsWith("_JPACKAGE") }
        val p = command.start()
        try {
            while (true) {
                if (!go()) return false
                val ended = p.waitFor(300, TimeUnit.MILLISECONDS)
                runCatching { File(folder, FAR).readText().toFloat() }.getOrNull()?.let(far)
                if (ended) break
            }
            if (File(folder, DONE).exists() && to.length() > 0) return true
            throw IOException(runCatching { File(folder, PROBLEM).readText().take(200) }.getOrNull()?.ifBlank { null } ?: "The splitting stopped by itself")
        } finally {
            // On Windows the program starts itself once more: that one has to go as well.
            val all = p.descendants().toList() + p.toHandle()
            all.forEach { it.destroyForcibly() }
            all.forEach { runCatching { it.onExit().get(5, TimeUnit.SECONDS) } }
            File(to.path + ".part").delete()
        }
    }

    override fun close() {}

    companion object {
        const val WORD = "--split-song"
        private const val JOB = "job.json"
        private const val FAR = "far.txt"
        private const val DONE = "done.txt"
        private const val PROBLEM = "problem.txt"

        private fun command(folder: File): List<String> = System.getProperty("jpackage.app-path")?.let { listOf(it, WORD, folder.path) }
            ?: listOf(ProcessHandle.current().info().command().orElse("java"), "-Xmx512m", "-cp", System.getProperty("java.class.path"), "app.podcastplayer.pc.MainKt", WORD, folder.path)

        /** The second copy's main. */
        fun run(folder: File): Nothing {
            try {
                val job = SyncFiles.json.decodeFromString(Job.serializer(), File(folder, JOB).readText())
                giveWay()
                endWith(job.app)
                System.setProperty("java.io.tmpdir", File(folder, "tmp").apply { mkdirs() }.path)
                SongSplitter(File(job.model), job.threads).use { it.split(File(job.song), job.durationMs, File(job.to), { true }) { f -> runCatching { File(folder, FAR).writeText("$f") } } }
                File(folder, DONE).writeText("")
            } catch (e: Throwable) {
                val why = generateSequence(e) { it.cause }.last()
                runCatching { File(folder, PROBLEM).writeText(why.message ?: why.javaClass.simpleName) }
            }
            // The model's own threads would keep it alive.
            Runtime.getRuntime().halt(0)
            throw IllegalStateException()
        }

        /** Only gets what the processor has left. What this starts, ffmpeg, does the same. */
        private fun giveWay() {
            if (!AppFiles.isWindows) return
            runCatching {
                val me = Function.getFunction("kernel32", "GetCurrentProcess").invokePointer(arrayOf<Any?>())
                Function.getFunction("kernel32", "SetPriorityClass").invokeInt(arrayOf<Any?>(me, IDLE))
            }
        }
        private const val IDLE = 0x40

        private fun endWith(app: Long) {
            val player = ProcessHandle.of(app).orElse(null)
            thread(isDaemon = true, name = "player") {
                while (player?.isAlive == true) Thread.sleep(250)
                ProcessHandle.current().descendants().forEach { it.destroyForcibly() }
                Runtime.getRuntime().halt(2)
            }
        }
    }
}
