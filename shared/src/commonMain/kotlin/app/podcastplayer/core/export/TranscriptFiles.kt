package app.podcastplayer.core.export

import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets

/**
 * Every transcript the app has, as a plain-text file per episode, for use in other apps
 * (search, notes, AI tools). Files in this folder are a backup: the export never deletes
 * them, so a transcript stays after its episode or podcast is removed from the phone.
 */
object TranscriptFiles {
    const val FOLDER = "transcripts/"
    const val INDEX = FOLDER + "index.md"

    /** True for files the export keeps even when the app no longer has the transcript. */
    fun isKept(path: String): Boolean = path.startsWith(FOLDER) && path != INDEX

    /** "transcripts/Podcast name/2026-03-07 Episode title.txt", made unique within [taken]. */
    fun path(info: EpisodeInfo, zone: ZoneOffsets, taken: MutableSet<String>): String {
        val day = if (info.publishedAt > 0) LocalDates.stamp(info.publishedAt, zone).date.toString() + " " else ""
        val base = FOLDER + "${ExportPages.safeName(info.podcastTitle, 60)}/$day${ExportPages.safeName(info.title)}"
        var path = "$base.txt"
        var n = 2
        while (!taken.add(path.lowercase())) path = "$base (${n++}).txt"
        return path
    }

    /** A short header, then one line per segment with its time and, when known, the speaker. */
    fun text(
        info: EpisodeInfo,
        segments: List<TranscriptSegment>,
        source: String?,
        detail: String?,
        zone: ZoneOffsets,
        link: String? = null,
        audioUrl: String? = null,
    ): String = buildString {
        appendLine(info.title.ifBlank { "Untitled episode" })
        appendLine(
            listOfNotNull(
                info.podcastTitle.ifBlank { null },
                ExportPages.date(info.publishedAt, zone).ifEmpty { null },
                info.durationMs?.takeIf { it > 0 }?.let { Durations.short(it / 1000) },
            ).joinToString(" · ")
        )
        when (source) {
            TranscriptSource.FEED -> appendLine("Transcript: from the publisher")
            TranscriptSource.ON_DEVICE -> appendLine("Transcript: made on the phone" + (detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()) + ", expect some mistakes")
            TranscriptSource.OTHER_COPY -> appendLine("Transcript: made from an earlier download of the episode, expect some mistakes")
            TranscriptSource.PC, TranscriptSource.PC_TEXT -> appendLine("Transcript: made on the PC" + (detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()) + ", expect some mistakes")
            else -> {}
        }
        link?.takeIf { it.isNotBlank() }?.let { appendLine("Episode: $it") }
        audioUrl?.takeIf { it.isNotBlank() }?.let { appendLine("Audio: $it") }
        appendLine()
        var lastSpeaker: String? = null
        segments.forEach { s ->
            val line = s.text.trim()
            if (line.isEmpty()) return@forEach
            val stamp = if (s.timed) "[${Durations.clock(s.startMs / 1000)}] " else ""
            val speaker = s.speaker?.takeIf { it.isNotBlank() && it != lastSpeaker }?.let { "$it: " }.orEmpty()
            if (!s.speaker.isNullOrBlank()) lastSpeaker = s.speaker
            appendLine("$stamp$speaker$line")
        }
    }.trimEnd() + "\n"

    /** Lists every transcript file, current and kept, grouped by podcast folder. */
    fun index(paths: Collection<String>): String = buildString {
        val files = paths.filter { isKept(it) }.distinct()
        appendLine("# Transcripts")
        appendLine()
        appendLine("${files.size} ${if (files.size == 1) "transcript" else "transcripts"}, one plain-text file per episode. " +
            "These stay here even after an episode or podcast is removed from the phone.")
        appendLine()
        files.groupBy { it.removePrefix(FOLDER).substringBefore('/', "") }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
            .forEach { (podcast, list) ->
                appendLine("## ${podcast.ifEmpty { "Other" }}")
                appendLine()
                list.sortedDescending().forEach { p ->
                    val name = p.substringAfterLast('/').removeSuffix(".txt")
                    appendLine("- [${name.replace("[", "\\[").replace("]", "\\]")}](${ExportPages.linkPath(p.removePrefix(FOLDER))})")
                }
                appendLine()
            }
    }.trimEnd() + "\n"
}
