package app.podcastplayer

import android.app.Application
import app.podcastplayer.data.AppDatabase
import app.podcastplayer.data.Repository
import app.podcastplayer.data.SettingsStore
import app.podcastplayer.download.Downloads
import app.podcastplayer.playback.PlayerConnection

class PodcastApp : Application() {
    lateinit var repository: Repository
        private set
    lateinit var player: PlayerConnection
        private set

    override fun onCreate() {
        super.onCreate()
        repository = Repository(this, AppDatabase.build(this), SettingsStore(this))
        player = PlayerConnection(this)
        Downloads.schedulePeriodicSync(this)
    }
}
