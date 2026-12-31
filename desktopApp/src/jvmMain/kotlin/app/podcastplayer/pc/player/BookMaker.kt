package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.reader.BookFile
import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.Spoken
import app.podcastplayer.core.reader.SpokenChapter
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

/** An audiobook being made, as it's kept on disk: it goes on where it was after the app was closed. */
@Serializable
data class MakeJob(
    val key: String, val title: String, val author: String, val year: String? = null, val about: String? = null,
    val reader: Reader, val chapters: List<SpokenChapter>, val cover: String? = null, val at: Long = 0, val paused: Boolean = false,
) {
    val letters: Int get() = chapters.sumOf { it.letters }
}

/** How far one is. */
data class Making(val job: MakeJob, val step: String, /** 0 to 1. */ val far: Double = 0.0, val left: Long? = null, val problem: String? = null)

/**
 * Makes audiobooks of ebooks, with a computer voice on this PC. Only of the books that are picked
 * for it, one after the other. The finished one goes in a book folder of its own and so on the
 * Audiobooks page, like any other.
 */
class BookMaker(private val books: Books) {
    private val dir get() = File(AppFiles.dir, "audiobooks-in-the-making").apply { mkdirs() }
    private val _list = MutableStateFlow(dir.listFiles().orEmpty().mapNotNull { f -> runCatching { SyncFiles.json.decodeFromString(MakeJob.serializer(), File(f, "job.json").readText()) }.getOrNull() }.sortedBy { it.at }.map { Making(it, if (it.paused) "Paused" else "Waiting") })
    val list: StateFlow<List<Making>> = _list
    /** The title of the last one that was finished, until it's been seen. */
    val finished = MutableStateFlow<String?>(null)

    private val turn = ReentrantLock()
    private val more = turn.newCondition()
    @Volatile private var closed = false
    @Volatile private var child: Process? = null

    fun start() { thread(isDaemon = true, name = "book-maker") { work() } }

    /** The app closes: the voice stops, and goes on at this chapter next time. */
    fun close() { closed = true; end() }

    private fun end() { child?.let { p -> p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly() } }

    /** Not only by the book: a second try, with another voice, never finds chapters of the first. */
    private fun folder(j: MakeJob) = File(dir, "${j.key}-${j.at}")
    private fun wake() = turn.withLock { more.signalAll() }
    private fun save(j: MakeJob) = AppFiles.writeAtomic(File(folder(j).apply { mkdirs() }, "job.json"), SyncFiles.json.encodeToString(MakeJob.serializer(), j))
    private fun tell(key: String, block: (Making) -> Making) = _list.update { l -> l.map { if (it.job.key == key) block(it) else it } }
    private fun now(key: String) = _list.value.firstOrNull { it.job.key == key }
    /** The one that's busy was paused or cancelled: this go at it ends, even if it's wanted again at once. */
    @Volatile private var halted = false
    /** It's still wanted, now. */
    private fun goes(key: String) = !closed && !halted && now(key)?.let { !it.job.paused && it.problem == null } == true

    fun add(b: LibraryBook, reader: Reader, chapters: List<SpokenChapter>, cover: File?) {
        val job = MakeJob(b.id, b.title, b.author, b.year, b.about, reader, chapters, cover?.path, System.currentTimeMillis())
        save(job)
        _list.update { l -> l.filter { it.job.key != job.key } + Making(job, "Waiting") }
        wake()
    }

    fun pause(key: String, on: Boolean) {
        tell(key) { m -> m.copy(job = m.job.copy(paused = on).also(::save), step = if (on) "Paused" else "Waiting", left = null, problem = null) }
        if (on && busy == key) { halted = true; end() }
        wake()
    }

    fun drop(key: String) {
        val job = now(key)?.job ?: return
        _list.update { l -> l.filter { it.job.key != key } }
        if (busy == key) { halted = true; end() } else folder(job).deleteRecursively()
    }

    @Volatile private var busy: String? = null

    private fun work() {
        while (!closed) {
            val job = _list.value.firstOrNull { !it.job.paused && it.problem == null }?.job
            if (job == null) { turn.withLock { more.await(20, TimeUnit.SECONDS) }; continue }
            halted = false; busy = job.key
            try {
                val made = make(job, folder(job), { goes(job.key) }, { p -> child = p; if (!goes(job.key)) end() }) { step, far, left -> tell(job.key) { if (it.job.paused) it else it.copy(step = step, far = far, left = left) } }
                if (made != null) {
                    val home = home.apply { mkdirs() }
                    val name = listOf(job.author.substringBefore(','), job.title).filter { it.isNotBlank() }.joinToString(" - ").replace(Regex("""[\\/:*?"<>|\p{Cntrl}]+"""), " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.').take(120)
                    val to = generateSequence(1) { it + 1 }.map { File(home, if (it == 1) "$name.m4b" else "$name ($it).m4b") }.first { !it.exists() }
                    // Under its own name only once it's whole.
                    val part = File(to.path + ".part")
                    made.copyTo(part, overwrite = true)
                    if (!part.renameTo(to)) throw IOException("Couldn't save the book in $home")
                    finished.value = job.title
                    _list.update { l -> l.filter { it.job.at != job.at } }
                    if (home.path in books.folders()) books.rescan() else books.addFolder(home)
                }
            } catch (e: Exception) {
                if (goes(job.key)) tell(job.key) { it.copy(step = "Stopped", left = null, problem = e.message ?: "Something went wrong") }
            } finally {
                child = null; busy = null
                if (now(job.key)?.job?.at != job.at) folder(job).deleteRecursively()
            }
        }
    }

    companion object {
        /** Where they go: a folder of their own, that's easy to find. */
        val home: File get() = File(System.getProperty("user.home"), "Audiobooks made by PodcastPlayer")
        const val TRIAL = "--read-aloud-trial"
        /** About how many letters are said in a second. */
        const val PACE = 14.5

        /** Why there can be no audiobook of [b], or null. */
        fun cant(b: LibraryBook): String? = if (b.ebooks.none { it.form == BookForm.EPUB && !it.locked }) "Only EPUB books can be read aloud." else null

        /** The chapters of an EPUB, to choose from. Fails with a reason if it can't be read aloud. */
        fun chapters(file: File): List<SpokenChapter> = BookFile(file).use { f ->
            val book = Epub(f)
            if (book.language?.lowercase()?.let { !it.startsWith("en") && it != "und" } == true) throw IOException("The voices only speak English, and this book says it isn't.")
            Spoken.chapters(book).ifEmpty { throw IOException("There are no words in this book.") }
        }

        /**
         * Says what's left of [job] in [folder] and makes one file of it. Null if [go] said to stop.
         * Finished chapters stay, so it can be done in turns.
         */
        internal fun make(job: MakeJob, folder: File, go: () -> Boolean, child: (Process) -> Unit, tell: (String, Double, Long?) -> Unit): File? {
            folder.mkdirs()
            fun done(i: Int) = File(folder, "%04d.m4a".format(i))
            val all = maxOf(job.letters, 1)
            fun ready() = job.chapters.indices.filter { done(it).exists() }.sumOf { job.chapters[it].letters }
            VoiceKit.install(go) { tell(it, 0.0, null) }
            // What an earlier go left behind is half a chapter.
            folder.listFiles().orEmpty().filter { it.name.endsWith(".pcm") || it.name.endsWith(".part") || it.name == "tmp" || it.name.endsWith(".txt") }.forEach { it.deleteRecursively() }
            val todo = job.chapters.indices.filter { !done(it).exists() }
            val before = ready()
            if (todo.isNotEmpty() && go()) {
                tell("Starting the voice", before / all.toDouble(), null)
                val say = SayJob(job.reader, VoiceKit.dir.path, todo.map { SayJob.Part(it, job.chapters[it].text) }, ProcessHandle.current().pid())
                File(folder, "say.json").writeText(SyncFiles.json.encodeToString(SayJob.serializer(), say))
                val command = ProcessBuilder(Reciter.command(folder)).directory(folder).redirectErrorStream(true).redirectOutput(File(folder, "voice.log"))
                // Left there by the program that started this one, it would confuse the second.
                command.environment().keys.removeIf { it.startsWith("_JPACKAGE") }
                val p = command.start().also(child)
                try {
                    var first: Pair<Long, Long>? = null
                    while (go()) {
                        val ended = !p.isAlive
                        for (i in todo) { val sound = Reciter.file(folder, i); if (sound.exists()) { pack(sound, done(i)); sound.delete() } }
                        val said = runCatching { Reciter.far(folder).readText().toLong() }.getOrNull() ?: 0L
                        if (said > 0) {
                            val t = System.currentTimeMillis()
                            val (then, letters) = first ?: (t to said).also { first = it }
                            val left = if (t - then > 20_000 && said > letters) (all - before - said).coerceAtLeast(0) * (t - then) / (said - letters) else null
                            val at = todo.firstOrNull { !done(it).exists() }
                            tell(if (at == null) "Nearly done" else "Reading chapter ${at + 1} of ${job.chapters.size}", (before + said).toDouble() / all, left)
                        }
                        if (ended) break
                        Thread.sleep(500)
                    }
                } finally {
                    p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly(); p.waitFor(10, TimeUnit.SECONDS)
                }
                if (go() && todo.any { !done(it).exists() }) throw IOException(Reciter.problem(folder).takeIf { it.exists() }?.readText()?.take(200) ?: "The voice stopped by itself.")
            }
            if (!go()) return null
            tell("Putting it together", 1.0, null)
            return join(job, folder, job.chapters.indices.map(::done))
        }

        private fun ffmpeg(vararg args: String) {
            val p = ProcessBuilder(listOf(Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "error", "-y") + args).redirectErrorStream(true).start()
            val said = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(20, TimeUnit.MINUTES)) { p.destroyForcibly(); throw IOException("ffmpeg took too long") }
            if (p.exitValue() != 0) throw IOException("ffmpeg: ${said.take(200)}")
        }

        private fun pack(sound: File, to: File) {
            val part = File(to.path + ".part")
            ffmpeg("-f", "s16le", "-ar", "${Reciter.RATE}", "-ac", "1", "-i", sound.path, "-af", "volume=${GAIN}dB,alimiter=limit=0.95:level=disabled", "-c:a", "aac", "-b:a", "64k", "-f", "ipod", part.path)
            if (!part.renameTo(to)) throw IOException("Couldn't save the chapter")
        }

        /** As loud as audiobooks from the shop are. */
        private const val GAIN = 4

        private fun join(job: MakeJob, folder: File, parts: List<File>): File {
            fun safe(s: String) = s.replace(Regex("""([=;#\\])"""), "\\\\$1").replace(Regex("""\s+"""), " ").trim()
            var at = 0L
            val about = StringBuilder(";FFMETADATA1\ntitle=${safe(job.title)}\nalbum=${safe(job.title)}\nartist=${safe(job.author)}\nalbum_artist=${safe(job.author)}\ncomposer=${safe("${job.reader.label}, a computer voice")}\ngenre=Audiobook\n")
            job.year?.let { about.append("date=${safe(it)}\n") }
            job.about?.let { about.append("description=${safe(it.take(3_000))}\n") }
            parts.forEachIndexed { i, f ->
                val long = Ffmpeg.durationMs(f) ?: throw IOException("A chapter can't be read back")
                about.append("[CHAPTER]\nTIMEBASE=1/1000\nSTART=$at\nEND=${at + long}\ntitle=${safe(job.chapters[i].title)}\n")
                at += long
            }
            val list = File(folder, "parts.txt").apply { writeText(parts.joinToString("\n") { "file '${it.name}'" }) }
            val meta = File(folder, "about.txt").apply { writeText(about.toString()) }
            val out = File(folder, "book.m4b.part")
            val cover = job.cover?.let(::File)?.takeIf { it.exists() }
            val picture = if (cover == null) emptyList() else listOf("-i", cover.path)
            val shown = if (cover == null) emptyList() else listOf("-map", "2:v", "-c:v", "copy", "-disposition:v:0", "attached_pic")
            ffmpeg(*(listOf("-f", "concat", "-safe", "0", "-i", list.path, "-i", meta.path) + picture + listOf("-map", "0:a", "-c:a", "copy") + shown + listOf("-map_metadata", "1", "-map_chapters", "1", "-movflags", "+faststart", "-f", "ipod", out.path)).toTypedArray())
            return out
        }

        /** Gets the voice and has it say a few lines, all as the app does it: tried on every build. */
        fun trial(to: File, reader: Reader): Nothing {
            val folder = File(AppFiles.dir, "read-aloud-trial").apply { deleteRecursively(); mkdirs() }
            val log = File(to.path + ".txt").apply { writeText("") }
            try {
                val lines = listOf("Chapter 1. Loomings.", "Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse, and nothing particular to interest me on shore, I thought I would sail about a little and see the watery part of the world.")
                val job = MakeJob("trial", "Moby-Dick", "Herman Melville", reader = reader, chapters = listOf(SpokenChapter("Loomings", lines), SpokenChapter("The Counterpane", listOf("It is a way I have of driving off the spleen, and regulating the circulation."))))
                val made = make(job, folder, { true }, {}) { step, far, _ -> log.appendText("$step ${(far * 100).toInt()}%\n") } ?: throw IOException("Stopped")
                // Silence is cut away: with nothing said, only the pauses would be left.
                val long = Ffmpeg.durationMs(made) ?: 0
                if (long < 15_000) throw IOException("Only $long ms were said")
                made.copyTo(to, overwrite = true)
                log.appendText("Made ${Ffmpeg.durationMs(to)} ms\n")
            } catch (e: Exception) {
                log.appendText("Failed: ${e.stackTraceToString()}\n${File(folder, "voice.log").takeIf { it.exists() }?.readText()}")
                exitProcess(1)
            }
            folder.deleteRecursively()
            Runtime.getRuntime().halt(0)
            throw IllegalStateException()
        }
    }
}
