package app.podcastplayer.export

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.BuildConfig
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.export.Backups
import app.podcastplayer.core.export.EpisodePage
import app.podcastplayer.core.export.EpisodeStateRecord
import app.podcastplayer.core.export.ExportBuilder
import app.podcastplayer.core.export.ExportFile
import app.podcastplayer.core.export.ExportInput
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.export.LibraryExport
import app.podcastplayer.core.export.PodcastRecord
import app.podcastplayer.core.export.TranscriptFiles
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.StatsCsv
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.ExportSettings
import app.podcastplayer.data.ExportTargetKind
import app.podcastplayer.data.Repository
import app.podcastplayer.data.StatsStore
import app.podcastplayer.data.TranscriptStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds the export (pages, stats, open data) and sends what changed to the chosen target. */
class Exporter(private val context: Context, private val repo: Repository) {

    data class Outcome(val written: Int, val deleted: Int, val total: Int)

    /** Every file of the export, by path; each text is made when it's asked for. */
    private suspend fun files(
        loaded: StatsStore.Loaded,
        includeTranscripts: Boolean,
        transcriptCount: Int,
        now: Long,
    ): Map<String, ExportFile> = withContext(Dispatchers.IO) {
        val db = repo.db
        val stats = loaded.stats
        val clips = db.clips().all()
        val clipRecords = clips.map { repo.clips.record(it) }
        val clipsByEpisode = clips.zip(clipRecords).groupBy({ it.first.episodeId }, { it.second })

        // A page for every episode that was listened to, starred or clipped.
        val pageIds = stats.histories.values
            .filter { it.audioMs >= ListeningStats.STARTED_MS || it.info?.favourite == true }
            .map { it.episodeId }.toSet() + clipsByEpisode.keys
        val pages = pageIds.mapNotNull { id ->
            loaded.infos[id]?.let { EpisodePage(info = it, clips = clipsByEpisode[id].orEmpty(), history = stats.histories[id]) }
        }

        val podcasts = db.podcasts().all()
        val feedById = podcasts.associate { it.id to it.feedUrl }
        val library = LibraryExport(
            exportedAtMillis = now,
            podcasts = podcasts.map { PodcastRecord(it.feedUrl, it.title, it.author, it.subscribedAt, it.speed, it.autoSkipAds) },
            episodes = db.stats().episodesWithState().mapNotNull { e ->
                val feed = feedById[e.podcastId] ?: return@mapNotNull null
                EpisodeStateRecord(feed, e.guid, e.title, e.publishedAt, e.played, e.playedAt, e.positionMs, e.favourite)
            },
        )

        withContext(Dispatchers.Default) {
            ExportBuilder.files(
                ExportInput(
                    stats = stats,
                    events = loaded.events,
                    infos = loaded.infos,
                    pages = pages,
                    complete = { complete(it, includeTranscripts) },
                    clips = clipRecords,
                    opml = repo.exportOpml(),
                    library = library,
                    zone = repo.stats.zone,
                    nowMillis = now,
                    appVersion = BuildConfig.VERSION_NAME,
                    transcriptCount = transcriptCount,
                )
            )
        }
    }

    /** Adds what makes a page big: the show notes, chapters and transcript. */
    private suspend fun complete(page: EpisodePage, includeTranscripts: Boolean): EpisodePage = withContext(Dispatchers.IO) {
        val e = repo.db.episodes().get(page.info.id) ?: return@withContext page
        val t = if (includeTranscripts) repo.db.transcripts().get(e.id)?.takeIf { it.status == TranscriptStatus.DONE } else null
        page.copy(
            link = e.link,
            audioUrl = e.audioUrl,
            showNotesHtml = e.showNotes,
            chapters = repo.storedChapters(e),
            transcript = if (t != null) repo.transcripts.segments(e.id) else emptyList(),
            transcriptSource = t?.source,
        )
    }

    fun target(s: ExportSettings): ExportTarget? = when {
        !s.ready -> null
        s.target == ExportTargetKind.FOLDER -> FolderTarget(context, Uri.parse(s.folderUri))
        s.target == ExportTargetKind.DROPBOX -> DropboxTarget(s.dropboxAppKey, s.dropboxRefreshToken)
        else -> null
    }

    private fun manifestFile(target: ExportTarget): File {
        val name = MessageDigest.getInstance("SHA-256").digest(target.id.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "export").apply { mkdirs() }, "manifest-$name.json")
    }

    /** Sends changed files to the target. [everything] rewrites all files, e.g. after files were deleted there. */
    suspend fun run(settings: AppSettings, everything: Boolean = false): Outcome = lock.withLock {
        val target = target(settings.export) ?: throw IOException("Choose where to export first")
        val now = System.currentTimeMillis()
        val includeTranscripts = settings.export.includeTranscripts
        val mf = manifestFile(target)
        val previous = ExportManifest.parse(mf.takeIf { it.exists() }?.readText())
        // Rewriting everything still remembers which transcripts were backed up before (an empty
        // hash forces a rewrite), so ones the phone no longer has stay listed in the index.
        val manifest = if (everything) ExportManifest(previous.files.filterKeys { TranscriptFiles.isKept(it) || Backups.isBackup(it) }.mapValues { "" }) else previous

        val loaded = repo.stats.load(now)
        val transcripts = if (includeTranscripts) transcriptList(loaded) else emptyList()
        val files = files(loaded, includeTranscripts, transcripts.size, now).toMutableMap()
        // Everything needed to go on with on another phone. Not of an app with nothing in it yet.
        val backups = PhoneBackups(context, repo)
        if (loaded.events.isNotEmpty() || repo.db.podcasts().subscribed().isNotEmpty()) {
            val day = java.time.LocalDate.now().toString()
            files[Backups.path(day, backups.phone)] = ExportFile { backups.make(now).toJson() }
        }
        if (includeTranscripts) {
            files[TranscriptFiles.INDEX] = ExportFile { TranscriptFiles.index(transcripts.map { it.path } + manifest.files.keys) }
        }

        val sent = mutableMapOf<String, String>()
        val deleted = mutableListOf<String>()
        fun save() = mf.writeText(manifest.after(sent, deleted).toJson())
        var refused = 0
        var refusedInARow = 0
        var firstRefusal: IOException? = null
        try {
            // One text at a time, so a big library never sits in memory all at once.
            for ((path, file) in files + transcripts.associate { t -> t.path to ExportFile { transcriptText(t) } }) {
                val text = withContext(Dispatchers.Default) { file.text() }
                val hash = ExportManifest.hash(text)
                if (!manifest.changed(path, hash)) continue
                try {
                    target.write(path, text.toByteArray())
                } catch (e: IOException) {
                    // One file that isn't accepted mustn't keep the rest from being backed up; several in a row means there's no connection.
                    refused++
                    if (firstRefusal == null) firstRefusal = e
                    if (++refusedInARow >= 3) throw e
                    continue
                }
                refusedInARow = 0
                sent[path] = hash
                // Save progress now and then, so an interrupted export resumes where it stopped.
                if (sent.size % 50 == 0) save()
            }
            for (path in manifest.gone(files.keys) + Backups.old(manifest.files.keys + sent.keys, backups.phone)) {
                target.delete(path)
                deleted += path
            }
        } finally {
            save()
        }
        firstRefusal?.let { throw IOException("$refused of ${files.size + transcripts.size} files couldn't be sent (${it.message})", it) }
        Outcome(sent.size, deleted.size, files.size + transcripts.size)
    }

    private class TranscriptItem(val path: String, val info: EpisodeInfo, val source: String?, val detail: String?)

    /** Every finished transcript with its file path; paths stay the same from one export to the next. */
    private suspend fun transcriptList(loaded: StatsStore.Loaded): List<TranscriptItem> = withContext(Dispatchers.IO) {
        val taken = mutableSetOf<String>()
        repo.db.transcripts().all()
            .filter { it.status == TranscriptStatus.DONE }
            .sortedBy { it.episodeId }
            .mapNotNull { t ->
                val info = loaded.infos[t.episodeId] ?: return@mapNotNull null
                TranscriptItem(TranscriptFiles.path(info, repo.stats.zone, taken), info, t.source, t.detail)
            }
    }

    private suspend fun transcriptText(t: TranscriptItem): String = withContext(Dispatchers.IO) {
        val e = repo.db.episodes().get(t.info.id)
        TranscriptFiles.text(
            info = t.info,
            segments = repo.transcripts.segments(t.info.id),
            source = t.source,
            detail = t.detail,
            zone = repo.stats.zone,
            link = e?.link,
            audioUrl = e?.audioUrl,
        )
    }

    /** A zip of the stats CSVs and summary, for sharing or a spreadsheet. */
    suspend fun writeStatsZip(uri: Uri) = withContext(Dispatchers.IO) {
        val loaded = repo.stats.load()
        val zone = repo.stats.zone
        val all = loaded.stats.report()
        val files = mapOf(
            "summary.md" to ExportBuilder.summary(loaded.stats, zone),
            "sessions.csv" to StatsCsv.sessions(loaded.stats),
            "episodes.csv" to StatsCsv.episodes(loaded.stats, zone),
            "days.csv" to StatsCsv.days(all),
            "podcasts.csv" to StatsCsv.podcasts(all),
            "events.csv" to StatsCsv.events(loaded.events, loaded.infos, zone),
        )
        context.contentResolver.openOutputStream(uri)?.use { os ->
            ZipOutputStream(os).use { zip ->
                files.forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        } ?: throw IOException("Couldn't write the file")
    }

    companion object {
        private val lock = Mutex()
    }
}

/** Runs the export in the background and records how it went. */
class ExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as PodcastApp).repository
        val settings = repo.settings.current()
        if (!settings.export.ready) return Result.success()
        val everything = inputData.getBoolean(KEY_EVERYTHING, false)
        return try {
            val o = Exporter(applicationContext, repo).run(settings, everything)
            record(repo, "Exported ${o.written} changed of ${o.total} files" + if (o.deleted > 0) ", removed ${o.deleted}" else "")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            record(repo, "Export failed: ${e.message ?: e.javaClass.simpleName}")
            if (e is IOException && runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    private suspend fun record(repo: Repository, message: String) {
        repo.settings.update { it.copy(export = it.export.copy(lastExportAt = System.currentTimeMillis(), lastExportMessage = message)) }
    }

    companion object {
        const val KEY_EVERYTHING = "everything"
    }
}

object Exports {
    private const val NIGHTLY = "export-nightly"
    private const val NOW = "export-now"

    private fun constraints(s: ExportSettings, nightly: Boolean): Constraints = Constraints.Builder().apply {
        if (s.target == ExportTargetKind.DROPBOX) {
            setRequiredNetworkType(if (nightly && s.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        }
        if (nightly) setRequiresBatteryNotLow(true)
    }.build()

    /** Once a day, first run around 3 AM. Cancelled when export is off. */
    fun schedule(context: Context, s: ExportSettings) {
        AudioBackups.schedule(context, s)
        PcHelper.schedule(context, s)
        val wm = WorkManager.getInstance(context)
        if (!s.ready) {
            wm.cancelUniqueWork(NIGHTLY)
            return
        }
        val now = Calendar.getInstance()
        val next = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
        }
        val req = PeriodicWorkRequestBuilder<ExportWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(next.timeInMillis - now.timeInMillis, TimeUnit.MILLISECONDS)
            .setConstraints(constraints(s, nightly = true))
            .build()
        wm.enqueueUniquePeriodicWork(NIGHTLY, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun runNow(context: Context, s: ExportSettings, everything: Boolean = false) {
        AudioBackups.runNow(context, s)
        if (PcHelper.enabled(s) || PhoneSync.enabled(s)) PcHelper.runNow(context)
        val req = OneTimeWorkRequestBuilder<ExportWorker>()
            .setConstraints(constraints(s, nightly = false))
            .setInputData(androidx.work.workDataOf(ExportWorker.KEY_EVERYTHING to everything))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }
}
