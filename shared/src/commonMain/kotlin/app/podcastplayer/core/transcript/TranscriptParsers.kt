package app.podcastplayer.core.transcript

import app.podcastplayer.core.feed.TranscriptLink
import app.podcastplayer.core.util.Durations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Kinds of transcript file a feed can link with the Podcasting 2.0 podcast:transcript tag. */
enum class TranscriptFormat { JSON, VTT, SRT, HTML, TEXT }

/**
 * Parses publisher transcripts (Podcasting 2.0 JSON, WebVTT, SRT, HTML, plain text)
 * into [TranscriptSegment]s, already merged into readable lines.
 */
object TranscriptParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun formatOf(link: TranscriptLink): TranscriptFormat? {
        val t = link.type.lowercase()
        val u = link.url.lowercase().substringBefore('?')
        return when {
            "json" in t || u.endsWith(".json") -> TranscriptFormat.JSON
            "vtt" in t || u.endsWith(".vtt") -> TranscriptFormat.VTT
            "srt" in t || "subrip" in t || u.endsWith(".srt") -> TranscriptFormat.SRT
            "html" in t || u.endsWith(".html") || u.endsWith(".htm") -> TranscriptFormat.HTML
            "text/plain" in t || u.endsWith(".txt") -> TranscriptFormat.TEXT
            else -> null
        }
    }

    /** Timed formats first: they allow follow-along, tap to seek and clips. */
    fun bestLink(links: List<TranscriptLink>, preferredLanguage: String? = null): TranscriptLink? {
        val rank = listOf(TranscriptFormat.JSON, TranscriptFormat.VTT, TranscriptFormat.SRT, TranscriptFormat.HTML, TranscriptFormat.TEXT)
        return links
            .filter { formatOf(it) != null }
            .sortedWith(
                compareBy<TranscriptLink> { l ->
                    if (preferredLanguage != null && l.language != null && !l.language.startsWith(preferredLanguage, ignoreCase = true)) 1 else 0
                }.thenBy { rank.indexOf(formatOf(it)) }
            )
            .firstOrNull()
    }

    fun parse(text: String, format: TranscriptFormat): List<TranscriptSegment> {
        val raw = when (format) {
            TranscriptFormat.JSON -> parseJson(text)
            TranscriptFormat.VTT -> parseCues(text)
            TranscriptFormat.SRT -> parseCues(text)
            TranscriptFormat.HTML -> parseHtml(text)
            TranscriptFormat.TEXT -> parsePlain(text)
        }
        return Transcripts.merge(Transcripts.normalize(raw))
    }

    // ----- Podcasting 2.0 JSON -----

    fun parseJson(text: String): List<TranscriptSegment> {
        val root = json.parseToJsonElement(text)
        val segments: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["segments"] ?: root["results"])?.let { it as? JsonArray } ?: return emptyList()
            else -> return emptyList()
        }
        return segments.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val body = (o.str("body") ?: o.str("text"))?.trim().orEmpty()
            if (body.isEmpty()) return@mapNotNull null
            val start = o.num("startTime") ?: o.num("start") ?: return@mapNotNull null
            val end = o.num("endTime") ?: o.num("end") ?: start
            TranscriptSegment((start * 1000).toLong(), (end * 1000).toLong(), body, o.str("speaker")?.trim()?.ifEmpty { null })
        }
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.let { p ->
        p.doubleOrNull ?: p.contentOrNull?.let { Durations.parseToSeconds(it) }
    }

    // ----- WebVTT and SRT -----

    private val arrow = Regex("""^\s*(\S+)\s+-->\s+(\S+)""")
    private val voiceTag = Regex("""<v(?:\.[^\s>]*)?\s+([^>]+)>""")
    private val anyTag = Regex("""<[^>]+>""")

    fun parseCues(text: String): List<TranscriptSegment> {
        val out = ArrayList<TranscriptSegment>()
        val blocks = text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("""\n\s*\n"""))
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            val timingIdx = lines.indexOfFirst { arrow.containsMatchIn(it) }
            if (timingIdx < 0) continue // header, NOTE, STYLE, REGION
            val m = arrow.find(lines[timingIdx])!!
            val start = cueTime(m.groupValues[1]) ?: continue
            val end = cueTime(m.groupValues[2]) ?: start
            val body = lines.drop(timingIdx + 1)
            if (body.isEmpty()) continue
            var speaker: String? = null
            val joined = body.joinToString(" ") { line ->
                voiceTag.find(line)?.let { speaker = it.groupValues[1].trim() }
                decodeEntities(anyTag.replace(line, "")).trim()
            }
            // "Speaker: text" style used by some SRT files.
            val (spk, txt) = splitSpeaker(joined)
            out += TranscriptSegment(start, end, txt, speaker ?: spk)
        }
        return out
    }

    private val speakerPrefix = Regex("""^([A-Z][\w.'’ -]{0,30}):\s+(.+)$""")

    private fun splitSpeaker(s: String): Pair<String?, String> {
        val m = speakerPrefix.find(s) ?: return null to s
        return m.groupValues[1].trim() to m.groupValues[2].trim()
    }

    /** "00:01:02.500", "01:02.5", "00:01:02,500". */
    private fun cueTime(raw: String): Long? =
        Durations.parseToSeconds(raw.replace(',', '.'))?.let { (it * 1000).toLong() }

    // ----- HTML -----

    private val htmlTime = Regex("""<time[^>]*>([^<]+)</time>""", RegexOption.IGNORE_CASE)
    private val htmlCite = Regex("""<cite[^>]*>([^<]+)</cite>""", RegexOption.IGNORE_CASE)
    private val htmlPara = Regex("""<p[^>]*>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /**
     * The Podcasting 2.0 HTML layout is a run of optional <cite>speaker</cite>,
     * <time>0:00</time> and <p>text</p>. Paragraphs without a time are kept untimed.
     */
    fun parseHtml(text: String): List<TranscriptSegment> {
        val bodyAt = text.indexOf("<body", ignoreCase = true)
        val body = if (bodyAt < 0) text else text.substring(text.indexOf('>', bodyAt) + 1)
        data class Tok(val pos: Int, val kind: Char, val value: String)
        val toks = buildList {
            htmlTime.findAll(body).forEach { add(Tok(it.range.first, 't', it.groupValues[1])) }
            htmlCite.findAll(body).forEach { add(Tok(it.range.first, 'c', it.groupValues[1])) }
            htmlPara.findAll(body).forEach { add(Tok(it.range.first, 'p', it.groupValues[1])) }
        }.sortedBy { it.pos }
        if (toks.none { it.kind == 'p' }) return parsePlain(anyTag.replace(body.replace(Regex("(?i)<br\\s*/?>"), "\n"), ""))
        val out = ArrayList<TranscriptSegment>()
        var time: Long? = null
        var speaker: String? = null
        for (t in toks) when (t.kind) {
            't' -> time = Durations.parseToSeconds(t.value.trim())?.let { (it * 1000).toLong() }
            'c' -> speaker = decodeEntities(t.value).trim().trimEnd(':').ifEmpty { null }
            'p' -> {
                val txt = decodeEntities(anyTag.replace(t.value, " ")).replace(Regex("\\s+"), " ").trim()
                if (txt.isNotEmpty()) {
                    val start = time ?: TranscriptSegment.UNTIMED
                    out += TranscriptSegment(start, if (start >= 0) 0 else TranscriptSegment.UNTIMED, txt, speaker)
                }
                time = null
            }
        }
        // Mixed timed and untimed paragraphs: treat as untimed rather than guess.
        return if (out.any { !it.timed }) out.map { it.copy(startMs = TranscriptSegment.UNTIMED, endMs = TranscriptSegment.UNTIMED) } else out
    }

    fun parsePlain(text: String): List<TranscriptSegment> =
        text.replace("\r\n", "\n").split(Regex("""\n\s*\n|\n"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val (spk, txt) = splitSpeaker(line)
                TranscriptSegment(TranscriptSegment.UNTIMED, TranscriptSegment.UNTIMED, txt, spk)
            }

    private fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&rsquo;", "’")
        .replace("&lsquo;", "‘")
        .replace("&ldquo;", "“")
        .replace("&rdquo;", "”")
        .replace("&hellip;", "…")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&amp;", "&")
}
