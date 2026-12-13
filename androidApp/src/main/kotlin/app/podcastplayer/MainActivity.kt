package app.podcastplayer

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import app.podcastplayer.ui.AppRoot
import app.podcastplayer.ui.theme.PodcastPlayerTheme

class MainActivity : ComponentActivity() {
    /** Text shared into the app (a feed or podcast link), shown on the Add screen. */
    private val sharedText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        (application as PodcastApp).player.connect()
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
            .launch(Manifest.permission.POST_NOTIFICATIONS)
        handleIntent(intent)
        setContent {
            PodcastPlayerTheme {
                AppRoot(sharedText = sharedText.value, onSharedTextConsumed = { sharedText.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> sharedText.value = intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> sharedText.value = intent.dataString
        }
    }
}
