package app.podcastplayer.core.clips

import app.podcastplayer.core.util.Durations
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A saved clip, in the open format used for export (and a future import on another device). */
@Serializable
data class ClipRecord(
    val id: Long,
    val podcastTitle: String,
    val episodeTitle: String,
    val episodeGuid: String,
    val feedUrl: String,
    val episodeUrl: String? = null,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val note: String? = null,
    val createdAtMillis: Long,
    /** File name of the audio inside the export, if the clip has audio. */
    val audioFile: String? = null,
)

object ClipExport {
    private val json = Json { prettyPrint = true; encodeDefaults = false }

    fun json(clips: List<ClipRecord>): String = json.encodeToString(ListSerializer(ClipRecord.serializer()), clips)

    fun parseJson(text: String): List<ClipRecord> =
        Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(ClipRecord.serializer()), text)

    fun range(startMs: Long, endMs: Long): String = "${Durations.clock(startMs / 1000)}–${Durations.clock(endMs / 1000)}"

    /** A readable page of clips grouped by podcast and episode, newest episode first. */
    fun markdown(clips: List<ClipRecord>, formatDate: (Long) -> String): String = buildString {
        appendLine("# Clips")
        appendLine()
        clips.groupBy { it.podcastTitle }.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (podcast, byPodcast) ->
            appendLine("## $podcast")
            appendLine()
            byPodcast.groupBy { it.episodeGuid }.values
                .sortedByDescending { list -> list.maxOf { it.createdAtMillis } }
                .forEach { list ->
                    val first = list.first()
                    appendLine("### ${first.episodeTitle}")
                    appendLine()
                    list.sortedBy { it.startMs }.forEach { c ->
                        append("**${range(c.startMs, c.endMs)}** · saved ${formatDate(c.createdAtMillis)}")
                        c.audioFile?.let { append(" · [audio]($it)") }
                        appendLine()
                        appendLine()
                        if (c.text.isNotBlank()) {
                            c.text.lines().forEach { appendLine("> $it") }
                            appendLine()
                        }
                        c.note?.takeIf { it.isNotBlank() }?.let { appendLine("Note: $it"); appendLine() }
                    }
                }
        }
    }

    /** The text that goes with a shared clip. */
    fun shareText(c: ClipRecord): String = buildString {
        if (c.text.isNotBlank()) appendLine("“${c.text.trim()}”").appendLine()
        append("${c.podcastTitle}: ${c.episodeTitle} (${range(c.startMs, c.endMs)})")
        c.episodeUrl?.let { append("\n$it") }
    }

    /** A file name that is safe everywhere: "podcast - episode - 12m03s.ext". */
    fun fileName(c: ClipRecord, extension: String): String {
        fun clean(s: String) = s.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "").replace(Regex("\\s+"), " ").trim().take(40)
        val t = c.startMs / 1000
        val stamp = "${t / 60}m${(t % 60).toString().padStart(2, '0')}s"
        return "${clean(c.podcastTitle)} - ${clean(c.episodeTitle)} - $stamp (${c.id}).$extension"
    }
}
