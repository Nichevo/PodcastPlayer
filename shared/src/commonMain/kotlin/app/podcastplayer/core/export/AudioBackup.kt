package app.podcastplayer.core.export

import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Which episodes' audio goes to the export target. */
enum class AudioBackupMode {
    OFF,
    /** Starred episodes and episodes with clips, kept for good. */
    KEPT,
    /** Those, plus everything in Up Next while it's there (and a week after). */
    KEPT_AND_UP_NEXT;

    companion object {
        fun parse(s: String?): AudioBackupMode = entries.firstOrNull { it.name == s } ?: OFF
    }
}

/** Why an episode's audio is wanted. */
enum class AudioReason { STARRED, CLIPPED, UP_NEXT }

/** An episode that should have its audio backed up, in the order to send them. */
data class AudioCandidate(val info: EpisodeInfo, val reasons: Set<AudioReason>, val extension: String) {
    val keep: Boolean get() = AudioReason.STARRED in reasons || AudioReason.CLIPPED in reasons
}

/** What was sent where. [keep] is sticky: once starred or clipped, the file stays. */
@Serializable
data class AudioRecord(
    val episodeId: Long,
    val bytes: Long = 0,
    val uploadedAt: Long = 0,
    val keep: Boolean = false,
    /** When an Up Next-only file stopped being wanted; it's removed [AudioBackup.GRACE_MS] later. */
    val unwantedSince: Long? = null,
)

@Serializable
data class AudioManifest(val files: Map<String, AudioRecord> = emptyMap()) {
    fun toJson(): String = Json.encodeToString(serializer(), this)

    val totalBytes: Long get() = files.values.sumOf { it.bytes }

    companion object {
        fun parse(text: String?): AudioManifest =
            text?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(serializer(), it) }.getOrNull() } ?: AudioManifest()
    }
}

/**
 * Plans the audio backup: episode audio in "audio/<Podcast>/<date> <title>.<ext>", named like
 * the transcript files so the two pair up on a computer. Only new episodes are sent; audio is
 * never re-sent. Starred and clipped episodes stay; Up Next-only ones go a week after they
 * leave Up Next, so there's time to use them without filling the Dropbox.
 */
object AudioBackup {
    const val FOLDER = "audio/"
    const val GRACE_MS = 7L * 24 * 60 * 60 * 1000

    class Plan(
        /** Episodes to send, with the path for each, in order. */
        val upload: List<Pair<String, AudioCandidate>>,
        /** Files to remove from the target. */
        val delete: List<String>,
        /** The manifest after bookkeeping, before any upload or delete. */
        val manifest: AudioManifest,
    )

    fun plan(candidates: List<AudioCandidate>, manifest: AudioManifest, zone: ZoneOffsets, now: Long): Plan {
        val byEpisode = manifest.files.entries.associate { it.value.episodeId to it.key }
        val wanted = candidates.associateBy { it.info.id }
        val next = mutableMapOf<String, AudioRecord>()
        val delete = mutableListOf<String>()
        manifest.files.forEach { (path, r) ->
            val c = wanted[r.episodeId]
            when {
                c != null -> next[path] = r.copy(keep = r.keep || c.keep, unwantedSince = null)
                r.keep -> next[path] = r.copy(unwantedSince = null)
                else -> {
                    val since = r.unwantedSince ?: now
                    if (now - since >= GRACE_MS) delete += path else next[path] = r.copy(unwantedSince = since)
                }
            }
        }
        val taken = manifest.files.keys.mapTo(mutableSetOf()) { it.lowercase() }
        val upload = candidates.distinctBy { it.info.id }
            .filter { it.info.id !in byEpisode }
            .map { path(it.info, it.extension, zone, taken) to it }
        return Plan(upload, delete.sorted(), AudioManifest(next))
    }

    fun path(info: EpisodeInfo, extension: String, zone: ZoneOffsets, taken: MutableSet<String>): String {
        val day = if (info.publishedAt > 0) LocalDates.stamp(info.publishedAt, zone).date.toString() + " " else ""
        val base = FOLDER + "${ExportPages.safeName(info.podcastTitle, 60)}/$day${ExportPages.safeName(info.title)}"
        val ext = extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "mp3"
        var path = "$base.$ext"
        var n = 2
        while (!taken.add(path.lowercase())) path = "$base (${n++}).$ext"
        return path
    }

    private val knownExtensions = setOf("mp3", "m4a", "mp4", "aac", "ogg", "oga", "opus", "wav", "flac", "m4b")

    /** The audio file's extension, from the downloaded file, the URL or the MIME type. */
    fun extension(fileName: String?, url: String?, mimeType: String?): String {
        fun ext(s: String?) = s?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('/')
            ?.substringAfterLast('.', "")?.lowercase()?.takeIf { it in knownExtensions }
        ext(fileName)?.let { return it }
        ext(url)?.let { return it }
        return when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
            "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
            "audio/aac", "audio/aacp" -> "aac"
            "audio/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/flac" -> "flac"
            else -> "mp3"
        }
    }

    /** "1.2 GB", "340 MB". */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "${(bytes / 100_000_000) / 10.0} GB"
        bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
        else -> "${bytes / 1000} KB"
    }
}
