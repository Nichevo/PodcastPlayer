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
        repairImportedPlayedOnce()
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
