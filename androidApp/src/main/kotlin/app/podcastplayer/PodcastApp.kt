package app.podcastplayer

import android.app.Application
import app.podcastplayer.books.BookStore
import app.podcastplayer.data.AppDatabase
import app.podcastplayer.diagnostics.CrashLog
import app.podcastplayer.data.Repository
import app.podcastplayer.data.SettingsStore
import app.podcastplayer.download.Downloads
import app.podcastplayer.download.SoundWorker
import app.podcastplayer.export.Exports
import app.podcastplayer.export.PhoneSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import app.podcastplayer.widget.PlayerWidgets
import app.podcastplayer.playback.PlayerConnection
import app.podcastplayer.music.BetweenPodcasts
import app.podcastplayer.music.MusicStore
import app.podcastplayer.update.AppUpdates

class PodcastApp : Application() {
    /** For short app-wide jobs that shouldn't be tied to a screen. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CrashLog.handler("app"))

    lateinit var repository: Repository
        private set
    lateinit var player: PlayerConnection
        private set
    lateinit var books: BookStore
        private set
    lateinit var music: MusicStore
        private set
    lateinit var between: BetweenPodcasts
        private set

    lateinit var updates: AppUpdates
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        repository = Repository(this, AppDatabase.build(this), SettingsStore(this))
        player = PlayerConnection(this)
        books = BookStore(this, appScope)
        music = MusicStore(this, appScope)
        between = BetweenPodcasts(music, repository, appScope).also { it.start() }
        updates = AppUpdates(this, appScope, Regex("""podcastplayer-(\d+)\.apk"""), possible = !BuildConfig.DEBUG)
        Downloads.schedulePeriodicSync(this)
        appScope.launch { Exports.schedule(this@PodcastApp, repository.settings.current().export) }
        repairImportedPlayedOnce()
        // Keep the widgets' Up Next list current while the app is open.
        appScope.launch {
            repository.db.queue().observeIds().distinctUntilChanged().drop(1).collect { PlayerWidgets.requestUpdate(this@PodcastApp) }
        }
        // When Up Next changed here, for the sync with the PC: the newer change wins.
        appScope.launch {
            repository.db.queue().observeIds().distinctUntilChanged().drop(1).collect { PhoneSync.upNextChanged(this@PodcastApp, it) }
        }
        // Sound and voices for the top of Up Next, at the start and whenever its first episodes change.
        appScope.launch {
            repository.db.queue().observeIds().map { it.take(5) }.distinctUntilChanged().collect { SoundWorker.schedule(this@PodcastApp) }
        }
    }

    /** Earlier versions marked an imported back catalogue played; undo that once. */
    private fun repairImportedPlayedOnce() {
        val prefs = getSharedPreferences("maintenance", MODE_PRIVATE)
        if (prefs.getBoolean(KEY_IMPORT_PLAYED_FIXED, false)) return
        appScope.launch {
            runCatching { repository.repairImportedPlayed() }
                .onSuccess { prefs.edit().putBoolean(KEY_IMPORT_PLAYED_FIXED, true).apply() }
        }
    }

    private companion object {
        const val KEY_IMPORT_PLAYED_FIXED = "import_played_fixed_v1"
    }
}
