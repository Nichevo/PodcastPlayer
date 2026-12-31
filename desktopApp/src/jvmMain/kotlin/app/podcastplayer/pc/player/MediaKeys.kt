package app.podcastplayer.pc.player

import app.podcastplayer.pc.AppFiles
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.EventQueue
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** What's on, for the keys and the mini player: whichever of the podcast, the book and the music was started last. */
data class OnNow(val who: Turn.Who, val title: String, val line: String, val playing: Boolean)

/**
 * The play, next and previous keys on the keyboard, also while another program is in front. Windows itself hands them
 * out: it's told what plays here, and gives the keys to the program that played last. So they leave a video in the
 * browser alone, or go to it. It shows the title next to the volume as well.
 */
class MediaKeys(private val now: () -> OnNow?, private val wanted: () -> Boolean = { true }, private val press: (Press) -> Unit) {
    enum class Press { PLAY, PAUSE, NEXT, PREVIOUS }

    /** Why the keys aren't had, for the log and the trial. */
    @Volatile var problem: String? = null
        private set
    @Volatile var ready = false
        private set
    @Volatile private var stopped = false

    /** [window]: the app's own, as Windows knows it. */
    fun start(window: Long) {
        if (!AppFiles.isWindows || window == 0L) return
        thread(name = "media keys", isDaemon = true) {
            try { run(Pointer(window)) } catch (e: Throwable) {
                problem = e.toString()
                runCatching { AppFiles.logFile.appendText("${Instant.now()} No media keys: $e\n") }
            }
            ready = false
        }
    }

    fun stop() { stopped = true }

    private fun run(window: Pointer) {
        // This thread may share Windows' objects with others: a key comes in on one of Windows' own.
        base("RoInitialize").invokeInt(arrayOf(1))
        val controls = text("Windows.Media.SystemMediaTransportControls") { name ->
            val factory = PointerByReference()
            ok(base("RoGetActivationFactory").invokeInt(arrayOf(name, Com.guid(FACTORY), factory)), "the media keys")
            Com(factory.value).use { it.get(6, window, Com.guid(CONTROLS)) }
        }
        val listener = Listener { b -> when (b) { 0 -> Press.PLAY; 1 -> Press.PAUSE; 6 -> Press.NEXT; 7 -> Press.PREVIOUS; else -> null }?.let(press) }
        kept += listener
        controls.must(32, listener.at, LongByReference())
        for (key in listOf(13, 17, 25, 27)) controls.must(key, yes)
        ready = true
        var shown: OnNow? = null
        var on = false
        while (!stopped) {
            val n = if (wanted()) now() else null
            if (n != shown || on != (n != null)) {
                controls.must(11, if (n != null) yes else no)
                if (n != null) {
                    if (n.title != shown?.title || n.line != shown?.line) say(controls, n)
                    controls.must(7, if (n.playing) 3 else 4)
                } else controls.must(7, 0)
                shown = n
                on = n != null
            }
            Thread.sleep(300)
        }
        controls.must(11, no)
        controls.release()
    }

    private fun say(controls: Com, n: OnNow) = controls.get(8).use { d ->
        d.must(7, 1)
        d.get(12).use { m ->
            text(n.title) { m.must(7, it) }
            text(n.line) { m.must(11, it) }
        }
        d.must(17)
    }

    /** An object for Windows to call when a key is pressed. */
    private class Listener(private val pressed: (Int) -> Unit) {
        private fun interface Ask : Callback { fun invoke(me: Pointer, id: Pointer, out: Pointer): Int }
        private fun interface Count : Callback { fun invoke(me: Pointer): Int }
        private fun interface Pressed : Callback { fun invoke(me: Pointer, sender: Pointer?, what: Pointer?): Int }

        private val ask = Ask { me, id, out ->
            val known = id.getByteArray(0, 16).let { b -> SIDES.any { it.contentEquals(b) } }
            out.setPointer(0, if (known) me else null)
            if (known) 0 else 0x80004002.toInt()
        }
        // It's there as long as the app is, so nobody has to count who uses it.
        private val count = Count { 2 }
        private val called = Pressed { _, _, what ->
            runCatching {
                val button = IntByReference()
                Com(what!!).must(6, button)
                pressed(button.value)
            }
            0
        }
        private val table = Memory(Native.POINTER_SIZE * 4L).apply {
            listOf(ask, count, count, called).forEachIndexed { i, c -> setPointer(i * Native.POINTER_SIZE.toLong(), CallbackReference.getFunctionPointer(c)) }
        }
        val at = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }
    }

    companion object {
        const val TRIAL = "--media-keys-trial"
        private const val FACTORY = "ddb0472d-c911-4a1f-86d9-dc3d71a95f5a"
        private const val CONTROLS = "99fa3ff4-1742-42a6-902e-087d41f965ec"
        /** What the listener is: an object, one that any thread may call, and a listener for these keys. */
        private val SIDES = listOf("00000000-0000-0000-c000-000000000046", "94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90", "0557e996-7b23-5bae-aa81-ea0d671143a4").map(Com::bytes)
        /** Windows holds on to these without Java knowing. */
        private val kept = CopyOnWriteArrayList<Any>()
        private val yes: Byte = 1
        private val no: Byte = 0

        private fun base(name: String): Function = Function.getFunction("combase", name)
        private fun ok(r: Int, what: String) = check(r >= 0) { "Windows gave ${Integer.toHexString(r)} for $what" }

        /** [s] as Windows' newer objects want it, for as long as [use] runs. */
        private fun <T> text(s: String, use: (Pointer?) -> T): T {
            val made = PointerByReference()
            ok(base("WindowsCreateString").invokeInt(arrayOf(WString(s), s.length, made)), "a text")
            return try { use(made.value) } finally { base("WindowsDeleteString").invokeInt(arrayOf(made.value)) }
        }

        /** For the trial on Windows: something seems to play, the keys are pressed, and what arrived is written to [to]. */
        fun trial(to: File) {
            val came = CopyOnWriteArrayList<String>()
            var playing = true
            val frame = java.awt.Frame("Media keys trial").apply { setSize(300, 200); isVisible = true }
            var window = 0L
            EventQueue.invokeAndWait { window = Pointer.nativeValue(Native.getComponentPointer(frame)) }
            val keys = MediaKeys({ OnNow(Turn.Who.PODCAST, "A trial", "The keys", playing) }) { came += it.name; if (it == Press.PAUSE) playing = false; if (it == Press.PLAY) playing = true }
            keys.start(window)
            for (i in 0 until 50) { if (keys.ready || keys.problem != null) break; Thread.sleep(200) }
            Thread.sleep(3_000)
            val key = Function.getFunction("user32", "keybd_event")
            for (code in listOf(0xB3, 0xB0, 0xB1, 0xB3)) {
                key.invokeVoid(arrayOf(code.toByte(), 0.toByte(), 1, Pointer.NULL))
                key.invokeVoid(arrayOf(code.toByte(), 0.toByte(), 1 or 2, Pointer.NULL))
                Thread.sleep(1_500)
            }
            to.writeText("ready ${keys.ready}\n${came.joinToString(" ")}\n${keys.problem ?: "no problem"}\n")
            Runtime.getRuntime().halt(0)
        }
    }
}
