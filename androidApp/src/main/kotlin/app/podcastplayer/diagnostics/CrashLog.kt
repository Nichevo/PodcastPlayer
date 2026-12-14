package app.podcastplayer.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.podcastplayer.BuildConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps a record of why the app stopped, so a crash on the phone can be diagnosed without a computer:
 * - Java/Kotlin crashes: the stack trace, written just before the process dies.
 * - Errors caught in background jobs that would otherwise have closed the app.
 * - Android's own record of past exits (crash, native crash, out of memory, "not responding").
 * Settings shows it, with a button to share it. Nothing leaves the phone unless shared.
 */
object CrashLog {
    private const val TAG = "CrashLog"
    private const val DIR = "crashes"
    private const val KEEP = 8
    private const val PREFS = "crash_log"
    private const val KEY_SEEN_UNTIL = "seen_until"

    private lateinit var appContext: Context

    /** Call first thing in Application.onCreate. */
    fun install(context: Context) {
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write("crash", "Crash on thread \"${thread.name}\"", error) }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * For long-lived scopes: an error in one background job is recorded instead of closing the app.
     * Cancellation never reaches a handler, so this only sees real failures.
     */
    fun handler(where: String) = CoroutineExceptionHandler { _, error -> caught(where, error) }

    /** Records an error that was handled but shouldn't have happened. */
    fun caught(where: String, error: Throwable) {
        Log.e(TAG, "Caught in $where", error)
        if (::appContext.isInitialized) runCatching { write("caught", "Error caught in $where (the app kept running)", error) }
    }

    // ---------- What the app is doing, for Android's exit record ----------

    private val running = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Counts a kind of work (e.g. "download") as running until [block] ends. The counts are handed
     * to Android, which returns them with the record of how the process ended, so a report shows
     * what was going on when the app was killed.
     */
    inline fun <T> during(what: String, block: () -> T): T {
        started(what)
        try {
            return block()
        } finally {
            stopped(what)
        }
    }

    fun started(what: String) { running.merge(what, 1, Int::plus); publishState() }
    fun stopped(what: String) { running.computeIfPresent(what) { _, n -> (n - 1).takeIf { it > 0 } }; publishState() }

    /** Sets a yes/no state, e.g. "playing". */
    fun set(what: String, on: Boolean) {
        if (on) running[what] = 1 else running.remove(what)
        publishState()
    }

    private fun publishState() {
        if (!::appContext.isInitialized) return
        val rt = Runtime.getRuntime()
        val heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val text = (running.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" } + " heap=${heapMb}MB").trim()
        runCatching {
            appContext.getSystemService(ActivityManager::class.java)
                ?.setProcessStateSummary(text.encodeToByteArray().copyOf(minOf(128, text.length)))
        }
    }

    private fun dir(context: Context) = File(context.filesDir, DIR).apply { mkdirs() }

    private fun write(kind: String, title: String, error: Throwable) {
        val now = System.currentTimeMillis()
        val text = buildString {
            appendLine("$title, ${stamp(now)}")
            appendLine(trace(error))
        }
        File(dir(appContext), "$kind-$now.txt").writeText(text.take(64 * 1024))
        dir(appContext).listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
    }

    private fun trace(error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(ms))

    /** Android's record of recent exits that weren't the user's or the system's normal doing. */
    private fun unexpectedExits(context: Context): List<ApplicationExitInfo> {
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 16) }.getOrDefault(emptyList())
            .filter { it.reason in UNEXPECTED }
            // Being closed for memory or by a signal is normal for an app in the background.
            .filter { it.reason in ALWAYS || it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE }
    }

    private val ALWAYS = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
    )

    private val UNEXPECTED = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_FREEZER,
    )

    private fun reasonName(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "closed by Android for memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "too much CPU or battery"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_FREEZER -> "frozen too long"
        else -> "reason $reason"
    }

    private fun importanceName(importance: Int) = when {
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "on screen"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "playing or downloading in the background"
        else -> "in the background"
    }

    private fun files(context: Context) =
        dir(context).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** The newest time of anything in the report, to tell whether there's something new since it was last looked at. */
    private fun newest(context: Context): Long = maxOf(
        files(context).maxOfOrNull { it.lastModified() } ?: 0L,
        unexpectedExits(context).maxOfOrNull { it.timestamp } ?: 0L,
    )

    /** True when the app stopped unexpectedly, or caught an error, since the report was last opened. */
    fun hasNew(context: Context): Boolean {
        val seen = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_SEEN_UNTIL, 0L)
        return newest(context) > seen
    }

    fun markSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_SEEN_UNTIL, newest(context)).apply()
    }

    fun isEmpty(context: Context) = files(context).isEmpty() && unexpectedExits(context).isEmpty()

    fun clear(context: Context) {
        files(context).forEach { it.delete() }
        markSeen(context)
    }

    /** Everything recorded, newest first, as plain text to read or share. */
    fun report(context: Context): String = buildString {
        appendLine("PodcastPlayer ${BuildConfig.VERSION_NAME} on Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine()
        val exits = unexpectedExits(context)
        if (exits.isNotEmpty()) {
            appendLine("== Times the app stopped (Android's record) ==")
            for (e in exits) {
                append("${stamp(e.timestamp)}: ${reasonName(e.reason)}, ${importanceName(e.importance)}")
                e.description?.takeIf { it.isNotBlank() }?.let { append(" — $it") }
                appendLine()
                append("  memory: ${e.pss / 1024} MB PSS, ${e.rss / 1024} MB RSS")
                appendLine()
                e.processStateSummary?.takeIf { it.isNotEmpty() }?.let { appendLine("  running: ${it.decodeToString()}") }
                if (e.reason == ApplicationExitInfo.REASON_ANR || e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    val trace = runCatching {
                        e.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().take(80).joinToString("\n") }
                    }.getOrNull()
                    if (!trace.isNullOrBlank()) appendLine(trace.prependIndent("    "))
                }
            }
            appendLine()
        }
        val saved = files(context)
        if (saved.isNotEmpty()) {
            appendLine("== Errors recorded by the app ==")
            for (f in saved) {
                appendLine(runCatching { f.readText() }.getOrDefault(""))
            }
        }
        if (exits.isEmpty() && saved.isEmpty()) appendLine("Nothing recorded.")
    }.take(200 * 1024)

    fun shareIntent(context: Context): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "PodcastPlayer crash report")
                .putExtra(Intent.EXTRA_TEXT, report(context)),
            "Share crash report",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
