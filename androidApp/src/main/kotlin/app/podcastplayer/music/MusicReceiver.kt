package app.podcastplayer.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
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
import app.podcastplayer.books.PcLink
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.diagnostics.CrashLog
import app.podcastplayer.export.DropboxTarget
import app.podcastplayer.export.PhoneSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Fetches the songs that were sent to the phone straight from the PC over the home network, one after another. */
class MusicReceiver(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext as PodcastApp
    private val music get() = app.music

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        CrashLog.during("receiving music") {
            music.ready()
            var away: String? = null
            var stuck: String? = null
            var idle = 0
            try {
                val spare = app.repository.settings.current().download.minFreeBytes
                val pc = PcLink.reach(music.server)
                pictures(pc)
                lyrics(pc)
                while (idle < 8) {
                    val got = round(pc, spare)
                    if (music.data.value.missing.isEmpty()) break
                    // The rest is still being made ready on the PC: ask again in a while.
                    idle = if (got > 0) 0 else idle + 1
                    if (got == 0) { music.coming(null, "The PC is getting them ready"); delay(15_000L * idle) }
                    sync()
                }
                lyrics(pc)
                parts(pc, spare)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PcLink.Stuck) {
                stuck = e.message
            } catch (e: IOException) {
                Log.w("Music", "Couldn't fetch", e)
                away = (e as? PcLink.Away)?.message ?: PcLink.LOST
            }
            music.coming(null, if (music.data.value.missing.isEmpty()) null else away ?: stuck ?: "The PC is getting them ready")
            music.tidy()
            // Tell the PC what's here, or fetch where it is now.
            sync()
            when {
                away == null -> Result.success()
                // After that, the half-hourly sync starts it again.
                runAttemptCount < 8 -> Result.retry()
                else -> Result.failure()
            }
        }
    }

    /** Everything that can be fetched now. */
    private suspend fun round(pc: PcLink, spare: Long): Int {
        var got = 0
        val skip = HashSet<String>()
        while (true) {
            val d = music.data.value
            val id = d.missing.firstOrNull { it in d.ready && it !in skip } ?: return got
            val s = d.ready.getValue(id)
            if (StatFs(music.folder.path).availableBytes - s.bytes < spare) throw PcLink.Stuck("Not enough free space on the phone")
            music.coming(id)
            val left = d.missing.size
            runCatching { setForeground(notice(d.byId[id]?.title ?: "Music", if (left == 1) "Coming from the PC" else "Coming from the PC, $left to go")) }
            try {
                pc.fetch(MusicFiles.song(id), music.part(id), s.bytes, wanted = { id in music.data.value.wanted })
                music.arrived(id, s.ext)
                if (++got % 10 == 0) { pictures(pc); sync() }
            } catch (_: PcLink.Unwanted) {
                music.part(id).delete()
            } catch (e: PcLink.Away) {
                // Only this one isn't there yet, or not any more.
                skip += id
            }
        }
    }

    /** The parts of songs, once the songs themselves are here: they're large. */
    private suspend fun parts(pc: PcLink, spare: Long) {
        val skip = HashSet<String>()
        while (true) {
            val d = music.data.value
            val id = d.partsMissing.firstOrNull { it !in skip } ?: return
            val s = d.partsReady.getValue(id)
            if (StatFs(music.folder.path).availableBytes - s.bytes < spare) throw PcLink.Stuck("Not enough free space on the phone")
            runCatching { setForeground(notice(d.byId[id]?.title ?: "Music", "Its vocals and drums, coming from the PC")) }
            try {
                pc.fetch(MusicFiles.parts(id), music.partsPart(id), s.bytes, wanted = { id in music.data.value.partsWanted })
                music.partsArrived(id)
            } catch (_: PcLink.Unwanted) {
                music.partsPart(id).delete()
            } catch (_: PcLink.Away) {
                skip += id
            }
        }
    }

    private suspend fun pictures(pc: PcLink) {
        for (album in music.picturesMissing()) {
            val to = music.coverFile(album)
            val part = File(to.path + ".part")
            try {
                pc.fetch(MusicFiles.cover(album), part, null)
                part.renameTo(to)
                music.pictureCame()
            } catch (_: PcLink.Away) {
                part.delete()
            }
        }
    }

    private suspend fun lyrics(pc: PcLink) {
        val came = HashMap<String, String>()
        try {
            for ((id, name) in music.lyricsMissing()) {
                try {
                    pc.fetch(MusicFiles.lyrics(id), music.lyricsPart(id), null)
                    came[id] = name
                } catch (_: PcLink.Away) {
                    // They're others by now, or gone: the next exchange says so.
                    music.lyricsPart(id).delete()
                }
                if (came.size >= 25) { music.lyricsCame(came); came.clear() }
            }
        } finally {
            music.lyricsCame(came)
        }
    }

    private suspend fun sync() {
        try {
            app.syncMusic()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Music", "Couldn't sync", e)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = notice("Music", "Coming from the PC")

    private fun notice(title: String, text: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, applicationContext.getString(R.string.notification_channel_downloads), NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return ForegroundInfo(id.hashCode(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val WORK = "music"
        /** The same channel as episode downloads. */
        private const val CHANNEL = "downloads"

        /** [again]: don't wait for the next try, start now. */
        fun start(context: Context, again: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<MusicReceiver>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (again) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        }
    }
}

/** Shares the music with the PC now, if the phone syncs with it at all. */
suspend fun PodcastApp.syncMusic() {
    val s = repository.settings.current().export
    if (PhoneSync.enabled(s)) music.sync(DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken))
}
