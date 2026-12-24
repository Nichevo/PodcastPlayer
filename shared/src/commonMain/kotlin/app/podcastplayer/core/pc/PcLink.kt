package app.podcastplayer.core.pc

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.insights.AutoChapter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The PC helper and the phone talk through a few small files in the export's Dropbox app folder:
 *
 * - `pc/wanted.json`: the phone's list of episodes it would like transcribed, most urgent first.
 * - `pc/results/<key>.json`: one transcript per episode, written by the PC.
 * - `pc/status.json`: what the PC is doing, so the phone can wait for it or carry on alone.
 *
 * Each side only writes its own files, so Dropbox never sees a conflict, and each side works
 * on its own when the other is away.
 */
object PcFiles {
    const val FOLDER = "pc/"
    const val WANTED = FOLDER + "wanted.json"
    const val STATUS = FOLDER + "status.json"
    const val RESULTS = FOLDER + "results/"

    fun result(key: String): String = "$RESULTS$key.json"

    /** A short id for an episode that both devices can work out: feed URL and guid. */
    fun key(feedUrl: String, guid: String): String = ExportManifest.hash("$feedUrl\n$guid")

    /** The key in a results path, or null for anything else. */
    fun keyOf(path: String): String? =
        path.substringAfterLast('/').takeIf { it.endsWith(".json") }?.removeSuffix(".json")?.takeIf { it.matches(Regex("[0-9a-f]{16}")) }

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
}

/** Why the phone wants an episode done. */
object PcReason {
    const val UP_NEXT = "up-next"
    const val USUAL = "usual"
}

@Serializable
data class PcJob(
    val key: String,
    val feedUrl: String,
    val guid: String,
    val podcastTitle: String = "",
    val title: String = "",
    val publishedAt: Long = 0,
    val durationMs: Long? = null,
    /** Where the publisher serves the audio. */
    val audioUrl: String,
    /** The phone's own copy in the audio backup, when there is one: same file, so ad times match. */
    val backupPath: String? = null,
    /** Size of the phone's downloaded file, when it has one. */
    val phoneBytes: Long? = null,
    val reason: String = PcReason.UP_NEXT,
    /** "en" for English-only shows; null lets Whisper detect the language. */
    val language: String? = null,
    /** The start of the show notes as plain text, which often says who is in the episode. */
    val notes: String? = null,
)

@Serializable
data class PcWanted(
    val format: String = "podcastplayer-pc-wanted",
    val v: Int = 1,
    val writtenAt: Long = 0,
    val jobs: List<PcJob> = emptyList(),
) {
    fun toJson(): String = PcFiles.json.encodeToString(serializer(), this)

    /** Same jobs in the same order: no need to write the file again. */
    fun sameJobs(other: PcWanted?): Boolean = other != null && other.jobs == jobs

    companion object {
        fun parse(text: String?): PcWanted? =
            text?.let { runCatching { PcFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

@Serializable
data class PcSegment(val startMs: Long, val endMs: Long, val text: String)

@Serializable
data class PcResult(
    val format: String = "podcastplayer-pc-result",
    val v: Int = 1,
    val key: String,
    val feedUrl: String,
    val guid: String,
    /** Size of the audio file that was transcribed: the phone compares it with its own copy. */
    val audioBytes: Long,
    /** True when the PC used the phone's own backed-up file. */
    val fromBackup: Boolean = false,
    /** e.g. "large-v3-turbo". */
    val model: String,
    val createdAt: Long,
    /** Time spent transcribing, for the speed figure. */
    val computeMs: Long = 0,
    val audioMs: Long = 0,
    val segments: List<PcSegment>,
    /** The Ollama model that read the transcript, when it was read (phase 2). */
    val llmModel: String? = null,
    /** Ad breaks the model found; null when it didn't check (keep the phone's own detection). */
    val ads: List<PcAd>? = null,
    /** Chapters named by the model, in this file's times. */
    val chapters: List<AutoChapter>? = null,
    /** A few bullet points, one per line. */
    val summary: String? = null,
    /** Who speaks in the episode, worked out by the model; null when it wasn't asked. */
    val people: List<PcPerson>? = null,
) {
    fun toJson(): String = PcFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): PcResult? =
            text?.let { runCatching { PcFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

@Serializable
data class PcStatus(
    val v: Int = 1,
    val app: String = "",
    /** When the PC last wrote this file. */
    val ts: Long = 0,
    val paused: Boolean = false,
    val pausedBy: String? = null,
    val pausedUntil: Long? = null,
    /** Key of the episode being transcribed now. */
    val working: String? = null,
    val workingTitle: String? = null,
    val workingProgress: Float = 0f,
    /** Jobs from the wanted list still to do. */
    val queued: Int = 0,
    /** Audio minutes per minute of work, measured. */
    val timesRealTime: Float? = null,
    val model: String? = null,
    /** The Ollama model checking ads and writing summaries, or null when that's off or Ollama isn't running. */
    val llmModel: String? = null,
    /** The last problem, in words, or null. */
    val problem: String? = null,
) {
    fun toJson(): String = PcFiles.json.encodeToString(serializer(), this)

    /** The PC wrote this recently enough to count as running. */
    fun online(now: Long): Boolean = now - ts in -CLOCK_SLACK_MS..ONLINE_MS

    /** The phone can leave transcription to the PC: it's running and not paused. */
    fun takingWork(now: Long): Boolean = online(now) && !paused && problem == null

    companion object {
        /** The PC writes its status at least every few minutes while running. */
        const val ONLINE_MS = 20L * 60 * 1000
        /** The PC's clock can run a little ahead of the phone's. */
        const val CLOCK_SLACK_MS = 5L * 60 * 1000

        fun parse(text: String?): PcStatus? =
            text?.let { runCatching { PcFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** How a PC transcript fits the phone's copy of the episode. */
enum class PcMatch {
    /** Same file: times line up, so ads can be found from it. */
    EXACT,
    /** A different copy (ads are often inserted per download): good to read, but times may be off. */
    OTHER_COPY,
    /** The phone hasn't downloaded the episode yet: keep the result until it has. */
    WAIT,
}

object PcImport {
    /** Results the phone hasn't been able to use after this long are dropped. */
    const val KEEP_MS = 14L * 24 * 60 * 60 * 1000

    fun match(result: PcResult, localBytes: Long?): PcMatch = when {
        localBytes == null || localBytes <= 0 -> PcMatch.WAIT
        localBytes == result.audioBytes -> PcMatch.EXACT
        else -> PcMatch.OTHER_COPY
    }
}

/** The PC's side: which job to do next. */
object PcQueue {
    /** A failed job is tried again after this long. */
    const val RETRY_MS = 6L * 60 * 60 * 1000

    /**
     * True when an episode the PC finished should be done again: the phone now offers its own copy,
     * and what the PC used was another one ([usedBytes], null if not known).
     */
    fun redo(job: PcJob, fromBackup: Boolean, usedBytes: Long?): Boolean =
        job.backupPath != null &&
            (!fromBackup || (usedBytes != null && job.phoneBytes != null && usedBytes != job.phoneBytes))

    /**
     * Jobs in the phone's order, leaving out ones already done and ones that failed recently.
     * [failedAt] maps a key to when it last failed.
     */
    fun pending(wanted: PcWanted?, done: Set<String>, failedAt: Map<String, Long>, now: Long): List<PcJob> =
        wanted?.jobs.orEmpty()
            .distinctBy { it.key }
            .filter { it.key !in done && (failedAt[it.key]?.let { t -> now - t >= RETRY_MS } ?: true) }
}
