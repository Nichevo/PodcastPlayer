package app.podcastplayer.core.pc

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.insights.ChapterChunk
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** An ad break a local language model found, in the transcribed file's times. */
@Serializable
data class PcAd(
    val startMs: Long,
    val endMs: Long,
    /** [LlmPass.KIND_SPONSOR], [LlmPass.KIND_PROMO] or [LlmPass.KIND_SELF]. */
    val kind: String,
    val confidence: Float,
)

/** One request to the model: instructions, the text, and the JSON shape the answer must have. */
data class LlmAsk(val system: String, val user: String, val schema: JsonObject)

/**
 * The PC helper's second pass over a finished transcript with a local language model (Ollama):
 * finds ad breaks by reading the whole transcript, names chapters and writes a short summary.
 * Everything here is plain text in and out, so it is tested without a model; the helper only
 * sends the [LlmAsk]s and hands the answers back to the parse functions.
 */
object LlmPass {
    const val KIND_SPONSOR = "sponsor"
    const val KIND_PROMO = "promo"
    const val KIND_SELF = "self"

    /** About 3,500 tokens of transcript per ad request: small enough for any model's context. */
    const val AD_WINDOW_CHARS = 14_000

    /** Lines repeated between windows, so an ad on a window edge is seen whole at least once. */
    const val AD_WINDOW_OVERLAP = 10

    /** Shorter "ads" are usually a passing mention, not a break worth skipping. */
    const val MIN_AD_MS = 8_000L

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    // ---------- Ads ----------

    /** A run of transcript lines; [first] is the index of its first line in the whole transcript. */
    data class Window(val first: Int, val lines: List<TranscriptSegment>)

    fun adWindows(lines: List<TranscriptSegment>, maxChars: Int = AD_WINDOW_CHARS, overlap: Int = AD_WINDOW_OVERLAP): List<Window> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<Window>()
        var start = 0
        while (start < lines.size) {
            var end = start
            var chars = 0
            while (end < lines.size && (end == start || chars + lines[end].text.length + 16 <= maxChars)) {
                chars += lines[end].text.length + 16
                end++
            }
            out += Window(start, lines.subList(start, end))
            if (end >= lines.size) break
            start = maxOf(start + 1, end - overlap)
        }
        return out
    }

    private val adSystem = """
        You find advertising in podcast transcripts so a listener can skip it.
        Mark three kinds of stretch:
        - "sponsor": a paid ad or sponsor read, read by the hosts or inserted, including its lead-in ("this episode is brought to you by") and its call to action (codes, web addresses, offers).
        - "promo": a trailer or plug for a different podcast, show or network.
        - "self": the show asking for support for itself: its own Patreon, membership, merch, tour or newsletter.
        Do not mark normal conversation, even when it mentions a company or product, and do not mark the show's own intro or outro unless it is one of the kinds above.
        Each stretch is given as the number of its first line and its last line. Most episodes have between zero and six stretches. If there is none, return an empty list.
    """.trimIndent()

    private val adSchema: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("ads") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("first") { put("type", "integer") }
                        putJsonObject("last") { put("type", "integer") }
                        putJsonObject("kind") {
                            put("type", "string")
                            putJsonArray("enum") { add(JsonPrimitive(KIND_SPONSOR)); add(JsonPrimitive(KIND_PROMO)); add(JsonPrimitive(KIND_SELF)) }
                        }
                    }
                    putJsonArray("required") { add(JsonPrimitive("first")); add(JsonPrimitive("last")); add(JsonPrimitive("kind")) }
                }
            }
        }
        putJsonArray("required") { add(JsonPrimitive("ads")) }
    }

    fun adAsk(window: Window, podcast: String, title: String): LlmAsk {
        val text = window.lines.mapIndexed { i, l -> "[${window.first + i}] (${clock(l.startMs)}) ${l.text.trim()}" }.joinToString("\n")
        val user = buildString {
            if (podcast.isNotBlank() || title.isNotBlank()) append("Podcast: ").append(podcast).append("\nEpisode: ").append(title).append("\n\n")
            append("Transcript lines ").append(window.first).append(" to ").append(window.first + window.lines.size - 1).append(":\n")
            append(text)
            append("\n\nReturn JSON: {\"ads\": [{\"first\": line number, \"last\": line number, \"kind\": \"sponsor\" | \"promo\" | \"self\"}]}")
        }
        return LlmAsk(adSystem, user, adSchema)
    }

    /** Reads the model's answer for [window]; line numbers outside the window are ignored. */
    fun parseAds(answer: String, window: Window, all: List<TranscriptSegment>): List<PcAd> {
        val obj = jsonObject(answer) ?: return emptyList()
        val list = (obj["ads"] as? JsonArray) ?: return emptyList()
        val lo = window.first
        val hi = window.first + window.lines.size - 1
        return list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            var a = o["first"].int() ?: return@mapNotNull null
            var b = o["last"].int() ?: a
            if (b < a) { val t = a; a = b; b = t }
            if (b < lo || a > hi) return@mapNotNull null
            a = a.coerceIn(lo, hi)
            b = b.coerceIn(lo, hi)
            val kind = when (o["kind"].str()?.lowercase()) {
                KIND_PROMO -> KIND_PROMO
                KIND_SELF -> KIND_SELF
                else -> KIND_SPONSOR
            }
            PcAd(all[a].startMs, maxOf(all[b].endMs, all[b].startMs), kind, confidenceFor(kind))
        }
    }

    /** Sponsor reads and promos are skipped automatically where the listener allows it; self-promotion is only offered. */
    fun confidenceFor(kind: String): Float = when (kind) {
        KIND_SPONSOR -> 0.9f
        KIND_PROMO -> 0.8f
        else -> 0.45f
    }

    /**
     * Joins what the windows found (overlapping windows report the same ad twice) and drops
     * passing mentions. Where the rule-based detector agrees, the model's ad gets a little more
     * confidence; rule-based finds the model didn't confirm are left out.
     */
    fun mergeAds(found: List<PcAd>, rules: List<AdSegment> = emptyList(), joinGapMs: Long = 3_000): List<PcAd> {
        val out = ArrayList<PcAd>()
        for (ad in found.sortedBy { it.startMs }) {
            val last = out.lastOrNull()
            if (last != null && ad.startMs <= last.endMs + joinGapMs) {
                val strongest = if (ad.confidence > last.confidence) ad else last
                out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, ad.endMs), kind = strongest.kind, confidence = strongest.confidence)
            } else out += ad
        }
        return out.filter { it.endMs - it.startMs >= MIN_AD_MS }.map { ad ->
            val agreed = rules.any { it.startMs < ad.endMs && ad.startMs < it.endMs }
            if (agreed) ad.copy(confidence = (ad.confidence + 0.05f).coerceAtMost(0.98f)) else ad
        }
    }

    fun toAdSegments(ads: List<PcAd>): List<AdSegment> =
        ads.map { AdSegment(it.startMs, it.endMs, AdDetector.SOURCE_AI, it.confidence) }

    // ---------- Chapters and summary ----------

    private val chapterSystem = """
        You write chapter titles for podcast episodes.
        Given one stretch of an episode's transcript, return a short, specific title of at most eight words naming what is discussed (not "Discussion" or "Introduction" unless that is all it is), and one sentence summing up what is said.
    """.trimIndent()

    private val chapterSchema: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("title") { put("type", "string") }
            putJsonObject("summary") { put("type", "string") }
        }
        putJsonArray("required") { add(JsonPrimitive("title")); add(JsonPrimitive("summary")) }
    }

    fun chapterAsk(chunk: ChapterChunk, podcast: String, title: String): LlmAsk = LlmAsk(
        chapterSystem,
        "Podcast: $podcast\nEpisode: $title\nThis stretch starts at ${clock(chunk.startMs)}.\n\n${chunk.text}\n\n" +
            "Return JSON: {\"title\": \"...\", \"summary\": \"...\"}",
        chapterSchema,
    )

    data class ChapterText(val title: String, val summary: String)

    fun parseChapter(answer: String): ChapterText? {
        val o = jsonObject(answer) ?: return null
        val title = tidyTitle(o["title"].str().orEmpty())
        if (title.isEmpty()) return null
        return ChapterText(title, o["summary"].str().orEmpty().trim())
    }

    private val summarySystem = """
        You summarise podcast episodes for someone deciding what to listen to, and remembering what they heard.
        Given the episode's chapter notes in order, return three to five short bullet points covering the main ideas, claims and guests. Plain sentences, no bullet marks, no preamble.
    """.trimIndent()

    private val summarySchema: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("points") {
                put("type", "array")
                putJsonObject("items") { put("type", "string") }
            }
        }
        putJsonArray("required") { add(JsonPrimitive("points")) }
    }

    fun summaryAsk(notes: List<ChapterText>, podcast: String, title: String): LlmAsk = LlmAsk(
        summarySystem,
        "Podcast: $podcast\nEpisode: $title\n\nChapter notes:\n" +
            notes.joinToString("\n") { "- ${it.title}: ${it.summary}" } +
            "\n\nReturn JSON: {\"points\": [\"...\", \"...\"]}",
        summarySchema,
    )

    /** The summary as the phone shows it: one bullet per line. */
    fun parseSummary(answer: String): String? {
        val o = jsonObject(answer) ?: return null
        val points = (o["points"] as? JsonArray).orEmpty()
            .mapNotNull { it.str()?.trim()?.trimStart('*', '-', '•', ' ')?.trim() }
            .filter { it.isNotEmpty() }
            .take(6)
        return points.takeIf { it.isNotEmpty() }?.joinToString("\n") { "• $it" }
    }

    /** Chapters for the phone from the chunks and the titles the model gave them; ad chunks keep "Ad break". */
    fun chapters(chunks: List<ChapterChunk>, titles: List<ChapterText?>): List<AutoChapter> =
        chunks.mapIndexed { i, c ->
            if (c.ad) AutoChapter(c.startMs, "Ad break", ad = true)
            else AutoChapter(c.startMs, titles.getOrNull(i)?.title ?: "Part ${i + 1}")
        }

    /** Ad stretches the model found, as the chunker expects them. */
    fun adsForChapters(ads: List<PcAd>): List<AdSegment> = toAdSegments(ads.filter { it.kind != KIND_SELF })

    // ---------- Picking a model ----------

    /** Good general chat models for this, best first, matched by name prefix. */
    private val preferred = listOf(
        "qwen3.8", "qwen3.6", "gemma4", "qwen3:14b", "qwen3:30b", "gpt-oss:20b", "qwen3:32b", "gemma3:12b", "gemma3:27b",
        "mistral-small", "qwen2.5:14b", "phi4", "qwen3", "gemma3", "llama3.1", "llama3.2", "qwen2.5", "mistral",
    )

    /** Models that only make embeddings or read images can't do this at all. */
    fun usable(name: String): Boolean {
        val n = name.lowercase()
        return listOf("embed", "bge-", "minilm", "rerank", "llava", "moondream", "whisper").none { it in n }
    }

    /** Coding and long-reasoning models work but are slow or off-topic here: only used when chosen by hand. */
    private fun goodDefault(name: String): Boolean {
        val n = name.lowercase()
        return listOf("coder", "devstral", "deepseek-r1", "codellama", "starcoder").none { it in n }
    }

    /** Larger models don't fit on a 32 GB card next to Whisper and would crawl from system memory. */
    const val MAX_AUTO_BYTES = 24_000_000_000L

    /**
     * The configured model when it's installed, else the best installed one that suits the job
     * and fits ([sizes] in bytes, when known), else any usable one, else null.
     */
    fun pickModel(installed: List<String>, configured: String?, sizes: Map<String, Long> = emptyMap()): String? {
        val ok = installed.filter(::usable)
        if (configured != null && configured in ok) return configured
        val good = ok.filter { goodDefault(it) && (sizes[it] ?: 0L) <= MAX_AUTO_BYTES }
        for (p in preferred) good.firstOrNull { it.lowercase().startsWith(p) }?.let { return it }
        return good.firstOrNull() ?: ok.firstOrNull()
    }

    // ---------- Helpers ----------

    /** The JSON object in a model's answer, ignoring thinking, code fences and chatter around it. */
    fun jsonObject(answer: String): JsonObject? {
        val noThink = answer.replace(Regex("(?s)<think>.*?</think>"), "")
        val start = noThink.indexOf('{')
        val end = noThink.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { lenient.parseToJsonElement(noThink.substring(start, end + 1)).jsonObject }.getOrNull()
    }

    private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull() }
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

    fun tidyTitle(raw: String, maxChars: Int = 80): String {
        val t = raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            .trim().trim('"', '\'', '*', '#', ' ').removeSuffix(".").trim()
        if (t.length <= maxChars) return t
        val cut = t.take(maxChars)
        val space = cut.lastIndexOf(' ')
        return (if (space > maxChars / 2) cut.take(space) else cut).trimEnd(',', ';', ':', ' ') + "…"
    }

    fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        fun two(n: Long) = n.toString().padStart(2, '0')
        return if (h > 0) "$h:${two(m)}:${two(sec)}" else "$m:${two(sec)}"
    }
}

/**
 * How the phone records that the PC's model already checked a transcript for ads, without a
 * database change: the transcript's detail (normally the Whisper model) gains " · ads: <model>".
 */
object PcAiAds {
    private const val MARK = " · ads: "

    fun detail(whisperModel: String, llmModel: String?): String =
        if (llmModel.isNullOrBlank()) whisperModel else whisperModel + MARK + llmModel

    fun checked(detail: String?): Boolean = detail?.contains(MARK) == true
}
