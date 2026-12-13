package app.podcastplayer.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.download.Downloads
import app.podcastplayer.download.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val podcastApp = app as PodcastApp
    val repo = podcastApp.repository
    val player = podcastApp.player

    val upNext = repo.db.queue().observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val podcasts = repo.db.podcasts().observeAllWithCounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val latest = repo.db.episodes().observeLatest(100).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val settings = repo.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val downloadedBytes = repo.db.episodes().observeDownloadedBytes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val eventCount = repo.db.events().observeCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }
    private fun say(msg: String) { _message.value = msg }

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    fun podcast(id: Long) = repo.db.podcasts().observe(id)
    fun episodes(podcastId: Long) = repo.db.episodes().observeForPodcast(podcastId)
    fun episode(id: Long) = repo.db.episodes().observeWithPodcast(id)

    // ----- Playback -----
    fun play(episodeId: Long) = player.play(episodeId)

    fun playNext(ids: List<Long>) = viewModelScope.launch {
        repo.addToUpNext(ids, playNext = true, currentId = player.state.value.episodeId)
        say(if (ids.size == 1) "Playing next" else "${ids.size} episodes playing next")
        autoDownload(ids)
    }

    fun playLast(ids: List<Long>) = viewModelScope.launch {
        repo.addToUpNext(ids, playNext = false)
        say(if (ids.size == 1) "Added to Up Next" else "${ids.size} episodes added to Up Next")
        autoDownload(ids)
    }

    private suspend fun autoDownload(ids: List<Long>) {
        val s = repo.settings.current()
        for (e in repo.db.episodes().getAll(ids)) {
            if (e.downloadState == DownloadState.DONE || e.downloadState == DownloadState.DOWNLOADING) continue
            val p = repo.db.podcasts().get(e.podcastId)
            repo.db.episodes().setDownload(e.id, DownloadState.QUEUED, 0f, null, 0, null)
            Downloads.enqueue(getApplication(), e.id, s, p, getNow = false)
        }
    }

    fun removeFromUpNext(id: Long) = viewModelScope.launch { repo.removeFromUpNext(listOf(id)) }
    fun reorderUpNext(ids: List<Long>) = viewModelScope.launch { repo.setUpNextOrder(ids) }

    fun setPlayed(ids: List<Long>, played: Boolean) = viewModelScope.launch { repo.setPlayed(ids, played) }
    fun setFavourite(id: Long, fav: Boolean) = viewModelScope.launch { repo.setFavourite(id, fav) }

    // ----- Downloads -----
    fun download(ids: List<Long>, getNow: Boolean) = viewModelScope.launch {
        val s = repo.settings.current()
        for (e in repo.db.episodes().getAll(ids)) {
            if (e.downloadState == DownloadState.DONE) continue
            repo.db.episodes().setDownload(e.id, DownloadState.QUEUED, 0f, null, 0, null)
            Downloads.enqueue(getApplication(), e.id, s, repo.db.podcasts().get(e.podcastId), getNow)
        }
        say(if (getNow) "Downloading now" else "Queued for download")
    }

    fun deleteDownload(e: EpisodeEntity) = viewModelScope.launch(Dispatchers.IO) {
        Downloads.cancel(getApplication(), e.id)
        e.downloadPath?.let { File(it).delete() }
        repo.db.episodes().setDownload(e.id, DownloadState.NONE, 0f, null, 0, null)
    }

    fun cleanUpStorage() = viewModelScope.launch(Dispatchers.IO) {
        SyncWorker.applyStoragePlan(podcastApp)
        say("Storage rules applied")
    }

    fun refreshAll() = viewModelScope.launch {
        _busy.value = "Refreshing feeds"
        val n = runCatching { repo.refreshAll() }.getOrDefault(0)
        _busy.value = null
        say(if (n == 0) "No new episodes" else "$n new episodes")
        Downloads.syncNow(getApplication())
    }

    // ----- Adding -----
    private val _results = MutableStateFlow<List<SearchResult>>(emptyList())
    val results: StateFlow<List<SearchResult>> = _results.asStateFlow()

    fun submitAddInput(text: String, onSubscribed: (Long) -> Unit) = viewModelScope.launch {
        if (text.isBlank()) return@launch
        _busy.value = "Searching"
        try {
            val (feed, results) = repo.resolveInput(text)
            if (feed != null) {
                _busy.value = "Adding podcast"
                val id = repo.subscribe(feed)
                say("Subscribed")
                onSubscribed(id)
            } else {
                _results.value = results
                if (results.isEmpty()) say("No podcasts found")
            }
        } catch (e: Exception) {
            say("Couldn't add: ${e.message ?: "unknown error"}")
        } finally {
            _busy.value = null
        }
    }

    fun subscribe(feedUrl: String, onSubscribed: (Long) -> Unit) = viewModelScope.launch {
        _busy.value = "Adding podcast"
        try {
            val id = repo.subscribe(feedUrl)
            say("Subscribed")
            onSubscribed(id)
        } catch (e: Exception) {
            say("Couldn't add: ${e.message ?: "unknown error"}")
        } finally {
            _busy.value = null
        }
    }

    fun unsubscribe(id: Long) = viewModelScope.launch { repo.unsubscribe(id); say("Unsubscribed") }
    fun updatePodcast(p: PodcastEntity) = viewModelScope.launch { repo.updatePodcast(p) }

    fun importOpml(uri: Uri) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } ?: return@launch say("Couldn't read that file")
        _busy.value = "Importing"
        val result = repo.importOpml(text) { done, total -> _busy.value = "Importing $done of $total" }
        _busy.value = null
        say(
            "Imported ${result.added} podcasts" +
                if (result.failed.isNotEmpty()) ", ${result.failed.size} failed" else ""
        )
        Downloads.syncNow(getApplication())
    }

    fun exportOpml(uri: Uri) = viewModelScope.launch {
        val text = repo.exportOpml()
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        }
        say("Subscriptions exported")
    }

    // ----- Details -----
    suspend fun chapters(e: EpisodeEntity): List<Chapter> = repo.chapters(e)
    fun persons(e: EpisodeEntity) = repo.persons(e)

    fun updateSettings(transform: (AppSettings) -> AppSettings) = viewModelScope.launch { repo.settings.update(transform) }

    fun savePodcastSpeed(episodeId: Long, speed: Float) = viewModelScope.launch {
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        val p = repo.db.podcasts().get(e.podcastId) ?: return@launch
        repo.updatePodcast(p.copy(speed = speed))
        say("${p.title} will play at this speed")
    }
}
