package app.podcastplayer

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.podcastplayer.export.PhoneSync
import app.podcastplayer.ui.AppRoot
import app.podcastplayer.ui.theme.PodcastPlayerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Text shared into the app (a feed or podcast link), shown on the Add screen. */
    private val sharedText = mutableStateOf<String?>(null)
    /** A screen to open, from a widget or notification: [OPEN_PLAYER] or "episode/<id>". */
    private val openRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        (application as PodcastApp).player.connect()
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
            .launch(Manifest.permission.POST_NOTIFICATIONS)
        // Up Next and your place follow the PC while the app is on screen.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { PhoneSync.whileOpen(applicationContext) } }
        // Only for a fresh start: the same intent comes again when the activity is rebuilt (theme change, app restored).
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            PodcastPlayerTheme {
                AppRoot(
                    sharedText = sharedText.value,
                    onSharedTextConsumed = { sharedText.value = null },
                    openRoute = openRoute.value,
                    onOpenRouteConsumed = { openRoute.value = null },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as PodcastApp).updates.resumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_OPEN)?.let { openRoute.value = it; intent.removeExtra(EXTRA_OPEN) }
        when (intent?.action) {
            Intent.ACTION_SEND -> sharedText.value = intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> sharedText.value = intent.dataString
        }
    }

    companion object {
        const val EXTRA_OPEN = "app.podcastplayer.OPEN"
        const val OPEN_PLAYER = "player"
        fun episodeRoute(id: Long) = "episode/$id"
    }
}
