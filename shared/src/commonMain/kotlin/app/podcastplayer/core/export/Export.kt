package app.podcastplayer.core.export

import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.Recaps
import app.podcastplayer.core.stats.StatsCsv
import app.podcastplayer.core.stats.StatsReport
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A subscription in the open library export. */
@Serializable
data class PodcastRecord(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val subscribedAtMillis: Long = 0,
    val speed: Float? = null,
    val autoSkipAds: Boolean = false,
)

/** An episode's listening state, keyed by feed URL and guid so it can be matched on another device. */
@Serializable
data class EpisodeStateRecord(
    val feedUrl: String,
    val guid: String,
    val title: String,
    val publishedAtMillis: Long = 0,
    val played: Boolean = false,
    val playedAtMillis: Long? = null,
    val positionMs: Long = 0,
    val favourite: Boolean = false,
)

@Serializable
data class LibraryExport(
    val format: String = "podcastplayer-library",
    val version: Int = 1,
    val exportedAtMillis: Long,
    val podcasts: List<PodcastRecord>,
    val episodes: List<EpisodeStateRecord>,
)

/** Everything the export is made from. */
class ExportInput(
    val stats: ListeningStats,
    val events: List<PlaybackEvent>,
    val infos: Map<Long, EpisodeInfo>,
    /** The episodes that get a page, without what makes one big: [complete] adds that. */
    val pages: List<EpisodePage>,
    /** Loads the show notes, chapters and transcript of a page, just before it's written. */
    val complete: suspend (EpisodePage) -> EpisodePage = { it },
    val clips: List<ClipRecord>,
    val opml: String,
    val library: LibraryExport,
    val zone: ZoneOffsets,
    val nowMillis: Long,
    val appVersion: String,
    /** How many transcripts are backed up under transcripts/; 0 leaves the line out of the README. */
    val transcriptCount: Int = 0,
)

/** A file of the export. Its text is made when it's asked for, and not kept. */
fun interface ExportFile {
    suspend fun text(): String
}

/**
 * Lays out the export folder: readable pages for looking things up on a computer, plus open
 * data (CSV, JSON, OPML) that any other app or spreadsheet can read.
 */
object ExportBuilder {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    /**
     * Every file by path. Hundreds of pages with their transcripts are more than a phone can hold
     * at once, so ask for one text at a time.
     */
    fun files(input: ExportInput): Map<String, ExportFile> {
        val out = linkedMapOf<String, ExportFile>()
        val zone = input.zone
        val stats = input.stats

        // Episode pages
        val taken = mutableSetOf<String>()
        val pages = input.pages.sortedBy { it.info.id }.map { ExportPages.episodePath(it.info, zone, taken) to it }
        pages.forEach { (path, page) -> out[path] = ExportFile { ExportPages.episode(input.complete(page), zone) } }
        out["episodes/index.md"] = ExportFile { ExportPages.index(pages, zone) }

        // Clips
        if (input.clips.isNotEmpty()) {
            out["clips/clips.md"] = ExportFile { ClipExport.markdown(input.clips) { ExportPages.date(it, zone) } }
            out["clips/clips.json"] = ExportFile { ClipExport.json(input.clips) }
        }

        // Stats
        val all = stats.report()
        out["stats/summary.md"] = ExportFile { summary(stats, zone) }
        stats.years.forEach { y -> out["stats/recap-$y.md"] = ExportFile { Recaps.markdown(Recaps.of(stats, y)) } }
        out["stats/sessions.csv"] = ExportFile { StatsCsv.sessions(stats) }
        out["stats/episodes.csv"] = ExportFile { StatsCsv.episodes(stats, zone) }
        out["stats/days.csv"] = ExportFile { StatsCsv.days(all) }
        out["stats/podcasts.csv"] = ExportFile { StatsCsv.podcasts(all) }
        out["data/events.csv"] = ExportFile { StatsCsv.events(input.events, input.infos, zone) }

        // Library
        out["data/subscriptions.opml"] = ExportFile { input.opml }
        out["data/library.json"] = ExportFile { json.encodeToString(LibraryExport.serializer(), input.library) }

        out["README.md"] = ExportFile { readme(input, pages.size) }
        return out
    }

    fun summary(stats: ListeningStats, zone: ZoneOffsets): String = buildString {
        appendLine("# Listening summary")
        appendLine()
        val streaks = stats.streaks()
        appendLine("Current streak: ${streaks.current} days · longest: ${streaks.longest} days")
        appendLine()
        appendLine("| | Listened | Audio | Saved by speed | Finished | Dropped | Passed over |")
        appendLine("| --- | --- | --- | --- | --- | --- | --- |")
        listOf(
            "Last 7 days" to stats.lastDays(7),
            "Last 30 days" to stats.lastDays(30),
            "This year" to stats.year(LocalDates.civil(stats.today).year),
            "All time" to stats.report(),
        ).forEach { (label, r) -> appendLine(row(label, r)) }
        appendLine()
        val month = stats.lastDays(30)
        if (month.podcasts.isNotEmpty()) {
            appendLine("## Top podcasts, last 30 days")
            appendLine()
            month.podcasts.filter { it.listenedMs > 0 }.take(10).forEachIndexed { i, p ->
                appendLine("${i + 1}. ${p.title}: ${StatsText.duration(p.listenedMs)}, ${p.finished} finished")
            }
            appendLine()
        }
        if (stats.years.isNotEmpty()) {
            appendLine("## Yearly recaps")
            appendLine()
            stats.years.forEach { appendLine("- [$it](recap-$it.md)") }
        }
    }.trimEnd() + "\n"

    private fun row(label: String, r: StatsReport): String {
        val t = r.totals
        return "| $label | ${StatsText.duration(t.listenedMs)} | ${StatsText.duration(t.audioMs)} | ${StatsText.duration(t.savedBySpeedMs)} | " +
            "${t.episodesFinished} | ${t.episodesAbandoned} | ${t.episodesDismissed} |"
    }

    private fun readme(input: ExportInput, pageCount: Int): String = buildString {
        val stamp = LocalDates.stamp(input.nowMillis, input.zone)
        appendLine("# PodcastPlayer export")
        appendLine()
        appendLine("Updated $stamp by PodcastPlayer ${input.appVersion}. The app rewrites these files; edits here are overwritten.")
        appendLine()
        appendLine("- [Episodes](episodes/index.md): $pageCount pages with show notes, your clips and the transcript")
        if (input.transcriptCount > 0) appendLine("- [Transcripts](transcripts/index.md): every transcript the app has made or fetched, as plain text, kept even after an episode is removed")
        if (input.clips.isNotEmpty()) appendLine("- [Clips](clips/clips.md): ${input.clips.size} saved clips (also as `clips.json`)")
        appendLine("- [Listening summary](stats/summary.md) and yearly recaps")
        appendLine("- `stats/*.csv`: sessions, episodes, days and podcasts, for spreadsheets")
        appendLine("- `data/events.csv`: every play, pause, skip and change, as recorded")
        appendLine("- `data/subscriptions.opml`: subscriptions, for any podcast app")
        appendLine("- `backups/`: everything the app needs to go on with on another phone (Settings, Backup & export, Restore), one file a day for a week")
        appendLine("- `data/library.json`: played, position and favourite for each episode, by feed URL and guid")
    }
}

/** Remembers what was last written where, so each export only sends files that changed. */
@Serializable
data class ExportManifest(val files: Map<String, String> = emptyMap()) {
    /** Whether the file at [path], whose text now has this [hash], still has to be sent. */
    fun changed(path: String, hash: String): Boolean = files[path] != hash

    /**
     * What was sent before and isn't one of the export's [paths] any more, to delete. The transcript
     * backup is never pruned: a transcript stays after its episode is gone. Nor are the backups of
     * other days, see [Backups.old].
     */
    fun gone(paths: Set<String>): List<String> = (files.keys - paths).filterNot { TranscriptFiles.isKept(it) || Backups.isBackup(it) }.sorted()

    /** The manifest after sending the files in [written] (hash by path) and deleting [deleted]. */
    fun after(written: Map<String, String>, deleted: Collection<String> = emptyList()): ExportManifest =
        ExportManifest(files + written - deleted.toSet())

    fun toJson(): String = Json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): ExportManifest =
            text?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(serializer(), it) }.getOrNull() } ?: ExportManifest()

        /** 64-bit FNV-1a of the UTF-8 text: plenty to notice a change. */
        fun hash(text: String): String {
            var h = -0x340d631b7bdddcdbL
            for (b in text.encodeToByteArray()) {
                h = h xor (b.toLong() and 0xff)
                h *= 0x100000001b3L
            }
            return h.toULong().toString(16).padStart(16, '0')
        }
    }
}
