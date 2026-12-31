package app.podcastplayer.ui

import android.net.Uri
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.export.Backups
import app.podcastplayer.core.export.PhoneBackup
import app.podcastplayer.core.export.RestoreParts
import app.podcastplayer.export.Exporter
import app.podcastplayer.export.PhoneBackups
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RestoreState(
    /** The backups there are, newest first; null while looking. */
    val paths: List<String>? = null,
    /** False when no folder or Dropbox is set: a file can still be opened. */
    val connected: Boolean = true,
    val backup: PhoneBackup? = null,
    /** Which of [paths] it is; null for a file that was opened. */
    val path: String? = null,
    val parts: RestoreParts = RestoreParts(),
    val loading: Boolean = true,
    val restoring: Boolean = false,
    val problem: String? = null,
    /** What came back, once it's done. */
    val done: String? = null,
)

/** What the Restore screen shows and does. */
class RestoreModel(private val app: PodcastApp, private val scope: CoroutineScope) {
    private val backups = PhoneBackups(app, app.repository)
    private val _state = MutableStateFlow(RestoreState())
    val state: StateFlow<RestoreState> = _state.asStateFlow()
    val phone: String get() = backups.phone

    private fun work(block: suspend () -> Unit) = scope.launch {
        _state.update { it.copy(loading = true, problem = null, done = null) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(problem = e.message ?: "Something went wrong") }
        } finally {
            _state.update { it.copy(loading = false, restoring = false) }
        }
    }

    private suspend fun target() = Exporter(app, app.repository).target(app.repository.settings.current().export)

    fun open() {
        if (_state.value.restoring) return
        work {
            // Settings are replaced, not added to: only ticked by itself when the app is still as it came.
            val new = app.repository.db.podcasts().subscribed().isEmpty()
            _state.value = RestoreState(parts = RestoreParts(settings = new))
            val target = target()
            val paths = target?.let { backups.list(it) }.orEmpty()
            _state.update { it.copy(paths = paths, connected = target != null) }
            Backups.offered(paths, phone)?.let { path -> _state.update { it.copy(backup = backups.read(target!!, path), path = path) } }
        }
    }

    fun pick(path: String) { work { target()?.let { t -> val b = backups.read(t, path); _state.update { it.copy(backup = b, path = path) } } } }

    fun pick(file: Uri) { work { val b = backups.read(file); _state.update { it.copy(backup = b, path = null) } } }

    fun parts(p: RestoreParts) = _state.update { it.copy(parts = p, done = null) }

    fun restore() {
        val s = _state.value
        val b = s.backup ?: return
        if (s.restoring) return
        _state.update { it.copy(restoring = true) }
        work {
            val done = backups.restore(b, s.parts)
            backups.settle(s.parts)
            _state.update { it.copy(done = done.text()) }
        }
    }
}
