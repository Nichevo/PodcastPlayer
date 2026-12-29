package app.podcastplayer.books

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.podcastplayer.books.data.About
import app.podcastplayer.books.data.Http
import app.podcastplayer.books.ui.BooksTheme
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.ReadStatus
import app.podcastplayer.core.reader.BookFile
import app.podcastplayer.core.reader.BookReading
import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.ReaderLook
import app.podcastplayer.core.reader.ReadingPace
import app.podcastplayer.reader.Reader
import app.podcastplayer.reader.ReaderHost
import app.podcastplayer.reader.BookScreen
import app.podcastplayer.reader.OpenBook
import app.podcastplayer.reader.PdfReader
import app.podcastplayer.reader.ReaderView
import app.podcastplayer.reader.Tint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.time.LocalDate

/** What the reader asks of the phone. */
class PhoneHost(private val context: Context) : ReaderHost {
    override val device = "phone"
    override val touch = true
    private fun load(name: String): FontFamily { val a: AssetManager = context.assets; return FontFamily(Font("fonts/$name-Regular.ttf", a), Font("fonts/$name-Italic.ttf", a, FontWeight.Normal, FontStyle.Italic), Font("fonts/$name-Bold.ttf", a, FontWeight.Bold), Font("fonts/$name-BoldItalic.ttf", a, FontWeight.Bold, FontStyle.Italic)) }
    private val literata by lazy { load("Literata") }
    private val atkinson by lazy { load("Atkinson") }
    override fun font(f: ReaderLook.Font): FontFamily = when (f) { ReaderLook.Font.LITERATA -> literata; ReaderLook.Font.ATKINSON -> atkinson; ReaderLook.Font.SERIF -> FontFamily.Serif; ReaderLook.Font.SANS -> FontFamily.SansSerif }

    override fun picture(bytes: ByteArray, width: Int, height: Int): ImageBitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var part = 1
        while (size.outWidth / (part * 2) >= width || size.outHeight / (part * 2) >= height) part *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = part })?.asImageBitmap()
    }
    override fun copy(text: String) { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Book", text)) }
    override fun browse(url: String) { try { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } catch (_: ActivityNotFoundException) {} }
    override fun fetch(url: String): String? = runCatching { Http.client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body.string() else null } }.getOrNull()
    override fun clock(): String = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
    override fun brightness(): Float = android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
    override fun today(): String = LocalDate.now().toString()
}

/** One book, over the whole screen. */
class ReaderActivity : ComponentActivity() {
    private val app get() = application as BooksApp
    private val view = ReaderView()
    private var reader by mutableStateOf<OpenBook?>(null)
    private var problem by mutableStateOf<String?>(null)
    private var file: AutoCloseable? = null
    private var id = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        id = intent.getStringExtra(ID) ?: return finish()
        val title = intent.getStringExtra(TITLE).orEmpty()
        val host = PhoneHost(this)
        val books = app.store.books
        lifecycleScope.launch {
            try {
                val f = books.file(id)
                val start = books.store.book(id) ?: BookReading()
                val pace = books.store.saved.value.pace
                val keep = { r: BookReading, p: ReadingPace -> books.store.keep(id, r, p) }
                reader = if (withContext(Dispatchers.IO) { BookFile.isPdf(f) }) {
                    val pdf = withContext(Dispatchers.IO) { PhonePdf(f).also { file = it } }
                    // Android can't read them from the file; the PC does.
                    PdfReader(pdf, books.store.other.value.contents[id].orEmpty(), id, title, start, pace, host, ::started, keep)
                } else withContext(Dispatchers.IO) { BookFile(f).let { file = it; Epub(it) } }.let { epub -> Reader(epub, id, title.ifEmpty { epub.title }, start, pace, host, ::started, keep) }
                books.store.other.collect { o -> o.books[id]?.let { reader?.arrived(it) } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = "This book can't be opened: " + (e.message ?: "its file is damaged.") }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                reader?.resume()
                launch { while (true) { delay(5_000); withContext(Dispatchers.IO) { books.save() } } }
                // The PC may have got further, and wants to know where you are.
                while (true) { app.store.sync(applicationContext); withTimeoutOrNull(2 * 60_000L) { app.changed.receive() }?.let { delay(1_500) } }
            }
        }
        setContent {
            BooksTheme {
                val r = reader
                val p = problem
                when {
                    p != null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Column(Modifier.padding(32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { Text(p); TextButton(::finish) { Text("Close") } } }
                    r == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                    else -> Page(r, host)
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Page(r: OpenBook, host: ReaderHost) {
        val store = app.store.books.store
        val saved by store.saved.collectAsState()
        val look = saved.look
        val night = isSystemInDarkTheme()
        val dark = Tint.of(if (night) look.night else look.paper).dark
        val bars = view.bars
        LaunchedEffect(bars, dark) {
            WindowCompat.getInsetsController(window, window.decorView).run {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
                if (bars) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        LaunchedEffect(look.brightness) { window.attributes = window.attributes.apply { screenBrightness = look.brightness?.coerceIn(.01f, 1f) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
        LaunchedEffect(look.lockRotation) { requestedOrientation = if (look.lockRotation) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        // The screen stays on while you read, but not all night.
        LaunchedEffect(r.place, bars) { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); delay(12 * 60_000L); window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        BackHandler { if (!view.back(r, bars = false)) finish() }
        // While only the page shows, a swipe from the very edge turns it too, and doesn't close the book. With the menu open it goes back as anywhere.
        Box(if (view.quiet && !r.ended) Modifier.fillMaxSize().systemGestureExclusion() else Modifier.fillMaxSize()) { BookScreen(
            r, look, store::look, host, night, view, WindowInsets.displayCutout.asPaddingValues(), WindowInsets.displayCutout.union(WindowInsets.systemBarsIgnoringVisibility).union(WindowInsets.ime).asPaddingValues(),
            onClose = ::finish, onFinished = ::finished,
        ) }
    }

    private fun book(): LibraryBook? = app.store.shelf.value?.let { s -> s.books + s.next.mapNotNull { it.second } }?.firstOrNull { b -> b.ebooks.any { it.id == id } }

    private fun started() {
        val b = book() ?: return
        if (b.status == ReadStatus.UNREAD || b.status == ReadStatus.READ && (reader?.reading?.far ?: 1.0) < .1) app.store.setStatus(About(b), ReadStatus.READING)
    }

    private fun finished(stars: Int?) {
        val b = book() ?: return
        app.store.setStatus(About(b), ReadStatus.READ)
        if (stars != null) app.store.setStars(About(b), stars)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val r = reader
        val volume = e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || e.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (r == null || view.typing || view.panel != null || volume && !app.store.books.store.saved.value.look.volumeKeys) return super.dispatchKeyEvent(e)
        val way = when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_SPACE -> 1
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> -1
            else -> return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) view.turn(way)
        return true
    }

    override fun onStop() {
        super.onStop()
        app.store.books.save()
        SendWorker.schedule(this)
    }

    override fun onDestroy() { super.onDestroy(); runCatching { file?.close() } }

    companion object {
        private const val ID = "id"
        private const val TITLE = "title"
        fun open(context: Context, id: String, title: String) = context.startActivity(Intent(context, ReaderActivity::class.java).putExtra(ID, id).putExtra(TITLE, title))
    }
}
