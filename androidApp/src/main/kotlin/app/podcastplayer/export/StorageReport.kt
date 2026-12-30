package app.podcastplayer.export

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.sync.PhoneStorage
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.Repository
import app.podcastplayer.books.PhoneBooks
import app.podcastplayer.music.PhoneMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What podcasts, audiobooks and music take on the phone, for Settings and for the PC. */
object StorageReport {
    suspend fun of(app: PodcastApp): PhoneStorage = of(app, app.repository, app.books.apply { ready() }.data.value, app.music.apply { ready() }.data.value)

    suspend fun of(context: Context, repo: Repository, books: PhoneBooks, music: PhoneMusic): PhoneStorage = withContext(Dispatchers.IO) {
        val titles = repo.db.podcasts().observeAllWithCounts().first().associate { it.podcast.id to it.podcast.title }
        val shows = repo.db.episodes().storageRows().filter { it.downloadState == DownloadState.DONE && it.downloadedBytes > 0 }
            .groupBy { it.podcastId }.map { (id, e) -> PhoneStorage.Show(titles[id].orEmpty(), e.sumOf { it.downloadedBytes }, e.size) }.sortedByDescending { it.bytes }
        val here = books.books.filter { it.id in books.have }
        val podcasts = shows.sumOf { it.bytes }
        val inBooks = here.sumOf { it.bytes }
        val whole = runCatching {
            context.getSystemService(StorageStatsManager::class.java).queryStatsForPackage(StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle()).let { it.appBytes + it.dataBytes }
        }.getOrDefault(0)
        val disk = StatFs(repo.episodesDir().path)
        val d = repo.settings.current().download
        PhoneStorage(
            podcasts = podcasts, books = inBooks, music = music.usedBytes, other = (whole - podcasts - inBooks - music.usedBytes).coerceAtLeast(0),
            shows = shows, bookCount = here.size, songCount = music.have.size, free = disk.availableBytes, size = disk.totalBytes,
            podcastCap = d.storageCapBytes, keepFree = d.minFreeBytes,
        )
    }

    @Volatile private var last: PhoneStorage? = null

    /** Tells the PC, if there's something new to tell. */
    suspend fun share(app: PodcastApp, target: DropboxTarget) {
        val now = of(app)
        if (!now.tells(last)) return
        target.write(PhoneStorage.FILE, now.copy(writtenAt = System.currentTimeMillis()).toJson().toByteArray())
        last = now
    }
}
