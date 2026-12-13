package app.podcastplayer

import android.app.Application
import app.podcastplayer.data.AppDatabase
import app.podcastplayer.data.Repository
import app.podcastplayer.data.SettingsStore
import app.podcastplayer.download.Downloads
import app.podcastplayer.export.Exports
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.podcastplayer.playback.PlayerConnection

class PodcastApp : Application() {
    /** For short app-wide jobs that shouldn't be tied to a screen. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var repository: Repository
        private set
    lateinit var player: PlayerConnection
        private set

    override fun onCreate() {
        super.onCreate()
        repository = Repository(this, AppDatabase.build(this), SettingsStore(this))
        player = PlayerConnection(this)
        Downloads.schedulePeriodicSync(this)
        appScope.launch { Exports.schedule(this@PodcastApp, repository.settings.current().export) }
    }
}
