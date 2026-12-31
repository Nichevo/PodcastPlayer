package app.podcastplayer.ui

import android.util.Log
import app.podcastplayer.books.BookReceiver
import app.podcastplayer.books.syncBooks
import app.podcastplayer.core.books.BookMark
import app.podcastplayer.core.books.BookStatus
import kotlinx.coroutines.CancellationException
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.discovery.GuestEpisode
import app.podcastplayer.core.discovery.SearchResult
import app.podcastplayer.data.GuestFinder
import app.podcastplayer.data.Discovery
import app.podcastplayer.core.discovery.Recommendations
import app.podcastplayer.core.discovery.Release
import app.podcastplayer.core.discovery.ShowFacts
import app.podcastplayer.core.discovery.ShowInterest
import app.podcastplayer.core.discovery.ShowInterests
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.PodcastEntity
import app.podcastplayer.download.DownloadPause
import app.podcastplayer.download.Downloads
import app.podcastplayer.download.SyncWorker
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.SmartPlaylistQuery
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.core.library.RecentOptions
import app.podcastplayer.core.library.RecentWindow
import app.podcastplayer.data.SwipeAction
import app.podcastplayer.data.PlaylistEntity
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import app.podcastplayer.diagnostics.CrashLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import app.podcastplayer.ai.AiAvailability
import app.podcastplayer.ai.OnDeviceInsights
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.data.EpisodeInsightEntity
import app.podcastplayer.data.toModel
import android.content.Intent
import androidx.core.content.FileProvider
import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.insights.EpisodeAbout
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.ClipEntity
import app.podcastplayer.data.TranscriptHit
import app.podcastplayer.transcribe.PartialTranscripts
import app.podcastplayer.transcribe.TranscribeQueue
import app.podcastplayer.transcribe.TranscribeStatus
import app.podcastplayer.transcribe.Transcription
import app.podcastplayer.transcribe.WhisperModelStore

import app.podcastplayer.core.export.DropboxAuth
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.data.ExportTargetKind
import app.podcastplayer.export.DropboxTarget
import app.podcastplayer.export.Exporter
import app.podcastplayer.export.Exports
import app.podcastplayer.export.StorageReport
import app.podcastplayer.music.MusicActions

private const val RECENT_LIMIT = 3000

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val podcastApp = app as PodcastApp
    val repo = podcastApp.repository
    val player = podcastApp.player
    val books = podcastApp.books
    val updates = podcastApp.updates

    /** Outlives the screen: a restore that has begun is finished. */
    val restore by lazy { RestoreModel(podcastApp, podcastApp.appScope) }

    /** Null until it's been read. */
    val upNext = repo.db.queue().observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** What each episode is about, for New and Up Next, read again whenever such a list changes or is opened. */
    private val _about = MutableStateFlow<Map<Long, String>>(emptyMap())
    val about: StateFlow<Map<Long, String>> = _about.asStateFlow()
    suspend fun readAbout(ids: List<Long>) = withContext(Dispatchers.IO) {
        for (part in ids.chunked(200)) {
            val rows = repo.db.insights().about(part, EpisodeAbout.NOTES)
            val found = rows.mapNotNull { r -> EpisodeAbout.of(r.summary, r.notes)?.let { r.id to it } }
            _about.update { it + found }
        }
    }
    val podcasts = repo.db.podcasts().observeAllWithCounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val latest = repo.db.episodes().observeLatest(100).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val settings = repo.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val upNextIds = repo.db.queue().observeIds().map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val playlistEpisodeIds = repo.db.playlists().observeEntryEpisodeIds().map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val downloadedBytes = repo.db.episodes().observeDownloadedBytes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val eventCount = repo.db.events().observeCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val playlists = repo.db.playlists().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val playlistCounts = repo.db.playlists().observeCounts().map { list -> list.associate { it.playlistId to it.n } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    val rules = repo.db.rules().observeAll().map { list -> list.map(repo::ruleOf) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * For actions started from the UI: an error shows a message and is kept in the crash report,
     * instead of closing the app.
     */
    private val scope = viewModelScope + CoroutineExceptionHandler { _, e ->
        CrashLog.caught("UI action", e)
        say("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
    }

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }
    private fun say(msg: String) { _message.value = msg }

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    fun podcast(id: Long) = repo.db.podcasts().observe(id)
    fun episodes(podcastId: Long) = repo.db.episodes().observeForPodcast(podcastId)
    fun episode(id: Long) = repo.db.episodes().observeWithPodcast(id)

    /** Recent episodes from every podcast for the New tab; sorting and filtering happen in [RecentFeed]. */
    fun recent(window: RecentWindow): Flow<List<EpisodeWithPodcast>> =
        repo.db.episodes().observeSince(window.since(System.currentTimeMillis()), RECENT_LIMIT)

    fun updateRecent(transform: (RecentOptions) -> RecentOptions) = updateSettings { it.copy(recent = transform(it.recent)) }
    fun setSwipes(right: SwipeAction, left: SwipeAction, playlistId: Long) =
        updateSettings { it.copy(swipeRight = right, swipeLeft = left, swipePlaylistId = playlistId) }

    fun removeFromUpNextWithNote(id: Long) = scope.launch {
        repo.removeFromUpNext(listOf(id))
        say("Removed from Up Next")
    }

    // ----- Music -----

    val music = MusicActions(podcastApp, ::say)

    suspend fun storage() = StorageReport.of(podcastApp)

    // ----- Audiobooks -----

    /** Plays a book that's here, or pauses it if it's playing; [atMs] jumps to a place in it. */
    fun playBook(id: String, atMs: Long? = null) {
        val now = player.state.value
        if (atMs == null && now.bookId == id) player.togglePlayPause() else player.playBook(id, atMs)
    }

    fun wantBook(id: String, on: Boolean) {
        books.want(id, on)
        // The file goes once the book is out of the player.
        if (!on && player.state.value.bookId == id) player.closeBook()
        if (on) BookReceiver.start(podcastApp)
        shareBooks()
    }

    fun fetchBooksNow() = scope.launch {
        refreshBooks()
        BookReceiver.start(podcastApp, again = true)
    }

    fun setBookStatus(id: String, status: BookStatus) {
        if (player.state.value.bookId == id && status != BookStatus.PLAYING) player.bookStatus(status)
        else books.change(id) { it.with(status, System.currentTimeMillis()) }
        shareBooks()
    }

    fun setBookPaper(key: String, on: Boolean) {
        books.setPaper(key, on)
        shareBooks()
    }

    fun deleteBookmark(id: String, m: BookMark) {
        books.change(id) { it.withoutMark(m.at, System.currentTimeMillis()) }
        shareBooks()
    }

    /** Without a connection the list stays as it was. */
    suspend fun refreshBooks() {
        try {
            podcastApp.syncBooks()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Books", "Couldn't sync", e)
        }
    }

    private fun shareBooks() {
        podcastApp.appScope.launch { delay(1_500); refreshBooks() }
    }

    // ----- Playback -----
    fun play(episodeId: Long) = player.play(episodeId)

    fun playNext(ids: List<Long>) = scope.launch {
        downloadsMayReturn(ids)
        repo.addToUpNext(ids, playNext = true, currentId = player.state.value.episodeId)
        say(if (ids.size == 1) "Playing next" else "${ids.size} episodes playing next")
        autoDownload(ids)
    }

    fun playLast(ids: List<Long>) = scope.launch {
        downloadsMayReturn(ids)
        repo.addToUpNext(ids, playNext = false)
        say(if (ids.size == 1) "Added to Up Next" else "${ids.size} episodes added to Up Next")
        autoDownload(ids)
    }

    /**
     * Called before [ids] go into Up Next by hand. Those that weren't there yet are downloaded like any other,
     * also when an earlier download was deleted; one that's only moved up or down stays deleted.
     */
    private suspend fun downloadsMayReturn(ids: List<Long>) {
        val queued = repo.db.queue().ids().toSet()
        repo.db.episodes().forgetRemoved(ids.filter { it !in queued })
    }

    private suspend fun autoDownload(ids: List<Long>) {
        val s = repo.settings.current()
        val settled = setOf(DownloadState.DONE, DownloadState.DOWNLOADING, DownloadState.REMOVED)
        for (e in repo.db.episodes().getAll(ids)) {
            if (e.downloadState in settled) continue
            val p = repo.db.podcasts().get(e.podcastId)
            if (Downloads.enqueue(getApplication(), e.id, s, p, getNow = false)) {
                repo.db.episodes().markQueued(e.id)
            }
        }
    }

    fun removeFromUpNext(id: Long) = scope.launch { repo.removeFromUpNext(listOf(id)) }
    fun reorderUpNext(ids: List<Long>) = scope.launch { repo.reorderUpNext(ids) }

    fun setPlayed(ids: List<Long>, played: Boolean) = scope.launch { repo.setPlayed(ids, played) }
    fun setStars(id: Long, stars: Int) = scope.launch { repo.setStars(id, stars) }

    // ----- Downloads -----
    fun download(ids: List<Long>, getNow: Boolean) = scope.launch {
        // Also when it can't be queued now (automatic downloads are paused, say): it's planned again later.
        repo.db.episodes().forgetRemoved(ids)
        val s = repo.settings.current()
        var queued = 0
        for (e in repo.db.episodes().getAll(ids)) {
            if (e.downloadState == DownloadState.DONE) continue
            if (Downloads.enqueue(getApplication(), e.id, s, repo.db.podcasts().get(e.podcastId), getNow)) {
                repo.db.episodes().markQueued(e.id)
                queued++
            }
        }
        say(
            when {
                getNow -> "Downloading now"
                queued == 0 && s.download.autoPaused(System.currentTimeMillis()) -> "Auto-downloads are paused. Use Get now to download anyway."
                queued == 0 && s.download.network == NetworkPolicy.NEVER -> "Downloads are set to Never in Settings. Use Get now to download anyway."
                else -> "Queued for download"
            }
        )
    }

    /** Pause automatic downloads until [untilMillis] (or until turned back on), or resume them with 0. */
    fun setAutoDownloadsPaused(untilMillis: Long) = podcastApp.appScope.launch {
        if (untilMillis == 0L) DownloadPause.resume(podcastApp) else DownloadPause.pause(podcastApp, untilMillis)
    }

    /** Deletes the file, or cancels the download, and keeps it away until the listener asks for it again. */
    fun deleteDownload(e: EpisodeEntity) = scope.launch(Dispatchers.IO) {
        Downloads.cancel(getApplication(), e.id)
        e.downloadPath?.let { File(it).delete() }
        repo.db.episodes().setDownload(e.id, DownloadState.REMOVED, 0f, null, 0, null)
        say("Download ${if (e.downloadState == DownloadState.DONE) "deleted" else "cancelled"}. Tap Download to get it again.")
    }

    fun cleanUpStorage() = scope.launch(Dispatchers.IO) {
        SyncWorker.applyStoragePlan(podcastApp, enforceCap = true)
        say("Storage rules applied")
    }

    fun refreshAll() = scope.launch {
        _busy.value = "Refreshing feeds"
        val n = try { repo.refreshAll() } finally { _busy.value = null }
        val shows = repo.db.podcasts().subscribed()
        say(
            when {
                n > 0 -> if (n == 1) "1 new episode" else "$n new episodes"
                shows.isNotEmpty() && shows.all { it.lastRefreshError != null } -> "Couldn't refresh your podcasts. Check the connection."
                else -> "No new episodes"
            }
        )
        Downloads.syncNow(getApplication(), refreshFeeds = false)
    }

    // ----- Adding -----
    private val _results = MutableStateFlow<List<SearchResult>>(emptyList())
    val results: StateFlow<List<SearchResult>> = _results.asStateFlow()

    fun submitAddInput(text: String, onSubscribed: (Long) -> Unit) = scope.launch {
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

    fun subscribe(feedUrl: String, onSubscribed: (Long) -> Unit) = scope.launch {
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

    fun unsubscribe(id: Long) = scope.launch { repo.unsubscribe(id); say("Unsubscribed") }
    fun updatePodcast(p: PodcastEntity) = scope.launch {
        val old = repo.db.podcasts().get(p.id)
        repo.updatePodcast(p)
        if (old == null) return@launch
        if (old.networkOverride != p.networkOverride || old.autoDownload != p.autoDownload || old.keepLatest != p.keepLatest) {
            withContext(Dispatchers.IO) { Downloads.rulesChanged(podcastApp) }
        }
    }

    fun importOpml(uri: Uri) = scope.launch {
        val text = withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } ?: return@launch say("Couldn't read that file")
        _busy.value = "Importing"
        val result = try {
            repo.importOpml(text) { done, total -> _busy.value = "Importing $done of $total" }
        } finally {
            _busy.value = null
        }
        say(
            "Imported ${result.added} podcasts" +
                if (result.failed.isNotEmpty()) ", ${result.failed.size} failed" else ""
        )
        Downloads.syncNow(getApplication(), refreshFeeds = false)
    }

    fun exportOpml(uri: Uri) = scope.launch {
        val text = repo.exportOpml()
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        }
        say("Subscriptions exported")
    }

    // ----- Playlists -----
    fun playlist(id: Long) = repo.db.playlists().observe(id)
    fun playlistEntries(id: Long) = repo.db.playlists().observeEntries(id)

    /** A smart playlist's episodes, re-evaluated whenever episodes or the playlist change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun smartEpisodes(id: Long): Flow<List<EpisodeWithPodcast>> =
        combine(repo.db.playlists().observe(id), repo.db.episodes().observeFacts()) { p, rows -> p to rows }
            .conflate()
            .mapLatest { (p, rows) -> if (p == null || !p.smart) emptyList() else repo.evaluate(repo.queryOf(p), rows) }
            .flowOn(Dispatchers.Default)

    suspend fun previewSmart(query: SmartPlaylistQuery): List<EpisodeWithPodcast> =
        withContext(Dispatchers.Default) { repo.evaluate(query) }

    fun queryOf(p: PlaylistEntity) = repo.queryOf(p)

    fun createPlaylist(name: String, query: SmartPlaylistQuery?, then: (Long) -> Unit = {}) = scope.launch {
        val id = repo.createPlaylist(name, query)
        then(id)
    }

    fun saveSmartPlaylist(p: PlaylistEntity, name: String, query: SmartPlaylistQuery) = scope.launch {
        repo.updatePlaylist(p.copy(name = name.trim().ifEmpty { p.name }, queryJson = repo.encodeQuery(query)))
    }

    fun updatePlaylist(p: PlaylistEntity) = scope.launch { repo.updatePlaylist(p) }

    fun deletePlaylist(id: Long) = scope.launch { repo.deletePlaylist(id); say("Playlist deleted") }

    fun addToPlaylist(playlistId: Long, ids: List<Long>) = scope.launch {
        repo.addToPlaylist(playlistId, ids, atTop = false)
        val name = repo.db.playlists().get(playlistId)?.name ?: "playlist"
        say(if (ids.size == 1) "Added to $name" else "${ids.size} episodes added to $name")
    }

    fun newPlaylistWith(name: String, ids: List<Long>) = scope.launch {
        val id = repo.createPlaylist(name, null)
        repo.addToPlaylist(id, ids, atTop = false)
        say("Added to ${name.trim().ifEmpty { "Playlist" }}")
    }

    fun removeFromPlaylist(playlistId: Long, id: Long) = scope.launch { repo.removeFromPlaylist(playlistId, listOf(id)) }
    fun reorderPlaylist(playlistId: Long, ids: List<Long>) = scope.launch { repo.reorderPlaylist(playlistId, ids) }

    // ----- Rules -----
    fun saveRule(rule: AutoAddRule) = scope.launch { repo.saveRule(rule); say("Rule saved") }
    fun deleteRule(id: Long) = scope.launch { repo.deleteRule(id); say("Rule deleted") }
    fun setRuleEnabled(id: Long, enabled: Boolean) = scope.launch { repo.setRuleEnabled(id, enabled) }
    fun moveRule(id: Long, up: Boolean) = scope.launch { repo.moveRule(id, up) }
    suspend fun previewRule(rule: AutoAddRule): List<EpisodeWithPodcast> = withContext(Dispatchers.Default) { repo.previewRule(rule) }

    // ----- Details -----
    suspend fun chapters(e: EpisodeEntity): List<Chapter> = repo.chapters(e)
    fun persons(e: EpisodeEntity) = repo.persons(e)

    fun updateSettings(transform: (AppSettings) -> AppSettings) = scope.launch { repo.settings.update(transform) }

    /** For a setting that says when or how to download: what's already waiting goes by it too. */
    fun updateDownloadRules(transform: (AppSettings) -> AppSettings) = scope.launch(Dispatchers.IO) {
        repo.settings.update(transform)
        Downloads.rulesChanged(podcastApp)
    }

    /** For a setting that says when or how the phone transcribes: a run that's going or waiting goes by it too. */
    fun updateTranscription(transform: (AppSettings) -> AppSettings) = scope.launch {
        repo.settings.update(transform)
        Transcription.settingsChanged(getApplication())
    }

    fun savePodcastSpeed(episodeId: Long, speed: Float) = scope.launch {
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        val p = repo.db.podcasts().get(e.podcastId) ?: return@launch
        repo.updatePodcast(p.copy(speed = speed))
        say("${p.title} will play at this speed")
    }

    // ----- Transcripts -----
    fun transcript(episodeId: Long) = repo.db.transcripts().observe(episodeId)
    fun transcriptLines(episodeId: Long) = repo.db.transcripts().observeSegments(episodeId)
    /** The episode's ads; none while "Mark ads" is off, though the ones found stay stored. */
    fun ads(episodeId: Long) = combine(repo.db.ads().observe(episodeId), repo.settings.flow.map { it.detectAds }.distinctUntilChanged()) { ads, on ->
        ads.takeIf { on }.orEmpty()
    }

    /** The episode's measured sound, loading a saved one first; null until measured. */
    fun sound(episodeId: Long): kotlinx.coroutines.flow.Flow<app.podcastplayer.core.audio.SoundProfile?> {
        scope.launch { repo.sound.load(episodeId) }
        return repo.sound.observe(episodeId)
    }

    /** The episode's voiceprints, for telling its speakers apart; null until measured. */
    fun voicePrints(episodeId: Long): kotlinx.coroutines.flow.Flow<app.podcastplayer.core.audio.VoicePrints?> {
        scope.launch { repo.sound.loadPrints(episodeId) }
        return repo.sound.observePrints(episodeId)
    }

    val soundWork = repo.sound.work

    /** Goes up when a voice is named, here or on the PC. */
    val voiceNamesVersion = repo.voiceNames.version

    suspend fun nameVoices(
        episodeId: Long, summary: app.podcastplayer.core.audio.VoiceSummary, lines: List<app.podcastplayer.data.TranscriptSegmentEntity>,
        ads: List<app.podcastplayer.core.ads.AdSegment>,
    ) = repo.voiceNames.name(episodeId, summary, lines, ads)

    fun chooseVoiceName(episodeId: Long, voices: app.podcastplayer.core.audio.NamedVoices, voice: Int, name: String, remember: Boolean) {
        scope.launch { repo.voiceNames.choose(episodeId, voices, voice, name, remember) }
    }

    private var samplePlayer: android.media.MediaPlayer? = null
    private var sampleStop: kotlinx.coroutines.Job? = null

    /** Plays a few seconds of a downloaded episode beside the player, which keeps its place (and is paused). */
    fun hearSample(episodeId: Long, fromMs: Long) {
        stopSample()
        sampleStop = scope.launch {
            val path = repo.db.episodes().get(episodeId)?.downloadPath ?: return@launch
            player.pause()
            val mp = android.media.MediaPlayer()
            samplePlayer = mp
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { mp.setDataSource(path); mp.prepare() }
                mp.seekTo(fromMs, android.media.MediaPlayer.SEEK_CLOSEST)
                mp.start()
                kotlinx.coroutines.delay(app.podcastplayer.core.audio.NamedVoices.SAMPLE_MS)
            } catch (e: java.io.IOException) {
                // The file went away: nothing to hear.
            } finally {
                mp.release()
                if (samplePlayer === mp) samplePlayer = null
            }
        }
    }

    fun stopSample() { sampleStop?.cancel(); sampleStop = null }

    /** Measures a downloaded episode's sound now (the player also does this when it starts playing). */
    fun measureSound(episodeId: Long, anyNetwork: Boolean = false) {
        repo.sound.measureLater(episodeId, anyNetwork)
    }
    val transcribedCount = repo.db.transcripts().observeDoneCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    /** Transcript state (TranscriptStatus) by episode id, for list badges and the "Has transcript" filter. */
    val transcriptStatus = repo.db.transcripts().observeStatuses().map { rows -> rows.associate { it.episodeId to it.status } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    val transcribing = repo.db.transcripts().observeWorking().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun hasFeedTranscript(e: EpisodeEntity) = repo.transcripts.hasFeedTranscript(e)

    /** The publisher's transcript if the feed has one, otherwise transcribe on the phone. */
    fun getTranscript(episodeId: Long) = scope.launch {
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        if (repo.transcripts.hasFeedTranscript(e)) {
            _busy.value = "Fetching transcript"
            val ok = try { repo.transcripts.fetchFromFeed(episodeId) } finally { _busy.value = null }
            if (ok) return@launch say("Transcript ready")
        }
        transcribeOnDevice(episodeId)
    }

    fun transcribeOnDevice(episodeId: Long) = scope.launch {
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        // Asked for: also when it has to wait for a model or a download, it may be made again.
        repo.db.transcripts().forgetDeleted(episodeId)
        val model = WhisperModels.byId(settings.value.whisperModel)
        when {
            !WhisperModelStore.isInstalled(getApplication(), model) ->
                say("Download a transcription model in Settings to transcribe on the phone")
            e.downloadState != DownloadState.DONE -> {
                say("Downloading the episode first; transcribe it once it's downloaded")
                download(listOf(episodeId), getNow = false)
            }
            else -> {
                Transcription.transcribeNow(getApplication(), episodeId)
                say("Transcribing on the phone")
            }
        }
    }

    fun deleteTranscript(episodeId: Long) = scope.launch {
        repo.transcripts.delete(episodeId, keepAway = true)
        PartialTranscripts.delete(getApplication(), episodeId)
        say("Transcript deleted. It won't be made again unless you ask.")
    }

    fun stopTranscription() = scope.launch {
        Transcription.stop(getApplication())
        repo.db.transcripts().requeueStuck()
        say("Transcription stopped")
    }

    /** Plays [episodeId] from [positionMs] (a transcript line, search hit, clip, chapter or show-notes timestamp). */
    fun playFrom(episodeId: Long, positionMs: Long, logAs: PlaybackEventType = PlaybackEventType.TRANSCRIPT_SEEK) = scope.launch {
        repo.log(episodeId, logAs, positionMs)
        if (player.seekIfCurrent(episodeId, positionMs)) return@launch
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        if (e.played) repo.db.episodes().setPlayed(listOf(episodeId), false, null)
        repo.db.episodes().savePosition(episodeId, positionMs, System.currentTimeMillis())
        player.play(episodeId)
    }

    /**
     * Hear an episode again from the start: now, next, or at the end of Up Next. Clears "played" and the
     * saved position without logging MARKED_UNPLAYED, so the earlier finish stays in the history and stats.
     */
    fun listenAgain(episodeId: Long, how: ListenAgain) = scope.launch {
        if (how == ListenAgain.NOW && player.seekIfCurrent(episodeId, 0)) return@launch repo.startOver(episodeId)
        repo.db.episodes().setPlayed(listOf(episodeId), false, null)
        repo.db.episodes().savePosition(episodeId, 0, System.currentTimeMillis())
        when (how) {
            ListenAgain.NOW -> player.play(episodeId)
            ListenAgain.NEXT -> playNext(listOf(episodeId))
            ListenAgain.LAST -> playLast(listOf(episodeId))
        }
    }

    // ----- Search -----
    private val _hits = MutableStateFlow<List<TranscriptHit>>(emptyList())
    val hits: StateFlow<List<TranscriptHit>> = _hits.asStateFlow()
    fun search(query: String) = scope.launch { _hits.value = repo.transcripts.search(query) }

    // ----- Guest search -----
    private val _guest = MutableStateFlow<GuestFinder.Results?>(null)
    /** The last guest search; null before the first one. */
    val guest: StateFlow<GuestFinder.Results?> = _guest.asStateFlow()
    private val _guestBusy = MutableStateFlow(false)
    val guestBusy: StateFlow<Boolean> = _guestBusy.asStateFlow()

    fun searchGuest(name: String) = scope.launch {
        if (name.isBlank()) return@launch
        if (_guest.value?.name == name.trim() && _guestBusy.value) return@launch
        _guestBusy.value = true
        try {
            _guest.value = repo.guests.search(name)
        } catch (e: Exception) {
            say("Search failed: ${e.message ?: "unknown error"}")
        } finally {
            _guestBusy.value = false
        }
    }

    /**
     * Runs [then] with the library id of a guest-search result, adding the episode (but not
     * subscribing to its show) when it isn't in the app yet.
     */
    fun withGuestEpisode(g: GuestEpisode, then: suspend (Long) -> Unit) = scope.launch {
        val wasNew = g.episodeId == null
        if (wasNew) _busy.value = "Getting episode"
        try {
            val id = repo.guests.episodeFor(g)
            if (wasNew) {
                // Point the result at the library copy so later taps don't fetch it again.
                _guest.value = _guest.value?.let { r ->
                    r.copy(episodes = r.episodes.map { if (it == g) it.copy(episodeId = id) else it })
                }
            }
            _busy.value = null
            then(id)
        } catch (e: Exception) {
            say("Couldn't get that episode: ${e.message ?: "unknown error"}")
        } finally {
            _busy.value = null
        }
    }

    fun guestPlay(g: GuestEpisode) = withGuestEpisode(g) { play(it) }
    fun guestPlayNext(g: GuestEpisode) = withGuestEpisode(g) { playNext(listOf(it)) }
    fun guestPlayLast(g: GuestEpisode) = withGuestEpisode(g) { playLast(listOf(it)) }
    fun guestDownload(g: GuestEpisode) = withGuestEpisode(g) { download(listOf(it), getNow = false) }

    // ----- On-device chapters and summaries -----
    private val ai = OnDeviceInsights(app)
    private val _aiAvailability = MutableStateFlow(AiAvailability.CHECKING)
    val aiAvailability: StateFlow<AiAvailability> = _aiAvailability.asStateFlow()
    private val _insightWork = MutableStateFlow<InsightWork?>(null)
    /** The chapters being made right now, if any. */
    val insightWork: StateFlow<InsightWork?> = _insightWork.asStateFlow()

    fun insight(episodeId: Long) = repo.db.insights().observe(episodeId)

    fun checkAi() = scope.launch { _aiAvailability.value = ai.availability() }

    /** Makes chapters and a summary from the transcript, on the phone, while the app is open. */
    fun makeInsights(episodeId: Long) {
        if (_insightWork.value != null) return say("Already making chapters for another episode")
        scope.launch {
            _insightWork.value = InsightWork(episodeId, 0, 0)
            try {
                var status = ai.availability()
                if (status == AiAvailability.DOWNLOADABLE || status == AiAvailability.DOWNLOADING) {
                    _insightWork.value = InsightWork(episodeId, 0, 0, downloading = true)
                    ai.download()
                    status = ai.availability()
                }
                _aiAvailability.value = status
                if (status != AiAvailability.READY) return@launch say("This phone's on-device AI isn't available right now")
                val lines = repo.db.transcripts().segments(episodeId).map { it.toModel() }
                val ads = repo.db.ads().forEpisode(episodeId).map { AdSegment(it.startMs, it.endMs, it.source, it.confidence) }
                val duration = (repo.db.episodes().get(episodeId)?.durationSec ?: 0) * 1000
                val (chapters, summary) = ai.make(lines, ads, duration) { done, total ->
                    _insightWork.value = InsightWork(episodeId, done, total)
                }
                repo.db.insights().save(EpisodeInsightEntity(episodeId, summary, AutoChapters.encode(chapters)))
                say("Made ${chapters.size} chapters")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                say("Couldn't make chapters: ${e.message ?: e.javaClass.simpleName}. Keep the app open while it works.")
            } finally {
                _insightWork.value = null
            }
        }
    }

    fun deleteInsights(episodeId: Long) = scope.launch { repo.db.insights().delete(episodeId) }

    /** Marks the playing episode played and moves on to the next one in Up Next. */
    fun markPlayedAndNext(episodeId: Long) = scope.launch {
        player.nextEpisode()
        repo.setPlayed(listOf(episodeId), true)
    }

    fun shareEpisode(episodeId: Long) = scope.launch {
        val e = repo.db.episodes().get(episodeId) ?: return@launch
        val p = repo.db.podcasts().get(e.podcastId)
        val text = listOfNotNull(e.title + (p?.let { " - ${it.title}" } ?: ""), e.link ?: e.audioUrl).joinToString("\n")
        val send = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_TEXT, text); type = "text/plain" }
        getApplication<Application>().startActivity(Intent.createChooser(send, "Share episode").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ----- Clips -----
    val clips = repo.db.clips().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun clipsFor(episodeId: Long) = repo.db.clips().observeForEpisode(episodeId)

    /** A clip being marked from the player: episode and start position. */
    private val _clipStart = MutableStateFlow<Pair<Long, Long>?>(null)
    val clipStart: StateFlow<Pair<Long, Long>?> = _clipStart.asStateFlow()

    /** First tap marks the start, second tap saves the clip. */
    fun toggleClip() {
        val st = player.state.value
        val id = st.episodeId ?: return
        val start = _clipStart.value
        if (start == null || start.first != id) {
            _clipStart.value = id to st.positionMs
            say("Clip started. Tap Clip again to save it.")
        } else {
            _clipStart.value = null
            saveClip(id, start.second, st.positionMs)
        }
    }

    fun cancelClip() { _clipStart.value = null }

    /** The last [seconds] of what was just heard. */
    fun clipLast(seconds: Int) {
        val st = player.state.value
        val id = st.episodeId ?: return
        saveClip(id, (st.positionMs - seconds * 1000L).coerceAtLeast(0), st.positionMs)
    }

    fun saveClip(episodeId: Long, startMs: Long, endMs: Long, text: String? = null) = scope.launch {
        if (endMs - startMs < 1000 && endMs >= startMs) return@launch say("That clip is too short")
        val saved = repo.clips.save(episodeId, startMs, endMs, text) ?: return@launch
        say(if (saved.audioSaved) "Clip saved" else "Clip saved (text and times only; download the episode to keep audio)")
    }

    fun updateClipNote(c: ClipEntity, note: String) = scope.launch { repo.clips.updateNote(c, note) }
    fun deleteClip(c: ClipEntity) = scope.launch { repo.clips.delete(c); say("Clip deleted") }

    fun shareClip(c: ClipEntity) {
        val app = getApplication<Application>()
        val text = ClipExport.shareText(repo.clips.record(c))
        val audio = c.audioPath?.let(::File)?.takeIf { it.exists() }
        val send = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, text)
            if (audio != null) {
                val uri = FileProvider.getUriForFile(app, app.packageName + ".files", audio)
                putExtra(Intent.EXTRA_STREAM, uri)
                type = "audio/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
        }
        app.startActivity(Intent.createChooser(send, "Share clip").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun exportClips(uri: Uri) = scope.launch {
        runCatching { repo.clips.exportZip(uri) }
            .onSuccess { say("Exported $it clips") }
            .onFailure { say("Export failed: ${it.message}") }
    }

    // ----- Transcription models -----
    val modelDownload = WhisperModelStore.observeDownload(app).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun installedModels(): Set<String> = WhisperModelStore.installed(getApplication()).map { it.id }.toSet()
    fun downloadModel(m: WhisperModel) { WhisperModelStore.download(getApplication(), m); say("Downloading ${m.label}") }
    fun cancelModelDownload() { WhisperModelStore.cancelDownload(getApplication()) }
    fun deleteModel(m: WhisperModel) { WhisperModelStore.delete(getApplication(), m); say("${m.label} deleted") }

    /**
     * The player's Auto-skip toggle. On: ads are skipped in every podcast. Off: in none, so this
     * podcast's own setting goes off too (otherwise the toggle would look stuck on).
     */
    fun setAutoSkipAds(on: Boolean, podcastId: Long?) = scope.launch {
        // Podcast first: the player re-reads it when the setting changes.
        if (!on && podcastId != null) {
            repo.db.podcasts().get(podcastId)?.takeIf { it.autoSkipAds }?.let { repo.updatePodcast(it.copy(autoSkipAds = false)) }
        }
        repo.settings.update { it.copy(skipAdsEverywhere = on) }
        // Ads are only found ahead of time when marking is on.
        if (on && !repo.settings.current().detectAds) repo.settings.update { it.copy(detectAds = true) }
        say(if (on) "Ads will be skipped automatically" else "Ads won't be skipped automatically")
        if (on) Transcription.schedule(getApplication())
    }

    /**
     * Where the next episodes you'll hear stand (transcript, ads), refreshed every few seconds
     * while collected. Collect it only while the status card is on screen.
     */
    fun transcribeAhead(): Flow<TranscribeStatus.Ahead> = flow {
        val usual = TranscribeQueue.usualShows(getApplication())
        while (true) {
            emit(TranscribeStatus.load(getApplication(), settings.value, usual))
            delay(3_000)
        }
    }.flowOn(Dispatchers.IO)

    fun turnOnTranscription() = scope.launch {
        repo.settings.update { it.copy(onDeviceTranscription = true) }
        val model = WhisperModels.byId(repo.settings.current().whisperModel)
        if (!WhisperModelStore.isInstalled(getApplication(), model)) downloadModel(model)
        Transcription.schedule(getApplication())
    }

    // ----- Listening stats -----
    private val statsRetry = MutableStateFlow(0)
    private val _statsError = MutableStateFlow<String?>(null)
    /** Why the stats couldn't be worked out, shown instead of a spinner that never ends. */
    val statsError: StateFlow<String?> = _statsError.asStateFlow()
    private var lastStats: ListeningStats? = null

    /**
     * Recomputed whenever the listening log grows. Each computation runs to the end (new events
     * during it are folded into one more run), so frequent events can't keep restarting it.
     */
    val stats: StateFlow<ListeningStats?> = combine(repo.db.events().observeCount(), statsRetry) { n, r -> n to r }
        .conflate()
        .map {
            try {
                repo.stats.stats().also { s -> lastStats = s; _statsError.value = null }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("Stats", "Couldn't compute stats", e)
                _statsError.value = "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
                lastStats
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun retryStats() { statsRetry.value++ }

    // ----- Show interest: tidy-up suggestions, "My usual shows", Discover -----

    /**
     * How much each subscribed show gets listened to. Recomputed when the stats, the subscriptions
     * or the Keep choices change.
     */
    val interests: StateFlow<Map<Long, ShowInterest>?> =
        combine(stats, podcasts, repo.discover.choices) { s, p, c -> Triple(s, p, c) }
            .conflate()
            .map { (s, list, choices) ->
                if (s == null) return@map null
                val now = System.currentTimeMillis()
                val releases = repo.db.episodes().releasesSince(now - 365 * LocalDates.DAY_MS).map { Release(it.podcastId, it.publishedAt) }
                ShowInterests.compute(
                    shows = list.map { ShowFacts(it.podcast.id, it.podcast.title, it.podcast.subscribedAt) },
                    releases = releases,
                    histories = s.histories.values,
                    logStartedAt = repo.db.events().firstAt(),
                    kept = choices.kept,
                    now = now,
                )
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val discoverChoices = repo.discover.choices

    fun keepShow(id: Long) = repo.discover.updateChoices {
        it.copy(kept = it.kept + (id to System.currentTimeMillis() + ShowInterests.KEEP_DAYS * LocalDates.DAY_MS))
    }
    fun unkeepShow(id: Long) = repo.discover.updateChoices { it.copy(kept = it.kept - id) }
    fun hideTidyCard() = repo.discover.updateChoices { it.copy(cardHiddenUntil = System.currentTimeMillis() + 30 * LocalDates.DAY_MS) }

    fun unsubscribeAll(ids: List<Long>) = scope.launch {
        _busy.value = "Unsubscribing"
        try {
            ids.forEach { repo.unsubscribe(it) }
        } finally {
            _busy.value = null
        }
        say(if (ids.size == 1) "Unsubscribed" else "Unsubscribed from ${ids.size} shows")
    }

    /** Turns off auto-download for the shows and deletes their downloads, except episodes in Up Next. */
    fun stopDownloads(ids: List<Long>) = scope.launch(Dispatchers.IO) {
        val queued = repo.db.queue().ids().toSet()
        val nothingThere = setOf(DownloadState.NONE, DownloadState.REMOVED)
        var freed = 0L
        ids.forEach { id ->
            repo.db.podcasts().get(id)?.let { p -> if (p.autoDownload) repo.updatePodcast(p.copy(autoDownload = false)) }
            repo.db.episodes().forPodcast(id).filter { it.id !in queued && it.downloadState !in nothingThere }.forEach { e ->
                Downloads.cancel(getApplication(), e.id)
                e.downloadPath?.let { File(it).delete() }
                freed += e.downloadedBytes
                repo.db.episodes().setDownload(e.id, DownloadState.NONE, 0f, null, 0, null)
            }
        }
        say("Auto-download off · ${android.text.format.Formatter.formatShortFileSize(getApplication(), freed)} freed")
    }

    private val _discover = MutableStateFlow<Discovery.Page?>(null)
    /** The Discover page; null until loaded. */
    val discover: StateFlow<Discovery.Page?> = _discover.asStateFlow()
    private val _discoverBusy = MutableStateFlow(false)
    val discoverBusy: StateFlow<Boolean> = _discoverBusy.asStateFlow()
    private var discoverLoadedAt = 0L

    /** Loads Discover, reusing what was found in the last hour unless [force]. */
    fun loadDiscover(force: Boolean = false) = scope.launch {
        if (_discoverBusy.value) return@launch
        if (!force && _discover.value != null && System.currentTimeMillis() - discoverLoadedAt < 3_600_000) return@launch
        _discoverBusy.value = true
        try {
            val s = stats.value ?: repo.stats.stats()
            val shows = repo.db.podcasts().subscribed()
            val interest = interests.value ?: withContext(Dispatchers.Default) {
                ShowInterests.compute(shows.map { ShowFacts(it.id, it.title, it.subscribedAt) }, emptyList(), s.histories.values, null, emptyMap(), System.currentTimeMillis())
            }
            // Starred, clipped and finished episodes say most about taste.
            val heard = s.histories.values.filter(ShowInterests::isHeard)
                .sortedByDescending { it.interest * 10 + if (it.outcome == EpisodeOutcome.FINISHED) 5 else 0 }
                .map { it.episodeId }
            _discover.value = repo.discovery.load(interest, shows, heard)
            discoverLoadedAt = System.currentTimeMillis()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            say("Couldn't load Discover: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            _discoverBusy.value = false
        }
    }

    /** "Not interested": never suggested again. With [forever] false it only leaves this page (just subscribed). */
    fun dismissSuggestion(feedUrl: String, forever: Boolean = true) {
        if (forever) repo.discover.updateChoices { it.copy(dismissed = it.dismissed + feedUrl) }
        val key = Recommendations.feedKey(feedUrl)
        _discover.value = _discover.value?.let { p ->
            p.copy(rows = p.rows.map { r -> r.copy(items = r.items.filter { Recommendations.feedKey(it.show.feedUrl) != key }) }.filter { it.items.isNotEmpty() })
        }
    }

    private val _preview = MutableStateFlow<Pair<String, ParsedPodcast?>?>(null)
    /** The show being previewed from Discover: its feed URL, and the parsed feed once loaded. */
    val preview: StateFlow<Pair<String, ParsedPodcast?>?> = _preview.asStateFlow()

    fun openPreview(feedUrl: String) = scope.launch {
        _preview.value = feedUrl to null
        val parsed = runCatching { repo.discovery.preview(feedUrl) }.getOrNull()
        if (_preview.value?.first == feedUrl) {
            if (parsed == null) { _preview.value = null; say("Couldn't load that show") } else _preview.value = feedUrl to parsed
        }
    }

    fun closePreview() { _preview.value = null }

    fun exportStatsZip(uri: Uri) = scope.launch {
        runCatching { Exporter(getApplication(), repo).writeStatsZip(uri) }
            .onSuccess { say("Stats exported") }
            .onFailure { say("Export failed: ${it.message}") }
    }

    // ----- Nightly export -----
    fun updateExportSettings(transform: (ExportSettings) -> ExportSettings) = scope.launch {
        repo.settings.update { it.copy(export = transform(it.export)) }
        Exports.schedule(getApplication(), repo.settings.current().export)
    }

    fun setExportFolder(uri: Uri) {
        val context = getApplication<Application>()
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val name = uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "the chosen folder"
        updateExportSettings { it.copy(target = ExportTargetKind.FOLDER, folderUri = uri.toString(), folderName = name) }
        say("Export folder set")
    }

    /** Opens Dropbox's consent page; the code it shows is pasted back into [finishDropbox]. */
    fun connectDropbox(appKey: String) = scope.launch {
        val random = java.security.SecureRandom()
        val verifier = DropboxAuth.verifier { random.nextInt(it) }
        val challenge = DropboxAuth.challenge(verifier) {
            java.security.MessageDigest.getInstance("SHA-256").digest(it)
        }
        repo.settings.update { it.copy(export = it.export.copy(dropboxAppKey = appKey, dropboxVerifier = verifier, dropboxRefreshToken = "")) }
        val url = DropboxAuth.authorizeUrl(appKey, challenge)
        runCatching {
            getApplication<Application>().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { say("Couldn't open the browser") }
    }

    fun finishDropbox(code: String) = scope.launch {
        val e = repo.settings.current().export
        runCatching { DropboxTarget.exchange(e.dropboxAppKey, code, e.dropboxVerifier) }
            .onSuccess { token ->
                updateExportSettings { it.copy(target = ExportTargetKind.DROPBOX, dropboxRefreshToken = token, dropboxVerifier = "") }
                say("Dropbox connected")
            }
            .onFailure { say(it.message ?: "Dropbox sign-in failed") }
    }

    fun exportNow(everything: Boolean) {
        val e = settings.value.export
        if (!e.ready) { say("Choose where to export first"); return }
        Exports.runNow(getApplication(), e, everything)
        say("Exporting in the background")
    }
}

/** Progress of on-device chapter making: [done] of [total] chapters. */
data class InsightWork(val episodeId: Long, val done: Int, val total: Int, val downloading: Boolean = false)

enum class ListenAgain { NOW, NEXT, LAST }
