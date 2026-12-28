package app.podcastplayer.books

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.StatFs
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookAuth
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.data.Http
import app.podcastplayer.diagnostics.CrashLog
import app.podcastplayer.export.DropboxTarget
import app.podcastplayer.export.PhoneSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches the books that were sent to the phone, straight from the PC over the home network. What
 * has come in stays, so a book that was cut off carries on where it stopped.
 */
class BookReceiver(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext as PodcastApp
    private val books get() = app.books

    /** The PC isn't there: worth another try later. */
    private class Away(message: String) : IOException(message)

    /** Trying again by itself won't help. */
    private class Stuck(message: String) : IOException(message)

    /** It was cancelled while it came in. */
    private class Unwanted : IOException()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        CrashLog.during("receiving books") {
            books.ready()
            val stuck = HashSet<String>()
            var away: String? = null
            var got = false
            while (away == null) {
                val b = books.missing.firstOrNull { it.id !in stuck } ?: break
                try {
                    if (books.data.value.coming[b.id] == null) books.coming(b.id, Incoming(0f))
                    receive(b)
                    cover(b)
                    books.arrived(b.id)
                    got = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Unwanted) {
                    books.coming(b.id, null)
                    books.folder(b.id).deleteRecursively()
                } catch (e: Stuck) {
                    stuck += b.id
                    books.coming(b.id, Incoming(fraction(b), e.message))
                } catch (e: IOException) {
                    Log.w("Books", "Couldn't fetch", e)
                    away = (e as? Away)?.message ?: "The connection to the PC was lost. Trying again."
                }
            }
            away?.let { why -> books.missing.filter { it.id !in stuck }.forEach { books.coming(it.id, Incoming(fraction(it), why)) } }
            // Tell the PC what's here, or fetch where it is now.
            if (got || away != null) sync()
            when {
                away == null -> Result.success()
                // After that, the half-hourly sync starts it again.
                runAttemptCount < 8 -> Result.retry()
                else -> Result.failure()
            }
        }
    }

    private suspend fun sync() {
        try {
            app.syncBooks()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Books", "Couldn't sync", e)
        }
    }

    private fun part(b: Book, i: Int) = File(books.file(b, i).path + ".part")
    private fun received(b: Book): Long = b.parts.indices.sumOf { i -> maxOf(books.file(b, i).length(), part(b, i).length()) }
    private fun fraction(b: Book) = (received(b).toFloat() / b.bytes.coerceAtLeast(1)).coerceIn(0f, 1f)

    private suspend fun receive(b: Book) {
        val folder = books.folder(b.id).apply { mkdirs() }
        val spare = app.repository.settings.current().download.minFreeBytes
        if (StatFs(folder.path).availableBytes - (b.bytes - received(b)) < spare) throw Stuck("Not enough free space on the phone")
        val server = books.server ?: throw Away("Waiting for the PC. PodcastPlayer has to be running there.")
        runCatching { setForeground(notice(b.title, fraction(b))) }
        val address = reach(server)
        for (i in b.parts.indices) {
            if (books.file(b, i).length() == b.parts[i].bytes) continue
            part(b, i, "http://$address:${server.port}", server.secret)
        }
    }

    /** The address the PC answers on: it can have more than one. */
    private suspend fun reach(server: BookServerInfo): String {
        for (a in server.addresses) {
            currentCoroutineContext().ensureActive()
            // Any answer will do; unsigned, it's "no".
            val ok = runCatching { probe.newCall(Request.Builder().url("http://$a:${server.port}/").build()).execute().use { it.code == 403 } }.getOrDefault(false)
            if (ok) return a
        }
        throw Away("Can't reach the PC. Both need to be on the same Wi-Fi, with PodcastPlayer running on the PC.")
    }

    private suspend fun part(b: Book, i: Int, base: String, secret: String) {
        val size = b.parts[i].bytes
        val part = part(b, i)
        if (part.length() > size) part.delete()
        val have = part.length()
        if (have < size) {
            val path = "/book/${b.id}/$i"
            val range = if (have > 0) "bytes=$have-" else null
            val time = System.currentTimeMillis().toString()
            val req = Request.Builder().url(base + path)
                .header(BookAuth.TIME, time)
                .header(BookAuth.SIGN, BookAuth.sign(secret, path, time, range))
                .apply { range?.let { header("Range", it) } }
                .build()
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200, 206 -> {}
                    403 -> throw Stuck("The PC refused. Check that the clocks of the phone and the PC are right.")
                    404 -> throw Away("Waiting for the PC to get this book ready")
                    else -> throw IOException("HTTP ${resp.code}")
                }
                val from = if (resp.code == 206) have else 0
                val length = resp.body.contentLength()
                if (length >= 0 && from + length != size) {
                    part.delete()
                    throw Away("This book was changed on the PC. Waiting for its new details.")
                }
                val before = received(b) - have
                var at = from
                var told = 0L
                FileOutputStream(part, resp.code == 206).use { out ->
                    resp.body.byteStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (!books.data.value.wanted(b.id)) throw Unwanted()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            at += n
                            val now = System.currentTimeMillis()
                            if (now - told > 1000) {
                                told = now
                                val f = ((before + at).toFloat() / b.bytes.coerceAtLeast(1)).coerceIn(0f, 1f)
                                books.coming(b.id, Incoming(f))
                                runCatching { setForeground(notice(b.title, f)) }
                            }
                        }
                    }
                }
            }
            if (part.length() != size) throw IOException("It ended early")
        }
        if (!part.renameTo(books.file(b, i))) throw Stuck("Couldn't save the book")
    }

    /** The book's own picture, larger than the PC's list has it. */
    private fun cover(b: Book) {
        runCatching {
            val r = MediaMetadataRetriever()
            val bytes = try {
                r.setDataSource(books.file(b, 0).path)
                r.embeddedPicture
            } finally {
                r.release()
            } ?: return
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            var sample = 1
            while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= 700) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
            val f = books.largeCover(b.id)
            val part = File(f.path + ".part")
            part.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            part.renameTo(f)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = notice("Audiobook", 0f)

    private fun notice(title: String, fraction: Float): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, applicationContext.getString(R.string.notification_channel_downloads), NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("Coming from the PC")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, (fraction * 100).toInt(), fraction <= 0f)
            .build()
        return ForegroundInfo(id.hashCode(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val WORK = "books"
        /** The same channel as episode downloads. */
        private const val CHANNEL = "downloads"
        private val client: OkHttpClient = Http.downloadClient.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        private val probe: OkHttpClient = client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

        /** [again]: don't wait for the next try, start now. */
        fun start(context: Context, again: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<BookReceiver>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (again) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        }
    }
}

/** Shares books with the PC now, if the phone syncs with it at all. */
suspend fun PodcastApp.syncBooks() {
    val s = repository.settings.current().export
    if (PhoneSync.enabled(s)) books.sync(DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken))
}
