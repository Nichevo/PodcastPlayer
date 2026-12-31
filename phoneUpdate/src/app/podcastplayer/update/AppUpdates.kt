package app.podcastplayer.update

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class UpdateStep { FETCHING, INSTALLING }

data class UpdateState(
    /** A newer version, or null if there's none (known of). */
    val update: AppUpdate? = null,
    /** "Later" was tapped: the card stays away for a day. */
    val hidden: Boolean = false,
    val looking: Boolean = false,
    /** When GitHub last answered; 0 for never. */
    val lookedAt: Long = 0,
    val step: UpdateStep? = null,
    /** How much of the download is here, 0 to 1. */
    val fetched: Float = 0f,
    val problem: String? = null,
)

/**
 * Keeps this app up to date from the project's releases: looks a few times a day while the app is
 * open, fetches a new version ahead over Wi-Fi, and installs it when the listener says so.
 */
class AppUpdates(
    private val context: Context,
    private val scope: CoroutineScope,
    file: Regex,
    /** False for test builds: they aren't published. */
    val possible: Boolean,
    private val self: SelfUpdate = SelfUpdate(context, "Nichevo/PodcastPlayer", file),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UpdateState(lookedAt = prefs.getLong("looked", 0)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val lock = Mutex()

    init {
        InstallAnswer.onProblem = { why -> _state.update { it.copy(step = null, problem = why) } }
    }

    /** The app came to the front: look if it's been a while, and go on if it was off to ask for permission. */
    fun resumed() {
        if (!possible) return
        context.getSystemService(NotificationManager::class.java).cancel(Updated.NOTIFICATION)
        // Android's own question was answered with "no", or left with Back.
        val asked = prefs.getLong("asked", 0)
        prefs.edit().remove("asked").apply()
        val goOn = clock() - asked in 0..ASK_MS && self.allowed()
        val known = _state.value.update
        if (goOn || (known == null && clock() - _state.value.lookedAt >= FIRST_MS) || clock() - _state.value.lookedAt >= EVERY_MS) scope.launch {
            look()
            if (goOn) install()
        }
    }

    suspend fun look() {
        if (!possible || _state.value.step != null) return
        lock.withLock {
            _state.update { it.copy(looking = true, problem = null) }
            try {
                val found = withContext(Dispatchers.IO) { self.check() }
                val now = clock()
                prefs.edit().putLong("looked", now).apply()
                val later = prefs.getLong("later", 0) == found?.code && now < prefs.getLong("laterUntil", 0)
                _state.update { it.copy(update = found, hidden = later, lookedAt = now) }
                // Fetched ahead over Wi-Fi, so that updating takes seconds.
                if (found != null && !metered()) runCatching { withContext(Dispatchers.IO) { self.download(found) } }.onFailure { if (it is CancellationException) throw it }
            } catch (e: IOException) {
                Log.w("AppUpdates", "Couldn't look for a new version", e)
                _state.update { it.copy(problem = "Couldn't look for a new version. ${e.message.orEmpty()}".trim()) }
            } catch (e: org.json.JSONException) {
                _state.update { it.copy(problem = "GitHub's answer couldn't be read") }
            } finally {
                _state.update { it.copy(looking = false) }
            }
        }
    }

    fun lookNow() { scope.launch { look() } }

    fun later() {
        val u = _state.value.update ?: return
        prefs.edit().putLong("later", u.code).putLong("laterUntil", clock() + LATER_MS).apply()
        _state.update { it.copy(hidden = true, problem = null) }
    }

    /** "Update now". The first time, Android has to be told that this app may install apps. */
    fun start(from: Activity) {
        if (self.allowed()) { scope.launch { install() }; return }
        prefs.edit().putLong("asked", clock()).apply()
        runCatching { self.askPermission(from) }.onFailure { _state.update { it.copy(problem = "Android's page for this couldn't be opened") } }
    }

    private suspend fun install() {
        val u = _state.value.update ?: return
        if (_state.value.step != null) return
        _state.update { it.copy(step = UpdateStep.FETCHING, fetched = 0f, problem = null, hidden = false) }
        try {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    val apk: File = self.download(u) { at -> _state.update { it.copy(fetched = at.toFloat() / u.size) } }
                    self.problem(apk)?.let { apk.delete(); throw IOException(it) }
                    _state.update { it.copy(step = UpdateStep.INSTALLING) }
                    self.install(apk)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AppUpdates", "Couldn't update", e)
            _state.update { it.copy(step = null, problem = "Couldn't update. ${e.message.orEmpty()}".trim()) }
        }
    }

    private fun metered(): Boolean = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    companion object {
        private const val HOUR = 3_600_000L
        /** With nothing new known, look when the app is opened again after this long. */
        const val FIRST_MS = 3 * HOUR
        const val EVERY_MS = 6 * HOUR
        const val LATER_MS = 24 * HOUR
        private const val ASK_MS = HOUR / 4
    }
}
