package app.podcastplayer.pc

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.pc.GpuPause
import app.podcastplayer.core.pc.LlmAsk
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcAd
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcJob
import app.podcastplayer.core.pc.PcPerson
import app.podcastplayer.core.pc.PcQueue
import app.podcastplayer.core.pc.PcReason
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.pc.PcSegment
import app.podcastplayer.core.pc.PcStatus
import app.podcastplayer.core.pc.PcWanted
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.Transcripts
import app.podcastplayer.pc.player.Net
import app.podcastplayer.pc.player.Offline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration

/** What the window shows. */
data class HelperUi(
    val config: HelperConfig = HelperConfig(),
    val modelInstalled: Boolean = false,
    /** 0..1 while a model downloads. */
    val modelDownload: Float? = null,
    val forgePause: GpuPause? = null,
    val workingTitle: String? = null,
    val workingProgress: Float = 0f,
    val workingStep: String? = null,
    val queue: List<PcJob> = emptyList(),
    val recent: List<String> = emptyList(),
    val timesRealTime: Float? = null,
    val lastCheck: Long = 0,
    val problem: String? = null,
    /** Models Ollama has installed; null when Ollama isn't answering. */
    val ollamaModels: List<String>? = null,
    /** The Ollama model that will read transcripts, or null when there's none to use. */
    val llmModel: String? = null,
)

/**
 * The helper's work loop: reads the phone's wanted list from Dropbox, transcribes each episode
 * in 10-minute pieces on the graphics card, and writes the transcripts back. Stops at once for
 * Forge or the Pause button, and picks up from the last finished piece.
 */
class Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(HelperUi(config = HelperConfig.load()))
    val ui: StateFlow<HelperUi> = _ui

    /** Asked when an episode is done: true keeps its audio as the player's offline copy. */
    @Volatile var keepAudio: (String) -> Boolean = { false }

    /**
     * The PC's own work when the phone wants nothing: episodes at the top of the PC's Up Next that
     * have an offline copy but no transcript. Done from that copy (so ad times fit what the PC
     * plays) and kept on the PC only.
     */
    @Volatile var ownJobs: () -> List<OwnJob> = { emptyList() }

    /** Episodes (the top of the PC's Up Next) worth going back to when they were read before the model was asked who's in them. */
    @Volatile var nameJobs: () -> List<PcJob> = { emptyList() }

    /** Work the PC does for itself: transcribe [audio] (an offline copy or a saved video) into [resultFile]. */
    class OwnJob(val job: PcJob, val audio: File, val resultFile: File)
    val forge = ForgeGate()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var server: WhisperServer? = null
    private var serverIdleSince = 0L
    private var wanted: PcWanted? = null
    private var remoteDone: Set<String> = emptySet()
    private val failedAt = HashMap<String, Long>()
    private var lastStatus: PcStatus? = null
    private var lastStatusAt = 0L
    private var lastRefresh = 0L

    private val config get() = _ui.value.config
    private fun model() = PcModels.byId(config.model)

    private var ollama = Ollama(config.ollamaUrl)
    private var lastOllamaCheck = 0L

    fun start() {
        refreshModelState()
        scope.launch { runCatching { cleanWork() } }
        scope.launch { refreshOllama() }
        forge.start(scope) { p -> onForgePause(p) }
        scope.launch { forge.pause.collect { p -> _ui.update { it.copy(forgePause = p) }; wake.trySend(Unit) } }
        scope.launch { loop() }
    }

    /** Audio and half-done transcripts of episodes that left the list before they were finished. */
    private fun cleanWork() {
        val cutoff = System.currentTimeMillis() - KEEP_WORK_MS
        listOf(AppFiles.work, AppFiles.partial).flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.lastModified() < cutoff }
            .forEach { it.delete() }
    }

    fun stopAll() {
        server?.stop()
        ollama.cancel()
        ollama.unloadOurs()
        forge.idle()
    }

    fun setConfig(change: (HelperConfig) -> HelperConfig) {
        val c = change(config)
        HelperConfig.save(c)
        _ui.update { it.copy(config = c) }
        if (c.paused) { server?.stop(); ollama.cancel() }
        refreshModelState()
        scope.launch { refreshOllama() }
        wake.trySend(Unit)
    }

    fun checkNow() {
        lastRefresh = 0
        wake.trySend(Unit)
    }

    private fun onForgePause(p: GpuPause) {
        log("Paused by ${p.by}" + (p.reason?.let { ": $it" } ?: ""))
        // Stopping the server ends the running piece and frees the GPU's memory straight away.
        if (p.now) { server?.stop(); ollama.cancel() }
        if (p.unload) scope.launch { ollama.unloadOurs() }
        wake.trySend(Unit)
    }

    private fun refreshModelState() {
        _ui.update { it.copy(modelInstalled = PcModels.file(model()).let { f -> f.exists() && f.length() > 1_000_000 }) }
    }

    fun downloadModel() {
        if (_ui.value.modelDownload != null) return
        val m = model()
        scope.launch {
            _ui.update { it.copy(modelDownload = 0f, problem = null) }
            try {
                downloadUrl(m.url, PcModels.file(m)) { done, total ->
                    _ui.update { it.copy(modelDownload = if (total > 0) done.toFloat() / total else 0f) }
                }
                log("Downloaded ${m.label}")
            } catch (e: Exception) {
                problem("Model download failed: ${e.message}")
            } finally {
                _ui.update { it.copy(modelDownload = null) }
                refreshModelState()
                wake.trySend(Unit)
            }
        }
    }

    private suspend fun loop() {
        while (scope.isActive) {
            val waitMs = try { step() } catch (e: Exception) {
                problem(e.message ?: e.javaClass.simpleName)
                60_000L
            }
            if (waitMs > 0) withTimeoutOrNull(waitMs) { wake.receive() }
        }
    }

    /** One turn of the loop; returns how long to wait before the next. */
    private suspend fun step(): Long {
        val c = config
        val now = System.currentTimeMillis()
        if (!c.dropboxConnected || !_ui.value.modelInstalled) return 5_000
        val dropbox = Dropbox(c.dropboxAppKey, c.dropboxRefreshToken)
        val pause = forge.pausedNow(now)
        if (c.paused || pause != null) {
            if (c.paused || pause?.unload == true) { server?.stop(); ollama.unloadOurs() }
            _ui.update { it.copy(workingTitle = null, workingStep = null) }
            publishStatus(dropbox, paused = true, pausedBy = if (c.paused) "you" else pause?.by, pausedUntil = pause?.untilMs)
            return 2_000
        }
        if (now - lastRefresh > REFRESH_MS) refresh(dropbox)
        val done = remoteDone + Done.keys(wantedJobs())
        val pending = PcQueue.pending(wanted, done, failedAt, now)
        _ui.update { it.copy(queue = pending) }
        // Order: the phone's Up Next, then the PC's own (its Up Next and videos picked by hand),
        // then the phone's usual shows (which can be a long list).
        val phoneUpNext = pending.any { it.reason == PcReason.UP_NEXT }
        val own = if (!phoneUpNext) runCatching { ownJobs() }.getOrDefault(emptyList())
            .firstOrNull { j -> failedAt[j.resultFile.path]?.let { now - it >= PcQueue.RETRY_MS } ?: true } else null
        if (own != null) {
            process(dropbox, own.job, own = own)
            serverIdleSince = System.currentTimeMillis()
            return 0
        }
        val job = pending.firstOrNull()
        if (job == null) {
            if (namePeople(dropbox, now)) return 0
            // Nothing to do: give the graphics memory back after a while.
            if (server?.running == true && now - serverIdleSince > IDLE_UNLOAD_MS) server?.stop()
            publishStatus(dropbox)
            return REFRESH_MS
        }
        process(dropbox, job)
        serverIdleSince = System.currentTimeMillis()
        return 0
    }

    private fun wantedJobs(): List<PcJob> = wanted?.jobs.orEmpty()

    /** Asks Ollama which models it has and picks the one to use. */
    fun refreshOllama() {
        val c = config
        val now = System.currentTimeMillis()
        lastOllamaCheck = now
        if (!c.ollamaUrl.equals(ollamaUrlInUse, ignoreCase = true)) { ollama = Ollama(c.ollamaUrl); ollamaUrlInUse = c.ollamaUrl }
        val models = ollama.models()
        _ui.update { it.copy(ollamaModels = models?.keys?.toList(), llmModel = models?.let { m -> LlmPass.pickModel(m.keys.toList(), c.llmModel, m) }) }
    }
    private var ollamaUrlInUse = config.ollamaUrl

    private fun refresh(dropbox: Dropbox) {
        wanted = PcWanted.parse(dropbox.readText(PcFiles.WANTED))
        remoteDone = dropbox.list(PcFiles.RESULTS).mapNotNull { PcFiles.keyOf(it.path) }.toSet()
        lastRefresh = System.currentTimeMillis()
        _ui.update { it.copy(lastCheck = lastRefresh, problem = null) }
    }

    @Serializable
    private data class Partial(val model: String, val audioBytes: Long, val doneMs: Long, val computeMs: Long, val segments: List<PcSegment>)

    private suspend fun process(dropbox: Dropbox, job: PcJob, own: OwnJob? = null) {
        val m = model()
        val title = job.title.ifBlank { "Untitled episode" }
        _ui.update { it.copy(workingTitle = title, workingProgress = 0f, workingStep = "Getting the audio") }
        publishStatus(dropbox, working = job, force = true)
        if (own == null && sendLocal(dropbox, job, title)) return
        redoReason(job, own)?.let { log("Doing again: $title ($it)") }
        try {
            val (audio, fromBackup) = if (own != null) (own.audio.takeIf { it.exists() } ?: throw IOException("The file is gone")) to false
            else audioFor(dropbox, job)
            val bytes = audio.length()
            val durationMs = Ffmpeg.durationMs(audio) ?: job.durationMs ?: throw IOException("Couldn't tell how long the episode is")
            val partialFile = File(AppFiles.partial, if (own != null) "${own.resultFile.parentFile.name}-${job.key}.json" else "${job.key}.json")
            val partial = runCatching { PcFiles.json.decodeFromString(Partial.serializer(), partialFile.readText()) }.getOrNull()
                ?.takeIf { it.model == m.id && it.audioBytes == bytes }
            val segments = ArrayList(partial?.segments.orEmpty())
            var doneMs = partial?.doneMs ?: 0L
            var computeMs = partial?.computeMs ?: 0L
            val srv = server?.takeIf { s -> s.running } ?: WhisperServer(PcModels.file(m)).also { server?.stop(); server = it }
            val wav = File(AppFiles.work, "${job.key}.wav")
            val language = job.language ?: if (m.englishOnly) "en" else null
            while (doneMs < durationMs) {
                if (config.paused || forge.pausedNow() != null) return
                val length = minOf(CHUNK_MS, durationMs - doneMs)
                _ui.update { it.copy(workingStep = "Transcribing", workingProgress = doneMs.toFloat() / durationMs) }
                Ffmpeg.slice(audio, doneMs, length, wav)
                val started = System.currentTimeMillis()
                forge.busy("whisper", m.id)
                val result = try { srv.transcribe(wav, doneMs, language) } finally { forge.idle() }
                    ?: return // Stopped for a pause: resumes from doneMs.
                computeMs += System.currentTimeMillis() - started
                segments += result.filter { it.startMs >= doneMs - 1_000 }
                doneMs += length
                AppFiles.writeAtomic(partialFile, PcFiles.json.encodeToString(Partial.serializer(), Partial(m.id, bytes, doneMs, computeMs, segments)))
                recordSpeed(length, System.currentTimeMillis() - started)
                publishStatus(dropbox, working = job, progress = doneMs.toFloat() / durationMs)
            }
            wav.delete()
            if (segments.isEmpty()) throw IOException("No speech found")
            val merged = Transcripts.merge(Transcripts.normalize(segments.map { TranscriptSegment(it.startMs, it.endMs, it.text) }, durationMs))
            // Second pass: a local language model reads the transcript. Optional: without Ollama the
            // transcript still goes to the phone, which finds ads with its own rules.
            // Ask Ollama which models it has only now, when there's something to read: a regular
            // check while idle shows up in GPU monitors as the app using the models.
            if (config.llmEnabled && System.currentTimeMillis() - lastOllamaCheck > OLLAMA_CHECK_MS) refreshOllama()
            val llm = _ui.value.llmModel?.takeIf { config.llmEnabled }
            val insights = if (llm == null) null else try {
                readWithLlm(job, merged, durationMs, llm)
            } catch (e: LlmStopped) {
                return // Paused: the transcript is saved, so this resumes at the reading step.
            } catch (e: IOException) {
                log("Ollama: ${e.message}; sending the transcript without its reading")
                null
            }
            val out = PcResult(
                key = job.key, feedUrl = job.feedUrl, guid = job.guid, audioBytes = bytes,
                fromBackup = fromBackup, model = m.id, createdAt = System.currentTimeMillis(),
                computeMs = computeMs, audioMs = durationMs,
                segments = merged.map { PcSegment(it.startMs, it.endMs, it.text) },
                llmModel = insights?.model, ads = insights?.ads, chapters = insights?.chapters, summary = insights?.summary, people = insights?.people,
            )
            runCatching { AppFiles.writeAtomic(own?.resultFile ?: File(AppFiles.results, "${job.key}.json"), out.toJson()) }
            Net.resultArrived()
            partialFile.delete()
            if (own == null) {
                _ui.update { it.copy(workingStep = "Sending to the phone") }
                dropbox.write(PcFiles.result(job.key), out.toJson())
                Done.add(job.key, out.fromBackup)
                remoteDone = remoteDone + job.key
                // Keep the audio for listening when the episode is near the top of Up Next: it is the
                // very file the ad times were found in.
                if (!(keepAudio(job.key) && Offline.adopt(job.key, audio))) audio.delete()
            }
            log("Done: $title (${durationMs / 60_000} min in ${computeMs / 1000} s)")
            _ui.update { it.copy(recent = (listOf(title) + it.recent).take(20)) }
        } catch (e: Exception) {
            failedAt[own?.resultFile?.path ?: job.key] = System.currentTimeMillis()
            problem("$title: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            _ui.update { it.copy(workingTitle = null, workingStep = null, workingProgress = 0f) }
        }
    }

    /**
     * The PC already transcribed this episode for itself from the publisher's file, and the phone
     * has no copy of its own to offer: that's the same audio, so send the result instead of redoing it.
     */
    private fun sendLocal(dropbox: Dropbox, job: PcJob, title: String): Boolean {
        if (job.backupPath != null) return false
        val local = File(AppFiles.results, "${job.key}.json").takeIf { it.exists() } ?: return false
        val result = runCatching { PcResult.parse(local.readText()) }.getOrNull() ?: return false
        if (result.fromBackup || result.segments.isEmpty()) return false
        return try {
            _ui.update { it.copy(workingStep = "Sending to the phone") }
            dropbox.write(PcFiles.result(job.key), result.toJson())
            Done.add(job.key, false)
            remoteDone = remoteDone + job.key
            log("Sent the PC's own transcript of $title (no second run)")
            true
        } catch (e: Exception) {
            false
        } finally {
            _ui.update { it.copy(workingTitle = null, workingStep = null, workingProgress = 0f) }
        }
    }

    /** Why an episode that was finished before is being done again, so the log can say. */
    private fun redoReason(job: PcJob, own: OwnJob?): String? = when {
        own != null -> null
        Done.has(job.key) && job.backupPath != null -> "the phone's own copy arrived, so the ad times will match what it plays"
        Done.has(job.key) -> "the phone asked for it again"
        File(AppFiles.results, "${job.key}.json").exists() -> "the phone asked for it after the PC did it for itself"
        else -> null
    }

    private class Insights(val model: String, val ads: List<PcAd>, val people: List<PcPerson>?, val chapters: List<AutoChapter>, val summary: String?)

    /**
     * Has the Ollama model read the transcript: ad breaks first (the chapters keep clear of them),
     * then a title for each chapter, then a short summary from the chapter notes.
     */
    private fun readWithLlm(job: PcJob, lines: List<TranscriptSegment>, durationMs: Long, model: String): Insights {
        val started = System.currentTimeMillis()
        val windows = LlmPass.adWindows(lines)
        val found = ArrayList<PcAd>()
        windows.forEachIndexed { i, w ->
            _ui.update { it.copy(workingStep = "Checking for ads ($model)", workingProgress = i.toFloat() / windows.size) }
            found += LlmPass.parseAds(ask(model, LlmPass.adAsk(w, job.podcastTitle, job.title)), w, lines)
        }
        val ads = LlmPass.mergeAds(found, AdDetector.detect(lines))
        val people = askPeople(model, job, lines, ads)
        val chunks = AutoChapters.chunks(lines, LlmPass.adsForChapters(ads), durationMs)
        val notes = chunks.mapIndexed { i, c ->
            _ui.update { it.copy(workingStep = "Naming chapters ($model)", workingProgress = i.toFloat() / chunks.size) }
            if (c.ad) null else LlmPass.parseChapter(ask(model, LlmPass.chapterAsk(c, job.podcastTitle, job.title)))
        }
        _ui.update { it.copy(workingStep = "Writing a summary ($model)", workingProgress = 1f) }
        val summary = notes.filterNotNull().takeIf { it.isNotEmpty() }
            ?.let { LlmPass.parseSummary(ask(model, LlmPass.summaryAsk(it, job.podcastTitle, job.title))) }
        log("Read with $model: ${ads.size} ad breaks, ${chunks.size} chapters in ${(System.currentTimeMillis() - started) / 1000} s")
        // Give the graphics memory back now rather than holding the model for minutes after the last ask.
        ollama.unloadOurs()
        return Insights(model, ads, people, LlmPass.chapters(chunks, notes), summary)
    }

    /** Who speaks in the episode, for naming its voices. Null if the model couldn't say; the rest of the reading matters more. */
    private fun askPeople(model: String, job: PcJob, lines: List<TranscriptSegment>, ads: List<PcAd>): List<PcPerson>? {
        _ui.update { it.copy(workingStep = "Working out who's talking ($model)", workingProgress = 1f) }
        val notes = job.notes ?: runCatching { Net.feedEpisode(job.feedUrl, job.guid)?.showNotesHtml?.let { HtmlText.toMarkdown(it).take(LlmPass.NOTES_CHARS) } }.getOrNull()
        return try {
            LlmPass.parsePeople(ask(model, LlmPass.peopleAsk(lines, ads, job.podcastTitle, job.title, notes)), lines, ads, job.podcastTitle, job.title, notes)
        } catch (e: LlmStopped) {
            throw e
        } catch (e: IOException) {
            log("Ollama couldn't say who's talking: ${e.message}")
            null
        }
    }

    /**
     * With nothing else to do: one short question about an Up Next episode that was read before
     * the model was asked who's in it. Each episode is only gone back to once. True if one was done.
     */
    private fun namePeople(dropbox: Dropbox, now: Long): Boolean {
        if (!config.llmEnabled) return false
        for (job in runCatching { nameJobs() }.getOrDefault(emptyList())) {
            val file = File(AppFiles.results, "${job.key}.json").takeIf { it.exists() } ?: continue
            val retry = "people-${job.key}"
            if (failedAt[retry]?.let { now - it < PcQueue.RETRY_MS } == true) continue
            val r = runCatching { PcResult.parse(file.readText()) }.getOrNull() ?: continue
            if (r.llmModel == null || r.people != null) continue
            if (now - lastOllamaCheck > OLLAMA_CHECK_MS) refreshOllama()
            val model = _ui.value.llmModel ?: return false
            _ui.update { it.copy(workingTitle = job.title.ifBlank { "Untitled episode" }) }
            try {
                val lines = r.segments.map { TranscriptSegment(it.startMs, it.endMs, it.text) }
                val people = askPeople(model, job, lines, r.ads.orEmpty())
                ollama.unloadOurs()
                if (people == null) { failedAt[retry] = now; return true }
                val out = r.copy(people = people)
                // The phone needs it too when the transcript it has came from here.
                if (Done.has(job.key)) dropbox.write(PcFiles.result(job.key), out.toJson())
                AppFiles.writeAtomic(file, out.toJson())
                Net.resultArrived()
                log("Named ${people.size} people in ${job.title}")
            } catch (e: LlmStopped) {
                // Paused: asked again afterwards.
            } catch (e: IOException) {
                failedAt[retry] = now
                log("Couldn't save who's talking in ${job.title}: ${e.message}")
            } finally {
                _ui.update { it.copy(workingTitle = null, workingStep = null, workingProgress = 0f) }
            }
            return true
        }
        return false
    }

    /** One request to Ollama, marked busy for Forge; stops before starting if a pause is on. */
    private fun ask(model: String, a: LlmAsk): String {
        if (config.paused || forge.pausedNow() != null) throw LlmStopped()
        forge.busy("ollama", model)
        try {
            return ollama.chat(model, a)
        } finally {
            forge.idle()
        }
    }

    /**
     * The phone's own backed-up file when there is one (same ads, same times), else the publisher's.
     * The second value is true only when it really is the phone's file. An episode that's already
     * done is only worth doing again from that file, so then a missing backup is an error (tried
     * again later) rather than another run on the publisher's copy.
     */
    private fun audioFor(dropbox: Dropbox, job: PcJob): Pair<File, Boolean> {
        val ext = (job.backupPath ?: job.audioUrl).substringBefore('?').substringAfterLast('.', "mp3").take(5).lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "mp3"
        val backup = job.backupPath
        if (backup != null) {
            val file = File(AppFiles.work, "${job.key}-backup.$ext")
            fun isPhones() = file.length() > 0 && (job.phoneBytes == null || file.length() == job.phoneBytes)
            if (isPhones()) return file to true
            try {
                dropbox.download(backup, file)
                if (isPhones()) return file to true
                file.delete()
                throw IOException("it isn't the phone's current download yet")
            } catch (e: IOException) {
                if (Done.has(job.key)) throw IOException("The phone's copy isn't available (${e.message}); trying again later")
                log("Backup copy not available, using the publisher's: ${e.message}")
            }
        }
        val file = File(AppFiles.work, "${job.key}.$ext")
        if (file.length() > 0) return file to false
        downloadUrl(job.audioUrl, file) { _, _ -> }
        return file to false
    }

    /**
     * Podcast audio links usually go through several tracking redirects, and some of them
     * hop from https to http, which the JDK client refuses to follow on its own. Follow
     * them here, up to [MAX_REDIRECTS] hops.
     */
    private fun openFollowingRedirects(url: String): HttpResponse<java.io.InputStream> {
        var uri = URI(url)
        repeat(MAX_REDIRECTS) {
            val resp = audioHttp.send(
                HttpRequest.newBuilder(uri).header("User-Agent", "PodcastPlayer").timeout(Duration.ofHours(1)).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val location = resp.headers().firstValue("Location").orElse(null)
            if (resp.statusCode() !in 300..399 || location == null) return resp
            resp.body().close()
            uri = uri.resolve(location.trim().replace(" ", "%20"))
        }
        throw IOException("Too many redirects for the audio")
    }

    private fun downloadUrl(url: String, dest: File, progress: (Long, Long) -> Unit) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        val resp = openFollowingRedirects(url)
        if (resp.statusCode() !in 200..299) {
            resp.body().close()
            throw IOException("HTTP ${resp.statusCode()} for the audio")
        }
        val total = resp.headers().firstValueAsLong("Content-Length").orElse(-1)
        // A cut-off download leaves no half file behind in the work folder.
        try {
            resp.body().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 4_000_000) { lastReport = done; progress(done, total) }
                    }
                }
            }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    private fun recordSpeed(audioMs: Long, computeMs: Long) {
        if (audioMs < 30_000 || computeMs <= 0) return
        val x = audioMs.toFloat() / computeMs
        _ui.update { it.copy(timesRealTime = it.timesRealTime?.let { prev -> prev * 0.7f + x * 0.3f } ?: x) }
    }

    /** Tells the phone what the PC is doing, when it changes and every few minutes. */
    private fun publishStatus(
        dropbox: Dropbox,
        paused: Boolean = false,
        pausedBy: String? = null,
        pausedUntil: Long? = null,
        working: PcJob? = null,
        progress: Float = 0f,
        force: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        val s = PcStatus(
            app = AppFiles.appVersion, ts = now, paused = paused, pausedBy = pausedBy, pausedUntil = pausedUntil,
            working = working?.key, workingTitle = working?.title, workingProgress = progress,
            queued = _ui.value.queue.size, timesRealTime = _ui.value.timesRealTime, model = model().id,
            llmModel = _ui.value.llmModel?.takeIf { config.llmEnabled }, problem = _ui.value.problem,
        )
        val prev = lastStatus
        val same = prev != null && prev.copy(ts = 0, workingProgress = 0f) == s.copy(ts = 0, workingProgress = 0f)
        if (!force && same && now - lastStatusAt < STATUS_EVERY_MS) return
        runCatching { dropbox.write(PcFiles.STATUS, s.toJson()) }
            .onSuccess { lastStatus = s; lastStatusAt = now }
    }

    private fun problem(message: String) {
        log("Problem: $message")
        _ui.update { it.copy(problem = message) }
    }

    fun log(line: String) {
        runCatching {
            val f = AppFiles.logFile
            if (f.length() > 2_000_000) f.delete()
            f.appendText("${java.time.Instant.now()} $line\n")
        }
    }

    /** Episodes finished on this PC, remembered so a result the phone has tidied away isn't redone. */
    private object Done {
        private val map: MutableMap<String, Boolean> by lazy {
            runCatching {
                PcFiles.json.decodeFromString(MapSerializer(String.serializer(), Boolean.serializer()), AppFiles.doneFile.readText()).toMutableMap()
            }.getOrDefault(mutableMapOf())
        }

        /** Size of the audio each kept result was made from, read once per version of the file. */
        private val usedBytes = HashMap<String, Pair<Long, Long?>>()

        private fun usedBytes(key: String): Long? {
            val f = File(AppFiles.results, "$key.json")
            val at = f.lastModified()
            if (at == 0L) return null
            usedBytes[key]?.takeIf { it.first == at }?.let { return it.second }
            val bytes = runCatching { PcResult.parse(f.readText()) }.getOrNull()?.audioBytes
            usedBytes[key] = at to bytes
            return bytes
        }

        /** Done keys, without the ones to do again from the phone's own copy (see [PcQueue.redo]). */
        @Synchronized
        fun keys(jobs: List<PcJob>): Set<String> {
            val redo = jobs.filter { j -> map[j.key]?.let { PcQueue.redo(j, it, if (it) usedBytes(j.key) else null) } == true }.map { it.key }.toSet()
            return map.keys - redo
        }

        @Synchronized
        fun has(key: String): Boolean = key in map

        @Synchronized
        fun add(key: String, fromBackup: Boolean) {
            map[key] = fromBackup
            // Keep the file small: the newest few thousand are plenty.
            if (map.size > 5000) map.keys.take(map.size - 5000).forEach { map.remove(it) }
            AppFiles.writeAtomic(AppFiles.doneFile, PcFiles.json.encodeToString(MapSerializer(String.serializer(), Boolean.serializer()), map))
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 10

        /** Redirects are followed by hand in [openFollowingRedirects]. */
        private val audioHttp: java.net.http.HttpClient = java.net.http.HttpClient.newBuilder()
            .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(30))
            .build()
        const val CHUNK_MS = 10 * 60_000L
        const val REFRESH_MS = 60_000L
        const val STATUS_EVERY_MS = 5 * 60_000L
        const val IDLE_UNLOAD_MS = 10 * 60_000L
        const val KEEP_WORK_MS = 7 * 24 * 60 * 60_000L
        const val OLLAMA_CHECK_MS = 5 * 60_000L
    }
}
