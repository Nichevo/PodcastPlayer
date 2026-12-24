package app.podcastplayer.pc

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/**
 * Lets only one copy of the app run. A second one, opened from the Start menu while the first sits
 * in the tray, would play, transcribe and save the same episodes alongside it, each overwriting the
 * other's files. It asks the first one to show its window instead, and ends.
 */
object OnlyCopy {
    private val showFile = File(AppFiles.dir, "show-window")
    /** Held for as long as the app runs; Windows lets go of it however the app ends. */
    private var lock: FileLock? = null

    /** True if this is the only copy, which may start. Otherwise the one that's running shows its window. */
    fun claim(): Boolean {
        try {
            val file = FileChannel.open(File(AppFiles.dir, "app.lock").toPath(), CREATE, WRITE)
            lock = file.tryLock()
            if (lock == null) showFile.writeText("")
            // The other copy takes the request away when it shows itself. While the request lies there,
            // that copy may be on its way out (Quit, then opened again at once): then this one starts after it.
            val until = System.currentTimeMillis() + 10_000
            while (lock == null && showFile.exists() && System.currentTimeMillis() < until) {
                Thread.sleep(200)
                lock = file.tryLock()
            }
        } catch (e: IOException) {
            return true // Better two copies than none.
        }
        if (lock == null) return false
        showFile.delete()
        return true
    }

    /** True once after another copy was started: time to show the window. */
    fun askedToShow(): Boolean = showFile.exists() && showFile.delete()
}
