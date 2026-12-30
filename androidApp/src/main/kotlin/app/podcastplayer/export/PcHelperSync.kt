package app.podcastplayer.export

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.books.syncBooks
import app.podcastplayer.music.syncMusic
import app.podcastplayer.core.export.AudioBackupMode
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcAiAds
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcImport
import app.podcastplayer.core.pc.PcJob
import app.podcastplayer.core.pc.PcMatch
import app.podcastplayer.core.pc.PcReason
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.pc.PcStatus
import app.podcastplayer.core.pc.PcWanted
import app.podcastplayer.core.transcript.TranscribePlan.Need
import app.podcastplayer.core.transcript.TranscribePlan.Tier
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.EpisodeInsightEntity
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.data.ExportTargetKind
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.diagnostics.CrashLog
import app.podcastplayer.transcribe.TranscribeQueue
import app.podcastplayer.transcribe.Transcription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The phone's side of the PC helper (see docs/PC-HELPER.md): every half hour it picks up
 * transcripts the PC made, tells the PC which episodes it wants next, and notes whether the
 * PC is running. While the PC is running and not paused, the phone leaves those episodes to it.
 */
object PcHelper {
    private const val PERIODIC = "pc-helper"
    private const val NOW = "pc-helper-now"
    private const val PREFS = "pc_helper"

    /** The PC's last status, for the Settings card. */
    val status = MutableStateFlow<PcStatus?>(null)

    fun enabled(s: ExportSettings): Boolean = s.pcHelper && s.target == ExportTargetKind.DROPBOX && s.dropboxConnected

    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()

    fun schedule(context: Context, s: ExportSettings) {
        val wm = WorkManager.getInstance(context)
        if (!enabled(s) && !PhoneSync.enabled(s)) {
            wm.cancelUniqueWork(PERIODIC)
            return
        }
        val req = PeriodicWorkRequestBuilder<PcHelperWorker>(30, TimeUnit.MINUTES).setConstraints(constraints).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        // And once now (app start, or the switch just turned on), so the PC hears soon.
        wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<PcHelperWorker>().setConstraints(constraints).build())
    }

    fun runNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<PcHelperWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /** Last known status, read from disk when the app starts. */
    fun lastStatus(context: Context): PcStatus? =
        status.value ?: PcStatus.parse(prefs(context).getString("status", null))?.also { status.value = it }

    /** Episodes the phone has handed to the PC. */
    private fun handedOver(context: Context): Set<Long> =
        prefs(context).getString("handed", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }.toSet()

    /**
     * True when the phone should skip [episodeId] for now: the PC has it on its list and is
     * running. Episodes you ask for yourself are never held back.
     */
    suspend fun leaveToPc(context: Context, episodeId: Long): Boolean {
        val s = (context.applicationContext as PodcastApp).repository.settings.current().export
        if (!enabled(s)) return false
        val st = lastStatus(context) ?: return false
        return st.takingWork(System.currentTimeMillis()) && episodeId in handedOver(context)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val lock = Mutex()

    data class Outcome(val imported: Int, val wanted: Int)

    suspend fun sync(context: Context): Outcome = lock.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext as PodcastApp
            val repo = app.repository
            val settings = repo.settings.current()
            if (!enabled(settings.export)) return@withContext Outcome(0, 0)
            val target = DropboxTarget(settings.export.dropboxAppKey, settings.export.dropboxRefreshToken)

            // 1. What the PC is up to.
            val st = PcStatus.parse(target.readText(PcFiles.STATUS))
            status.value = st
            prefs(context).edit().putString("status", st?.toJson()).apply()

            // 2. Transcripts the PC made: fetch, then use them once the phone has the episode.
            val cache = File(context.filesDir, "pc-results").apply { mkdirs() }
            target.list(PcFiles.RESULTS).forEach { path ->
                val key = PcFiles.keyOf(path) ?: return@forEach
                // Also when one is waiting here already: the PC has done the episode again since. Saved whole or not at all.
                val part = File(cache, "$key.part")
                part.writeText(target.readText(path) ?: return@forEach)
                // Tidy the shared folder once the phone has its own copy (kept until it's used).
                if (part.renameTo(File(cache, "$key.json"))) target.delete(path)
            }
            var imported = 0
            val used = File(cache, "used").apply { mkdirs() }
            cache.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }.forEach { f ->
                val r = PcResult.parse(runCatching { f.readText() }.getOrNull())
                if (r == null) { f.delete(); return@forEach }
                when (import(app, r)) {
                    // Kept a while: if something replaces the transcript before it's final, it's put back.
                    true -> { imported++; f.copyTo(File(used, f.name), overwrite = true); f.delete() }
                    false -> f.delete()
                    null -> if (System.currentTimeMillis() - f.lastModified() > PcImport.KEEP_MS) f.delete()
                }
            }
            used.listFiles().orEmpty().forEach { f ->
                if (System.currentTimeMillis() - f.lastModified() > PcImport.KEEP_MS) { f.delete(); return@forEach }
                val r = PcResult.parse(runCatching { f.readText() }.getOrNull()) ?: run { f.delete(); return@forEach }
                if (lost(app, r) && import(app, r) == true) imported++
            }

            // 3. What the phone wants next, in its own order.
            val usual = TranscribeQueue.usualShows(context)
            val backedUp = AudioBackupRunner(context, repo).backedUp(target)
            val podcasts = repo.db.podcasts().all().associateBy { it.id }
            val waitForCopy = settings.export.audio == AudioBackupMode.KEPT_AND_UP_NEXT.name
            val queue = TranscribeQueue.build(context, settings, usual)
            fun fileBytes(en: TranscribeQueue.Entry): Long? = en.episode.downloadPath?.let(::File)?.takeIf { en.downloaded }?.length()
            // A backup made before the episode was downloaded (again) can be another copy, with other ads:
            // it's only offered once the phone's own file has been sent.
            val backups = queue.mapNotNull { en ->
                backedUp[en.episode.id]?.takeIf { (_, sent) -> sent.sameFile(fileBytes(en)) }?.let { (path, _) -> en.episode.id to path }
            }.toMap()
            val jobs = queue
                .filter { it.need == Need.TRANSCRIBE || it.need == Need.UPGRADE }
                // With Up Next audio backed up, the PC waits for the phone's own copy of a downloaded
                // episode: the publisher's copy has other ads, so its ad times wouldn't fit the phone's file.
                .filterNot { waitForCopy && it.tier == Tier.UP_NEXT && it.downloaded && it.episode.id !in backups }
                // Already has a transcript of another copy: only worth redoing from the phone's own file.
                .filterNot { (it.transcript?.source == TranscriptSource.PC_TEXT || it.transcript?.source == TranscriptSource.OTHER_COPY) && it.episode.id !in backups }
                .mapNotNull { en ->
                    val e = en.episode
                    val feed = podcasts[e.podcastId]?.feedUrl ?: return@mapNotNull null
                    PcJob(
                        key = PcFiles.key(feed, e.guid),
                        feedUrl = feed,
                        guid = e.guid,
                        podcastTitle = podcasts[e.podcastId]?.title.orEmpty(),
                        title = e.title,
                        publishedAt = e.publishedAt,
                        durationMs = e.durationSec?.let { it * 1000 },
                        audioUrl = e.audioUrl,
                        backupPath = backups[e.id],
                        phoneBytes = fileBytes(en),
                        reason = if (en.tier == Tier.UP_NEXT) PcReason.UP_NEXT else PcReason.USUAL,
                        notes = HtmlText.toMarkdown(e.showNotes).take(LlmPass.NOTES_CHARS).ifBlank { null },
                    ) to e.id
                }
            val wanted = PcWanted(writtenAt = System.currentTimeMillis(), jobs = jobs.map { it.first })
            val previous = PcWanted.parse(prefs(context).getString("wanted", null))
            if (!wanted.sameJobs(previous)) {
                target.write(PcFiles.WANTED, wanted.toJson().toByteArray())
                prefs(context).edit().putString("wanted", wanted.toJson()).apply()
            }
            prefs(context).edit().putString("handed", jobs.joinToString(",") { it.second.toString() }).apply()
            // Anything the PC can't get to (it's off or paused) goes back to the phone's own queue.
            if (st?.takingWork(System.currentTimeMillis()) != true) Transcription.schedule(context)
            Outcome(imported, jobs.size)
        }
    }

    /** True if used, false if it can't be used (dropped), null to keep it for later. */
    private suspend fun import(app: PodcastApp, r: PcResult): Boolean? {
        val db = app.repository.db
        val podcast = db.podcasts().byFeedUrl(r.feedUrl) ?: return false
        val e = db.episodes().find(podcast.id, r.guid, "\u0000") ?: return false
        val have = db.transcripts().get(e.id)
        // The listener deleted this episode's transcript: it doesn't come back from the PC either.
        if (have?.status == TranscriptStatus.DELETED) return false
        val bytes = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() }?.length()
        // The phone had started on it too and was first: the PC's is still the better one, with its ads and summary.
        val betterThanOurs = have?.source == TranscriptSource.ON_DEVICE && PcImport.match(r, bytes) == PcMatch.EXACT
        if (have?.status == TranscriptStatus.DONE && TranscriptSource.matchesFile(have.source) && !betterThanOurs) {
            // The PC went back to say who's in an episode it had already done.
            if (r.people != null && have.source == TranscriptSource.PC && app.repository.voiceNames.people(e.id) == null) savePeople(app, e, r)
            return false
        }
        val segments = r.segments.map { TranscriptSegment(it.startMs, it.endMs, it.text) }
        if (segments.isEmpty()) return false
        val store = app.repository.transcripts
        return when (PcImport.match(r, bytes)) {
            PcMatch.EXACT -> {
                val ads = r.ads
                store.save(e.id, segments, TranscriptSource.PC, PcAiAds.detail(r.model, r.llmModel.takeIf { ads != null }))
                if (ads != null) store.saveAiAds(e.id, LlmPass.toAdSegments(ads))
                saveInsights(app, e.id, r, withChapters = true)
                savePeople(app, e, r)
                true
            }
            PcMatch.OTHER_COPY -> {
                // Readable either way; a publisher transcript is kept if there is one.
                if (have?.status != TranscriptStatus.DONE) store.save(e.id, segments, TranscriptSource.PC_TEXT, r.model)
                // The summary holds for any copy; chapter times would be off by the other copy's ads.
                saveInsights(app, e.id, r, withChapters = false)
                savePeople(app, e, r)
                true
            }
            PcMatch.WAIT -> null
        }
    }

    /** Who the PC's model says is in the episode; when they speak only counts for the phone's own file. */
    private suspend fun savePeople(app: PodcastApp, e: EpisodeEntity, r: PcResult) {
        val people = r.people ?: return
        val bytes = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() }?.length()
        val exact = PcImport.match(r, bytes) == PcMatch.EXACT
        app.repository.voiceNames.savePeople(e.id, if (exact) people else people.map { it.copy(spoken = emptyList()) })
    }

    /** True when a PC transcript the phone used is gone (replaced by an unfinished run). */
    private suspend fun lost(app: PodcastApp, r: PcResult): Boolean {
        val db = app.repository.db
        val podcast = db.podcasts().byFeedUrl(r.feedUrl) ?: return false
        val e = db.episodes().find(podcast.id, r.guid, "\u0000") ?: return false
        return db.transcripts().get(e.id)?.status != TranscriptStatus.DONE
    }

    /** The PC model's summary and chapters, shown where the phone's own (Gemini Nano) ones go. */
    private suspend fun saveInsights(app: PodcastApp, episodeId: Long, r: PcResult, withChapters: Boolean) {
        val chapters = if (withChapters) r.chapters.orEmpty() else emptyList()
        if (r.summary == null && chapters.isEmpty()) return
        app.repository.db.insights().save(EpisodeInsightEntity(episodeId, r.summary, AutoChapters.encode(chapters)))
    }
}

class PcHelperWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = CrashLog.during("pc-helper") {
        // Each by itself: trouble with the PC's transcripts mustn't keep your place from being shared.
        val helped = worked { PcHelper.sync(applicationContext) }
        val synced = worked {
            val s = (applicationContext as PodcastApp).repository.settings.current().export
            if (PhoneSync.enabled(s)) PhoneSync.sync(applicationContext, DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken))
        }
        val booked = worked { (applicationContext as PodcastApp).syncBooks() }
        val sung = worked { (applicationContext as PodcastApp).syncMusic() }
        val told = worked {
            val s = (applicationContext as PodcastApp).repository.settings.current().export
            if (PhoneSync.enabled(s)) StorageReport.share(applicationContext as PodcastApp, DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken))
        }
        when {
            helped && synced && booked && sung && told -> Result.success()
            runAttemptCount < 2 -> Result.retry()
            else -> Result.failure()
        }
    }

    private suspend fun worked(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("PcHelper", "Couldn't sync", e)
        false
    }
}
