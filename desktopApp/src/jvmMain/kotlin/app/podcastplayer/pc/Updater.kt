package app.podcastplayer.pc

import app.podcastplayer.core.sync.SyncFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Where the app runs from: its folder, and the program in it. */
data class Installed(val folder: File, val exe: String) {
    /** Which Whisper and ffmpeg are in it, as the build named them. */
    val tools: String? get() = runCatching { File(folder, "tools/version.txt").readText().trim() }.getOrNull()?.takeIf { Regex("[0-9a-f]{8,64}").matches(it) }

    companion object {
        /** Null when it runs from the code, or isn't on Windows. */
        fun find(): Installed? {
            if (!AppFiles.isWindows) return null
            val exe = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile } ?: return null
            return Installed(exe.parentFile, exe.name)
        }
    }
}

data class UpdateUi(
    val version: String,
    /** When this version was first started here, and which one ran before it. */
    val since: Long = 0,
    val previous: String? = null,
    /** Newest first. */
    val releases: List<Release> = emptyList(),
    val checkedAt: Long = 0,
    val auto: Boolean = true,
    val looking: Boolean = false,
    /** "Fetching it: 40%" */
    val step: String? = null,
    val problem: String? = null,
    /** The first start of a new version. */
    val justUpdated: Boolean = false,
) {
    val newer: List<Release> get() = releases.filter { Updates.newer(it.version, version) }
    val next: Release? get() = newer.firstOrNull()
    /** What came with the last update: this version, and any that were skipped. */
    val brought: List<Release>
        get() = releases.filter { r -> r.version == version || (previous != null && Updates.newer(r.version, previous) && Updates.newer(version, r.version)) }
}

/**
 * Finds new versions of this app and puts them in its place. Nothing is installed without a click,
 * and an update that fails leaves the app as it was. The swap itself is `install-update.ps1`.
 */
class Updater(
    private val dir: File = AppFiles.dir,
    private val version: String = AppFiles.appVersion,
    private val installed: Installed? = Installed.find(),
    private val source: ReleaseSource = ReleaseSource(),
    private val fetch: (ReleaseSource) -> List<Release> = Updates::list,
) {
    @Serializable
    private data class Saved(
        val releases: List<Release> = emptyList(), val checkedAt: Long = 0, val failedAt: Long = 0,
        val version: String = "", val since: Long = 0, val previous: String? = null, val auto: Boolean = true,
    )

    private val file = File(dir, "updates.json")
    private val folder = File(dir, "updates")
    private var saved: Saved
    private val _ui: MutableStateFlow<UpdateUi>
    val ui: StateFlow<UpdateUi> get() = _ui
    private val busy = AtomicBoolean(false)

    /** This copy can replace itself. */
    val possible: Boolean get() = installed != null && Updates.parts(version) != null

    init {
        saved = runCatching { SyncFiles.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrDefault(Saved())
        val changed = saved.version != version
        val first = saved.version.isEmpty()
        if (changed) keep(saved.copy(version = version, since = System.currentTimeMillis(), previous = saved.version.ifEmpty { null }))
        val result = File(folder, "result.txt")
        val problem = runCatching { result.readText().trim() }.getOrNull()?.ifEmpty { null }
        result.delete()
        _ui = MutableStateFlow(
            UpdateUi(
                version, saved.since, saved.previous, saved.releases, saved.checkedAt, saved.auto,
                problem = problem?.let { "The update didn't work, so this is still the version from before. $it" }, justUpdated = changed && !first,
            ),
        )
    }

    private fun keep(s: Saved) {
        saved = s
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Saved.serializer(), s)) }
    }

    /** The window is up: tells the update that's waiting for it, and tidies up after it. */
    fun started() {
        thread(isDaemon = true, name = "update-tidy") {
            val script = File(folder, SCRIPT)
            if (script.exists()) {
                File(folder, "started.txt").writeText(version)
                // The script takes itself away when it's done.
                for (i in 0 until 180) { if (!script.exists()) break; Thread.sleep(1_000) }
            }
            if (!busy.get()) clear()
        }
    }

    private fun clear() {
        folder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        installed?.let { unpacked(it) }?.takeIf { File(it, Updates.MARK).exists() }?.deleteRecursively()
    }

    private fun unpacked(i: Installed) = File(i.folder.path + "-new")

    fun setAuto(on: Boolean) { keep(saved.copy(auto = on)); _ui.update { it.copy(auto = on) } }

    fun seen() = _ui.update { it.copy(justUpdated = false) }

    fun due(now: Long): Boolean = saved.auto && now - saved.checkedAt > 6 * HOUR && now - saved.failedAt > HOUR / 2

    /** Looks shortly after the start and every six hours. */
    fun watch() = thread(isDaemon = true, name = "updates") {
        Thread.sleep(if (source.testing) 1_000 else 20_000)
        while (true) {
            if (due(System.currentTimeMillis())) look(asked = false)
            Thread.sleep(10 * 60_000)
        }
    }

    /** Not finding out is only worth telling if it was [asked] for. */
    fun look(asked: Boolean = true): Boolean {
        if (_ui.value.looking) return false
        _ui.update { it.copy(looking = true, problem = if (asked) null else it.problem) }
        return try {
            val list = fetch(source)
            keep(saved.copy(releases = list, checkedAt = System.currentTimeMillis()))
            _ui.update { it.copy(releases = list, checkedAt = saved.checkedAt) }
            true
        } catch (e: Exception) {
            keep(saved.copy(failedAt = System.currentTimeMillis()))
            if (asked) _ui.update { it.copy(problem = "Couldn't look for new versions: ${why(e)}") }
            false
        } finally {
            _ui.update { it.copy(looking = false) }
        }
    }

    /**
     * Fetches the newest version, checks it, lets the app [save], and starts the swap. [close] then
     * has to end the app. One at a time, also when the button is clicked twice.
     */
    fun update(save: () -> Unit, close: () -> Unit) {
        val here = installed ?: return
        if (!busy.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "update") {
            try {
                // It reads what's in the folder that is emptied below.
                if (File(folder, SCRIPT).exists()) {
                    _ui.update { it.copy(problem = "The last update is still finishing. Try again in a minute.") }
                    busy.set(false)
                    return@thread
                }
                _ui.update { it.copy(step = "Asking for the newest version", problem = null) }
                val list = fetch(source)
                keep(saved.copy(releases = list, checkedAt = System.currentTimeMillis()))
                _ui.update { it.copy(releases = list, checkedAt = saved.checkedAt) }
                val next = _ui.value.next ?: throw IOException("There is no newer version now")
                val want = next.fileFor(here.tools) ?: throw IOException("That version has no file to fetch")
                val new = prepare(here, want)
                step("Saving everything, and then the app closes. It opens again by itself.")
                try { save(); backUp(next.version) } catch (e: Exception) { throw IOException("Saving failed, so nothing was changed: ${why(e)}") }
                begin(here, new)
                close()
            } catch (e: Exception) {
                runCatching { clear() }
                _ui.update { it.copy(step = null, problem = "The update didn't work, and nothing was changed. ${why(e)}") }
                busy.set(false)
            }
        }
    }

    private fun step(text: String) = _ui.update { it.copy(step = text) }

    /** Fetches, checks and unpacks it beside the app, on the same drive. */
    internal fun prepare(here: Installed, want: ReleaseFile): File {
        val new = unpacked(here)
        clear()
        if (new.exists()) throw IOException("There is another folder at $new")
        folder.mkdirs()
        val zip = File(folder, "update.zip")
        val mb = want.size / 1_000_000
        var shown = -1L
        Updates.download(want, zip) { done ->
            val percent = done * 100 / want.size
            if (percent != shown) { shown = percent; step("Fetching it: $percent% of $mb MB") }
        }
        step("Unpacking it")
        Updates.unpack(zip, new)
        zip.delete()
        if (!File(new, here.exe).isFile || !File(new, "runtime").isDirectory) throw IOException("The download isn't a whole app")
        // Without its tools it can only go where the same ones already are.
        if (!want.whole && !File(here.folder, "tools").isDirectory) throw IOException("The tools it goes with are missing here")
        return new
    }

    /** The settings and lists from before the update, for the last three of them. */
    internal fun backUp(next: String) {
        val all = File(dir, "update-backups")
        val to = File(all, "before-$next")
        to.deleteRecursively()
        if (!to.mkdirs()) throw IOException("Couldn't make $to")
        dir.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }.forEach { it.copyTo(File(to, it.name)) }
        all.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("before-") }.sortedByDescending { it.lastModified() }.drop(3).forEach { it.deleteRecursively() }
    }

    private fun begin(here: Installed, new: File) {
        check(new.isDirectory)
        val script = File(folder, SCRIPT)
        script.writeBytes(Updater::class.java.getResourceAsStream("/$SCRIPT")?.use { it.readBytes() } ?: throw IOException("The installer is missing"))
        ProcessBuilder(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
            "-File", script.path, "-Install", here.folder.path, "-Exe", here.exe, "-Updates", folder.path,
        ).directory(folder).redirectErrorStream(true).redirectOutput(File(dir, "update.log")).start().also {
            Thread.sleep(1_500)
            if (!it.isAlive) throw IOException("The installer didn't start (${it.exitValue()})")
        }
    }

    private fun why(e: Exception): String = when (e) {
        is java.net.ConnectException, is java.net.UnknownHostException, is java.nio.channels.UnresolvedAddressException, is java.net.http.HttpTimeoutException -> "GitHub can't be reached now."
        else -> (e.message ?: e.javaClass.simpleName).trimEnd('.') + "."
    }

    // ---------- The trial on a build machine ----------

    /** Presses the button by itself, only with the stand-in for GitHub. */
    val pressesItself: Boolean get() = source.testing && System.getenv("PODCASTPLAYER_UPDATE_PRESS") == "1"
    val slowClose: Long get() = if (source.testing) System.getenv("PODCASTPLAYER_UPDATE_SLOW")?.toLongOrNull() ?: 0 else 0

    companion object {
        const val SCRIPT = "install-update.ps1"
        private const val HOUR = 3_600_000L
    }
}
