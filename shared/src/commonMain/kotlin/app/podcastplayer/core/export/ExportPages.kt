package app.podcastplayer.core.export

import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.stats.EpisodeHistory
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.EpisodeOutcome
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets

/** Everything that goes on an episode's page in the export. */
data class EpisodePage(
    val info: EpisodeInfo,
    val link: String? = null,
    val audioUrl: String? = null,
    val showNotesHtml: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val clips: List<ClipRecord> = emptyList(),
    val transcript: List<TranscriptSegment> = emptyList(),
    /** "feed" or "on-device". */
    val transcriptSource: String? = null,
    val history: EpisodeHistory? = null,
)

/** Readable Markdown pages for the export, one per episode plus an index. */
object ExportPages {
    fun date(millis: Long, zone: ZoneOffsets): String =
        if (millis <= 0) "" else LocalDates.long(LocalDates.stamp(millis, zone).date)

    fun episode(page: EpisodePage, zone: ZoneOffsets): String = buildString {
        val i = page.info
        appendLine("# ${i.title.ifBlank { "Untitled episode" }}")
        appendLine()
        val meta = listOfNotNull(
            "**${i.podcastTitle}**",
            date(i.publishedAt, zone).ifEmpty { null },
            i.durationMs?.takeIf { it > 0 }?.let { Durations.short(it / 1000) },
            if (i.favourite) "★ Favourite" else null,
        )
        appendLine(meta.joinToString(" · "))
        val links = listOfNotNull(page.link?.let { "[Episode page]($it)" }, page.audioUrl?.let { "[Audio]($it)" })
        if (links.isNotEmpty()) {
            appendLine()
            appendLine(links.joinToString(" · "))
        }
        appendLine()

        page.history?.let { h ->
            appendLine("## Your listening")
            appendLine()
            appendLine("- ${outcomeLine(h, zone)}")
            if (h.listenedMs > 0) {
                val speed = if (h.listenedMs > 0) h.audioMs.toFloat() / h.listenedMs else 1f
                appendLine("- Listened ${StatsText.duration(h.listenedMs)} at ${StatsText.speed(speed)} over ${h.sessions} ${if (h.sessions == 1) "session" else "sessions"}")
            }
            h.firstListenedAt?.let { first ->
                val last = h.lastListenedAt
                if (last != null && date(last, zone) != date(first, zone)) {
                    appendLine("- First played ${date(first, zone)}, last ${date(last, zone)}")
                } else {
                    appendLine("- Played ${date(first, zone)}")
                }
            }
            val extras = buildList {
                if (h.skipBacks > 0) add("rewound ${h.skipBacks}×")
                if (h.adsSkipped > 0) add("${h.adsSkipped} ad ${if (h.adsSkipped == 1) "break" else "breaks"} skipped")
                if (h.transcriptSeeks > 0) add("jumped from the transcript ${h.transcriptSeeks}×")
            }
            if (extras.isNotEmpty()) appendLine("- " + extras.joinToString(", ").replaceFirstChar { it.uppercase() })
            appendLine()
        }

        if (page.clips.isNotEmpty()) {
            appendLine("## Clips")
            appendLine()
            page.clips.sortedBy { it.startMs }.forEach { c ->
                appendLine("**${ClipExport.range(c.startMs, c.endMs)}** · saved ${date(c.createdAtMillis, zone)}")
                appendLine()
                if (c.text.isNotBlank()) {
                    c.text.trim().lines().forEach { appendLine("> $it") }
                    appendLine()
                }
                c.note?.takeIf { it.isNotBlank() }?.let { appendLine("Note: ${it.trim()}"); appendLine() }
            }
        }

        val notes = HtmlText.toMarkdown(page.showNotesHtml)
        if (notes.isNotEmpty()) {
            appendLine("## Show notes")
            appendLine()
            appendLine(notes)
            appendLine()
        }

        val chapters = page.chapters.filter { it.toc }
        if (chapters.isNotEmpty()) {
            appendLine("## Chapters")
            appendLine()
            chapters.forEach { c -> appendLine("- ${Durations.clock(c.startSeconds.toLong())} ${c.title}") }
            appendLine()
        }

        if (page.transcript.isNotEmpty()) {
            appendLine("## Transcript")
            appendLine()
            when (page.transcriptSource) {
                "feed" -> appendLine("_From the publisher._")
                "on-device" -> appendLine("_Transcribed on the phone; expect some mistakes._")
                else -> {}
            }
            appendLine()
            var lastSpeaker: String? = null
            page.transcript.forEach { s ->
                val stamp = if (s.timed) "**[${Durations.clock(s.startMs / 1000)}]** " else ""
                val speaker = s.speaker?.takeIf { it != lastSpeaker }?.let { "$it: " }.orEmpty()
                lastSpeaker = s.speaker ?: lastSpeaker
                appendLine("$stamp$speaker${s.text.trim()}")
                appendLine()
            }
        }
    }.trimEnd() + "\n"

    fun outcomeLine(h: EpisodeHistory, zone: ZoneOffsets): String {
        val pct = h.fractionHeard?.let { " (${(it * 100).toInt()}%)" }.orEmpty()
        val at = Durations.clock(h.furthestMs / 1000)
        return when (h.outcome) {
            EpisodeOutcome.FINISHED -> "Finished" + (h.finishedAt?.let { " on ${date(it, zone)}" }.orEmpty())
            EpisodeOutcome.IN_PROGRESS -> "In progress, got to $at$pct"
            EpisodeOutcome.ABANDONED -> "Stopped at $at$pct" + (h.droppedAt?.let { ", ${date(it, zone)}" }.orEmpty())
            EpisodeOutcome.DISMISSED -> "Passed over without listening" + (h.droppedAt?.let { ", ${date(it, zone)}" }.orEmpty())
            EpisodeOutcome.UNTOUCHED -> "Not played yet"
        }
    }

    /** The list of episode pages, grouped by podcast, newest episode first. */
    fun index(pages: List<Pair<String, EpisodePage>>, zone: ZoneOffsets): String = buildString {
        appendLine("# Episodes")
        appendLine()
        appendLine("Every episode you have listened to, favourited or clipped, with notes, clips and transcript.")
        appendLine()
        pages.groupBy { it.second.info.podcastTitle }.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (podcast, list) ->
            appendLine("## $podcast")
            appendLine()
            list.sortedByDescending { it.second.info.publishedAt }.forEach { (path, p) ->
                val status = p.history?.let { " · " + it.outcome.name.lowercase().replace('_', ' ') }.orEmpty()
                val fav = if (p.info.favourite) " ★" else ""
                appendLine("- [${p.info.title.replace("[", "\\[").replace("]", "\\]")}](${linkPath(path.removePrefix("episodes/"))})$fav · ${date(p.info.publishedAt, zone)}$status")
            }
            appendLine()
        }
    }.trimEnd() + "\n"

    /** A relative link that works in Markdown viewers: spaces and brackets escaped. */
    fun linkPath(path: String): String = path.split('/').joinToString("/") { seg ->
        buildString {
            seg.forEach { c ->
                when (c) {
                    ' ' -> append("%20")
                    '(' -> append("%28")
                    ')' -> append("%29")
                    '#' -> append("%23")
                    '%' -> append("%25")
                    else -> append(c)
                }
            }
        }
    }

    /** A file or folder name that is safe on phones, PCs and cloud drives. */
    fun safeName(s: String, max: Int = 80): String {
        val cleaned = s.replace(Regex("""[\\/:*?"<>|\p{Cntrl}#%]"""), " ").replace(Regex("\\s+"), " ").trim()
        // Cut in the middle of an emoji, or ending in a full stop, the name is refused by Dropbox or Windows.
        val short = cleaned.take(max).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        return short.trimEnd('.', ' ').ifEmpty { "Untitled" }
    }

    /** "episodes/Podcast name/2026-03-07 Episode title.md", made unique within [taken]. */
    fun episodePath(info: EpisodeInfo, zone: ZoneOffsets, taken: MutableSet<String>): String {
        val day = if (info.publishedAt > 0) LocalDates.stamp(info.publishedAt, zone).date.toString() + " " else ""
        val base = "episodes/${safeName(info.podcastTitle, 60)}/$day${safeName(info.title)}"
        var path = "$base.md"
        var n = 2
        while (!taken.add(path.lowercase())) path = "$base (${n++}).md"
        return path
    }
}
