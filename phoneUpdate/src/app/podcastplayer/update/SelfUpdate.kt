package app.podcastplayer.update

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published version. [code] is its versionCode, [what] is what's new in one line. */
data class AppUpdate(val code: Long, val what: String, val url: String, val size: Long, val sha256: String)

/**
 * Looks for, fetches and installs newer versions of this app from its GitHub releases.
 * [file] matches the APK's name and has the versionCode as its first group.
 * check() and download() block: call them on Dispatchers.IO.
 */
class SelfUpdate(
    private val context: Context,
    private val repo: String,
    private val file: Regex,
    private val api: String = "https://api.github.com",
    private val site: String = "https://github.com",
) {
    private val dir = File(context.cacheDir, "update")
    private val installed: Long get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** The newest version, or null if this is it. */
    fun check(): AppUpdate? {
        val c = open("$api/repos/$repo/releases?per_page=60")
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return newest(c.inputStream.bufferedReader().use { it.readText() })?.takeIf { it.code > installed }
        } finally { c.disconnect() }
    }

    internal fun newest(json: String): AppUpdate? {
        val releases = JSONArray(json)
        val found = ArrayList<AppUpdate>()
        for (i in 0 until releases.length()) {
            val r = releases.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val files = r.optJSONArray("assets") ?: continue
            for (j in 0 until files.length()) {
                val f = files.getJSONObject(j)
                val code = file.matchEntire(f.optString("name"))?.groupValues?.get(1)?.toLongOrNull() ?: continue
                val url = f.optString("browser_download_url")
                val sha = f.optString("digest").removePrefix("sha256:").lowercase()
                val size = f.optLong("size")
                // Only this project's own files, and only with a checksum to compare with.
                if (!url.startsWith("$site/$repo/releases/download/", ignoreCase = true) || ".." in url) continue
                if (!Regex("[0-9a-f]{64}").matches(sha) || size <= 0) continue
                found += AppUpdate(code, r.optString("body").lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "Small fixes", url, size, sha)
            }
        }
        return found.maxByOrNull { it.code }
    }

    /** Fetches the APK, going on where an earlier try stopped, and keeps it only if it's right. */
    fun download(u: AppUpdate, progress: (Long) -> Unit = {}): File {
        dir.mkdirs()
        val done = File(dir, "${u.code}.apk")
        val part = File(dir, "${u.code}.part")
        dir.listFiles()?.forEach { if (it != done && it != part) it.delete() }
        if (done.exists() && sha256(done) == u.sha256) return done
        if (part.length() >= u.size) part.delete()
        val have = part.length()
        val c = open(u.url)
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        try {
            val more = c.responseCode == 206
            if (!more && c.responseCode != 200) throw IOException("The download answered ${c.responseCode}")
            var at = if (more) have else 0
            FileOutputStream(part, more).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        at += n
                        if (at > u.size) { part.delete(); throw IOException("The file is bigger than the one that was published") }
                        out.write(buf, 0, n)
                        progress(at)
                    }
                }
            }
        } finally { c.disconnect() }
        if (part.length() < u.size) throw IOException("The connection was cut off")
        if (sha256(part) != u.sha256) { part.delete(); throw IOException("The file isn't the one that was published") }
        done.delete()
        if (!part.renameTo(done)) throw IOException("Couldn't keep the download")
        return done
    }

    /** Null if [apk] can be installed over this app, else why not. Android checks this too, but says less. */
    fun problem(apk: File): String? {
        val pm = context.packageManager
        val new = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return "The file can't be read as an app"
        val now = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        return when {
            new.packageName != context.packageName -> "It's a different app"
            new.longVersionCode <= now.longVersionCode -> "It isn't newer"
            signers(new).isEmpty() || signers(new) != signers(now) -> "It's signed with another key"
            else -> null
        }
    }

    /** False until the user allows this app to install apps. [askPermission] opens that page. */
    fun allowed(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun askPermission(from: Activity) =
        from.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))

    /** Call when the user taps Update, with the app on screen. Save everything first: Android closes the app. */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("app.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                // Android adds its answer to the intent, so it has to be mutable, and so it names the receiver.
                val answer = Intent(context, InstallAnswer::class.java).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(context, id, answer, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "PodcastPlayer")
    }

    private fun signers(p: PackageInfo): Set<String> =
        p.signingInfo?.apkContentsSigners.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(128 * 1024)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/** Android's answer to an install. */
class InstallAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // The first update always comes here, and later ones can: show Android's own question.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // Seldom seen: the app is closed by then. Updated below is the sure sign.
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> onProblem?.invoke("The update was cancelled")
            else -> onProblem?.invoke(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "The update didn't install")
        }
    }

    companion object { /** Set by the screen that shows the update. */ var onProblem: ((String) -> Unit)? = null }
}

/** Runs in the new version, right after it replaced the old one. */
class Updated : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        File(context.cacheDir, "update").deleteRecursively()
        // Android doesn't let an app open itself from here.
        val nm = context.getSystemService(NotificationManager::class.java)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            NOTIFICATION,
            Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Updated").setContentText("Tap to open the new version.")
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build(),
        )
    }

    companion object {
        private const val CHANNEL = "updates"
        const val NOTIFICATION = 43_000
    }
}
