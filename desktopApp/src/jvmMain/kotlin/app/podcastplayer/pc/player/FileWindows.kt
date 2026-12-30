package app.podcastplayer.pc.player

import androidx.compose.ui.awt.ComposeWindow
import app.podcastplayer.pc.AppFiles
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFileChooser
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/** What kinds of files a window shows: a name for them and their endings, as in "*.csv". */
internal enum class FileKind(val label: String, val endings: String) {
    CSV("Lists (*.csv)", "*.csv"), PAGE("Web pages (*.html, *.htm)", "*.html;*.htm"), PLAYLIST("Playlists (*.m3u, *.m3u8)", "*.m3u;*.m3u8")
}

/**
 * Windows' own windows for choosing a folder or file, the same as in File Explorer. Java's ones are the
 * old style, and its folder window looks at every drive before it shows, with the app standing still.
 * These run beside the app. Null when nothing was chosen, or when one is open already.
 */
internal object FileWindows {
    const val TRIAL = "--file-window-trial"
    private val open = AtomicBoolean(false)
    /** Why the last window was one of Java's, on Windows. */
    @Volatile private var problem: String? = null
    private val windows = System.getProperty("os.name").startsWith("Windows")

    suspend fun folder(title: String): File? = one { owner ->
        real(Ask(OPEN, title, PICK_FOLDERS, FOLDERS), owner) { oldFolder(title) }
    }

    suspend fun file(title: String, kind: FileKind = FileKind.CSV): File? = one { owner ->
        real(Ask(OPEN, title, PATH_EXISTS or FILE_EXISTS, FILES, kind), owner) { oldFile(title, kind.endings, FileDialog.LOAD) }
    }

    /** A place for a new .csv. */
    suspend fun save(title: String, name: String): File? = one { owner ->
        real(Ask(SAVE, title, PATH_EXISTS or ASK_BEFORE_REPLACING, SAVED, FileKind.CSV, name), owner) { oldFile(title, name, FileDialog.SAVE) }
    }?.let(::csv)

    fun csv(f: File): File = if (f.name.lowercase().endsWith(".csv")) f else File(f.parentFile, f.name + ".csv")

    private suspend fun one(show: suspend (Window?) -> File?): File? {
        if (!open.compareAndSet(false, true)) return null
        return try { show(KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow) } finally { open.set(false) }
    }

    private suspend fun real(ask: Ask, owner: Window?, old: () -> File?): File? {
        if (windows) {
            val done = suspendCancellableCoroutine { c ->
                // Its own thread, because the window belongs to the thread that opens it.
                thread(name = "file window", isDaemon = true) { c.resume(runCatching { show(ask, (owner as? ComposeWindow)?.windowHandle?.let(::Pointer)) }) }
            }
            done.onSuccess { return it }.onFailure {
                problem = it.toString()
                runCatching { AppFiles.logFile.appendText("${Instant.now()} The old file window instead of Windows' own: $it\n") }
            }
        }
        return withContext(Dispatchers.Main) { old() }
    }

    /** For the trial on Windows: a window to open a file and one to save, and what came of each, in [to]. */
    fun trial(to: File) = runBlocking {
        val opened = file("Trial: open")
        val saved = save("Trial: save", "books.csv")
        to.writeText(listOf(opened, saved, problem).joinToString("\n"))
    }

    private fun oldFolder(title: String): File? {
        val c = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = title }
        return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
    }

    private fun oldFile(title: String, name: String, mode: Int): File? {
        val f = FileDialog(null as Frame?, title, mode).apply { file = name; isVisible = true }
        return f.file?.let { File(f.directory, it) }
    }

    // From here on it's Windows' IFileDialog, called by the place of each function in its table.

    private const val OPEN = "DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7"
    private const val SAVE = "C0B4E2F3-BA21-4773-8DBA-335EC946EB8B"
    private const val FILE_DIALOG = "42F85136-DB7E-439C-85F1-E4075D135FC8"

    // Windows remembers the last folder for each of these.
    private const val FOLDERS = "5B0E6C54-6B0B-4B7E-9C39-6C1B7C0A5E01"
    private const val FILES = "5B0E6C54-6B0B-4B7E-9C39-6C1B7C0A5E02"
    private const val SAVED = "5B0E6C54-6B0B-4B7E-9C39-6C1B7C0A5E03"

    private const val ASK_BEFORE_REPLACING = 0x2
    private const val PICK_FOLDERS = 0x20
    private const val REAL_FILES = 0x40
    private const val PATH_EXISTS = 0x800
    private const val FILE_EXISTS = 0x1000
    private const val CANCELLED = 0x800704C7.toInt()
    private const val FILE_PATH = 0x80058000.toInt()

    // The places in the table. IUnknown has 0 to 2, IFileDialog the rest up to 26, in the order of Windows' own header.
    private const val RELEASE = 2
    private const val SHOW = 3
    private const val SET_FILE_TYPES = 4
    private const val SET_OPTIONS = 9
    private const val SET_FILE_NAME = 15
    private const val SET_TITLE = 17
    private const val GET_RESULT = 20
    private const val SET_DEFAULT_EXTENSION = 22
    private const val SET_CLIENT_GUID = 24
    /** Of a file or folder that was chosen (IShellItem). */
    private const val GET_DISPLAY_NAME = 5

    private class Ask(val window: String, val title: String, val options: Int, val remember: String, val kind: FileKind? = null, val name: String? = null)

    /** An object of Windows', used through the table of functions that it starts with. */
    private class Com(val at: Pointer) {
        fun call(place: Int, vararg args: Any?): Int = Function.getFunction(at.getPointer(0).getPointer(place * Native.POINTER_SIZE.toLong())).invokeInt(arrayOf(at, *args))
        fun must(place: Int, vararg args: Any?) { val r = call(place, *args); check(r >= 0) { "File window: function $place gave ${Integer.toHexString(r)}" } }
        fun release() { call(RELEASE) }
    }

    private fun show(ask: Ask, owner: Pointer?): File? {
        fun ole(name: String) = Function.getFunction("ole32", name)
        // 2: a window's kind of thread. 4: without a long outdated way of passing data.
        val began = ole("CoInitializeEx").invokeInt(arrayOf(null, 2 or 4))
        try {
            val made = PointerByReference()
            val r = ole("CoCreateInstance").invokeInt(arrayOf(guid(ask.window), null, 1, guid(FILE_DIALOG), made))
            check(r >= 0) { "No file window: ${Integer.toHexString(r)}" }
            val w = Com(made.value)
            try {
                w.must(SET_OPTIONS, ask.options or REAL_FILES)
                w.must(SET_TITLE, WString(ask.title))
                w.call(SET_CLIENT_GUID, guid(ask.remember))
                // Kept until the window has closed: Windows reads them from here.
                val texts = ask.kind?.let { listOf(it.label, it.endings, "All files", "*.*").map(::text) }
                val kinds = texts?.let { l -> Memory(l.size * Native.POINTER_SIZE.toLong()).also { m -> l.forEachIndexed { i, t -> m.setPointer(i * Native.POINTER_SIZE.toLong(), t) } } }
                if (kinds != null) w.must(SET_FILE_TYPES, 2, kinds)
                if (ask.name != null) { w.must(SET_FILE_NAME, WString(ask.name)); w.must(SET_DEFAULT_EXTENSION, WString("csv")) }
                val shown = w.call(SHOW, owner)
                if (shown == CANCELLED) return null
                check(shown >= 0) { "The file window didn't open: ${Integer.toHexString(shown)}" }
                val item = PointerByReference()
                w.must(GET_RESULT, item)
                val chosen = Com(item.value)
                try {
                    val path = PointerByReference()
                    chosen.must(GET_DISPLAY_NAME, FILE_PATH, path)
                    return File(path.value.getWideString(0)).also { ole("CoTaskMemFree").invokeVoid(arrayOf(path.value)) }
                } finally { chosen.release() }
            } finally { w.release() }
        } finally { if (began >= 0) ole("CoUninitialize").invokeVoid(emptyArray()) }
    }

    private fun text(t: String) = Memory((t.length + 1L) * Native.WCHAR_SIZE).apply { setWideString(0, t) }

    private fun guid(id: String) = Memory(16).apply { write(0, bytes(id), 0, 16) }

    /** An id the way Windows keeps it: the first three parts back to front, the rest as written. */
    fun bytes(id: String): ByteArray {
        val u = UUID.fromString(id)
        val b = ByteArray(16) { i -> ((if (i < 8) u.mostSignificantBits else u.leastSignificantBits) ushr (56 - 8 * (i % 8))).toByte() }
        return byteArrayOf(b[3], b[2], b[1], b[0], b[5], b[4], b[7], b[6]) + b.copyOfRange(8, 16)
    }
}
