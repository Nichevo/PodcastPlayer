package app.podcastplayer.download

import app.podcastplayer.diagnostics.CrashLog
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.podcastplayer.PodcastApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile: tap to pause automatic downloads until you tap it again
 * (for plane or hotel Wi-Fi). "Get now" on an episode still downloads while paused.
 * Long-press opens the app.
 */
class DownloadPauseTileService : TileService() {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CrashLog.handler("download tile"))
    private val app get() = applicationContext as PodcastApp

    override fun onStartListening() {
        super.onStartListening()
        scope.launch { render() }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            // Run in the app scope so the change completes even if the tile is unbound meanwhile.
            app.appScope.launch { DownloadPause.toggle(app) }.join()
            render()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun render() {
        val tile = qsTile ?: return
        val d = app.repository.settings.current().download
        val paused = d.autoPaused(System.currentTimeMillis())
        tile.state = if (paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Pause downloads"
        tile.subtitle = if (paused) DownloadPause.untilLabel(this, d.autoPausedUntil)
            .replace("until you turn them back on", "Paused").replaceFirstChar { it.uppercase() }
        else "Off"
        tile.stateDescription = if (paused) "Automatic downloads paused" else "Automatic downloads on"
        tile.updateTile()
    }
}
