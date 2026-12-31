package app.podcastplayer.books

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.podcastplayer.books.ui.AddSheet
import app.podcastplayer.books.ui.BooksRoot
import app.podcastplayer.books.ui.BooksTheme
import app.podcastplayer.books.ui.Start
import app.podcastplayer.core.books.SharedBook
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private val start = mutableStateOf<Start?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as BooksApp
        // Only for a fresh start: the same intent comes again when the activity is rebuilt.
        if (savedInstanceState == null) handle(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    app.store.sync(applicationContext)
                    // The PC looks every minute: with something on its way there, so does the phone.
                    withTimeoutOrNull(if (app.store.waiting.value.isNotEmpty() || app.store.books.coming.value.isNotEmpty() || !app.store.hasLibrary) 40_000L else 5 * 60_000L) { app.changed.receive() }?.let { delay(1_500) }
                }
            }
        }
        setContent { BooksTheme { BooksRoot(app.store, start.value, onStarted = { start.value = null }) } }
    }

    override fun onResume() {
        super.onResume()
        (application as BooksApp).updates.resumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        start.value = when (intent?.action) { "app.podcastplayer.books.SCAN" -> Start.SCAN; "app.podcastplayer.books.CHECK" -> Start.CHECK; else -> return }
    }
}

/** A book shared from another app: a sheet over it says if you have it, and puts it on Read next. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val shared = SharedBook.parse(intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent?.getStringExtra(Intent.EXTRA_SUBJECT))
        setContent { BooksTheme { AddSheet((application as BooksApp).store, shared) { finish() } } }
    }
}
