package app.podcastplayer.core.ads

import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.serialization.Serializable

@Serializable
data class AdSegment(
    val startMs: Long,
    val endMs: Long,
    /** "transcript", "chapter", "ai" (found by the PC helper's language model) or "known" (wording from the show's past ads, see [AdMemory]). */
    val source: String,
    /** 0..1; how sure the detector is. Automatic skipping only uses confident ones. */
    val confidence: Float,
) {
    val durationMs: Long get() = endMs - startMs
    operator fun contains(positionMs: Long) = positionMs in startMs until endMs
}

/**
 * Finds sponsor reads and ad breaks in a transcript, on the phone and for free.
 *
 * Ads are inserted dynamically, so their positions differ for every download and
 * have to be found per file. This is a rule-based pass over the transcript text:
 * sponsor phrases ("brought to you by", "promo code", "free trial") seed a block,
 * which grows over neighbouring lines that still sound like an ad and stops at
 * "back to the show". It will miss some ads and occasionally mark a host chatting
 * about a product, which is why the default is to mark ads and offer a tap to skip.
 */
object AdDetector {
    const val SOURCE_TRANSCRIPT = "transcript"
    const val SOURCE_CHAPTER = "chapter"
    /** Found by a language model on the PC reading the whole transcript (see core/pc/LlmPass). */
    const val SOURCE_AI = "ai"
    /** Repeats wording from the same show's past ads (see [AdMemory]). */
    const val SOURCE_KNOWN = "known"
    /** A stretch the listener skipped by hand that sounded like an ad (only learned from, never stored). */
    const val SOURCE_SKIPPED = "skipped"

    /** Confidence of a find worth offering to skip, but not worth skipping by itself. */
    const val UNSURE = 0.45f

    /** Phrases that on their own say "this is an ad". */
    private val strong = listOf(
        "brought to you by", "sponsored by", "is sponsored", "our sponsor", "today's sponsor", "this week's sponsor",
        "episode's sponsor", "a word from our", "support for this podcast", "support for the show", "support for this show",
        "support for today's", "this podcast is supported", "this episode is supported", "this message comes from",
        "promo code", "promotional code", "offer code", "discount code", "use code", "use the code", "with code",
        "enter code", "checkout code", "free trial", "terms apply", "terms and conditions apply", "limited time offer",
        "first month free", "first box", "percent off", "% off", "free shipping", "exclusive offer", "special offer",
        "listeners get", "for listeners of", "go to betterhelp", "squarespace.com", "hellofresh", "athletic greens",
        "ag1", "nordvpn", "expressvpn", "shopify.com", "audible.com", "zocdoc", "rocket money", "factor meals",
        "you've been listening to an ad", "paid for by",
    )

    /** Phrases that sound like an ad but also turn up in normal talk. */
    private val weak = listOf(
        "dot com", ".com", "slash", "sign up", "visit ", "head to ", "head over to", "go to ", "download the app",
        "app store", "subscription", "per month", "a month", "today only", "right now", "get started", "save ",
        "discount", "deal", "offer", "trial", "risk-free", "money-back", "guarantee", "customers", "order",
        "plans start", "learn more", "check out", "link in the show notes", "in the show notes",
    )

    /** Phrases that end an ad break. */
    private val backToShow = listOf(
        "back to the show", "back to the episode", "back to our conversation", "and now back", "now, back", "we're back",
        "welcome back", "let's get back", "let's jump back",
    )

    private val chapterAd = Regex("""\b(ad|ads|advert|adverts|advertisement|advertisements|sponsor|sponsors|sponsored|promo|commercial|commercials|ad break)\b""", RegexOption.IGNORE_CASE)

    data class Options(
        val minMs: Long = 12_000,
        val maxMs: Long = 4 * 60_000,
        /** Ad blocks this close together are one break. */
        val joinGapMs: Long = 20_000,
        /** Several ads in a row can run on well past [maxMs]; past this it's an episode about shopping, not a break. */
        val maxBreakMs: Long = 10 * 60_000,
    )

    fun score(text: String): Int {
        val t = " " + text.lowercase().replace('’', '\'') + " "
        var s = 0
        for (p in strong) if (p in t) s += 3
        for (p in weak) if (p in t) s += 1
        return s
    }

    fun hasSponsorPhrase(text: String): Boolean {
        val t = " " + text.lowercase().replace('’', '\'') + " "
        return strong.any { it in t }
    }

    private fun endsBreak(text: String): Boolean {
        val t = text.lowercase().replace('’', '\'')
        return backToShow.any { it in t }
    }

    fun detect(segments: List<TranscriptSegment>, options: Options = Options()): List<AdSegment> {
        val segs = segments.filter { it.timed }.sortedBy { it.startMs }
        if (segs.isEmpty()) return emptyList()
        val scores = segs.map { score(it.text) }
        val seeds = segs.map { hasSponsorPhrase(it.text) }
        val inAd = BooleanArray(segs.size)

        for (i in segs.indices) {
            if (!seeds[i]) continue
            // Grow backwards over lines that still sound like an ad, or are very close to the seed.
            var a = i
            while (a > 0 && !inAd[a - 1] && (scores[a - 1] >= 1 || segs[i].startMs - segs[a - 1].startMs < 8_000) &&
                segs[i].startMs - segs[a - 1].startMs < options.maxMs && !endsBreak(segs[a - 1].text)
            ) a--
            // Grow forwards until it stops sounding like an ad for a while, or the host says "back to the show".
            var b = i
            var quiet = 0
            while (b + 1 < segs.size && segs[b + 1].endMs - segs[a].startMs < options.maxMs) {
                if (endsBreak(segs[b].text) && b > i) break
                val next = scores[b + 1]
                if (next >= 1) { quiet = 0; b++ }
                else if (quiet < 1 && segs[b + 1].endMs - segs[b].endMs < 15_000 && !endsBreak(segs[b + 1].text)) { quiet++; b++ }
                else break
            }
            // Don't end on a line that didn't sound like an ad.
            while (b > i && scores[b] == 0) b--
            for (k in a..b) inAd[k] = true
        }

        // Collect runs, then join runs that are close together.
        val raw = ArrayList<Pair<IntRange, Int>>()
        var k = 0
        while (k < segs.size) {
            if (!inAd[k]) { k++; continue }
            val start = k
            var total = 0
            while (k < segs.size && inAd[k]) { total += scores[k]; k++ }
            raw += (start until k) to total
        }
        val joined = ArrayList<Pair<IntRange, Int>>()
        for (r in raw) {
            val last = joined.lastOrNull()
            if (last != null && segs[r.first.first].startMs - segs[last.first.last].endMs <= options.joinGapMs) {
                joined[joined.lastIndex] = (last.first.first..r.first.last) to (last.second + r.second)
            } else joined += r
        }

        return joined.mapNotNull { (range, total) ->
            val start = segs[range.first].startMs
            val end = segs[range.last].endMs
            val dur = end - start
            if (dur < options.minMs || dur > options.maxBreakMs) return@mapNotNull null
            val strongLines = range.count { seeds[it] }
            var confidence = (0.35f + 0.15f * strongLines + 0.03f * total).coerceAtMost(1f)
            if (dur > options.maxMs + options.joinGapMs) {
                // A long break of many ads keeps bringing up sponsors. With fewer of those it's only
                // offered, not skipped by itself, and with hardly any it's talk about a product.
                val perMinute = strongLines * 60_000f / dur
                if (perMinute < 0.5f) return@mapNotNull null
                if (perMinute < 1f) confidence = minOf(confidence, UNSURE)
            }
            AdSegment(start, end, SOURCE_TRANSCRIPT, confidence)
        }
    }

    /** Chapters the publisher titled as ads or sponsors. */
    fun fromChapters(chapters: List<Chapter>, durationMs: Long?): List<AdSegment> {
        val sorted = chapters.sortedBy { it.startSeconds }
        return sorted.mapIndexedNotNull { i, c ->
            if (!chapterAd.containsMatchIn(c.title)) return@mapIndexedNotNull null
            val start = (c.startSeconds * 1000).toLong()
            val end = sorted.getOrNull(i + 1)?.let { (it.startSeconds * 1000).toLong() } ?: durationMs ?: return@mapIndexedNotNull null
            if (end <= start) null else AdSegment(start, end, SOURCE_CHAPTER, 0.9f)
        }
    }

    /** Joins overlapping ad segments from different sources. */
    fun combine(vararg lists: List<AdSegment>): List<AdSegment> {
        val all = lists.flatMap { it }.sortedBy { it.startMs }
        val out = ArrayList<AdSegment>()
        for (s in all) {
            val last = out.lastOrNull()
            if (last != null && s.startMs <= last.endMs) {
                out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, s.endMs), confidence = maxOf(last.confidence, s.confidence))
            } else out += s
        }
        return out
    }
}

/**
 * What the player should do about ads at a given moment. Pure so it can be tested:
 * the service calls [check] every second while playing.
 *
 * Ads often come in a row (two or three sponsor reads, then a trailer for another show), and the
 * detectors can report each one separately. Everything here works on the whole break: ads that
 * start within [breakGapMs] of the previous one's end are skipped together, in one jump.
 */
class AdSkipState(
    segments: List<AdSegment>,
    /** Can change while playing (the player's Auto-skip toggle). */
    var autoSkip: Boolean,
    private val autoSkipMinConfidence: Float = 0.5f,
    /** Ads this close after the previous one are part of the same break. */
    private val breakGapMs: Long = 20_000,
) {
    private val segments = segments.sortedBy { it.startMs }

    /** Ads the listener went back into after an automatic skip: never auto-skip those again this time. */
    private val undone = HashSet<Long>()

    sealed interface Action {
        data object None : Action
        /** Inside an ad: light up the "Skip ad" button, which jumps to the end of the break ([segment] covers it all). */
        data class Offer(val segment: AdSegment) : Action
        /** Skip the whole break ([segment]) now, and show "Skipped ad · Undo". */
        data class AutoSkip(val segment: AdSegment) : Action
    }

    fun segmentAt(positionMs: Long): AdSegment? = segments.firstOrNull { positionMs in it }

    /**
     * The ad break playing at [positionMs]: from the ad playing there to the end of the last ad
     * that follows on within [breakGapMs], or null outside ads. Ads the listener undid end the
     * break, so a skip never jumps over one they chose to hear.
     */
    fun breakAt(positionMs: Long): AdSegment? {
        val first = segmentAt(positionMs) ?: return null
        var end = first.endMs
        var confidence = first.confidence
        for (s in segments) {
            if (s.endMs <= end) continue
            if (s.startMs > end + breakGapMs) break
            if (s !== first && s.startMs in undone) break
            end = s.endMs
            confidence = maxOf(confidence, s.confidence)
        }
        return first.copy(endMs = end, confidence = confidence)
    }

    fun check(positionMs: Long): Action {
        val s = segmentAt(positionMs) ?: return Action.None
        val span = breakAt(positionMs) ?: return Action.None
        // Too close to the end to bother: just let it play.
        if (span.endMs - positionMs < 2_000) return Action.None
        // Whether to skip on its own depends on the ad playing now, not the ones after it.
        return if (autoSkip && s.confidence >= autoSkipMinConfidence && s.startMs !in undone &&
            positionMs - s.startMs < 10_000
        ) Action.AutoSkip(span) else Action.Offer(span)
    }

    /** The listener went back into [skipped] (a whole break): don't auto-skip any ad in it again. */
    fun undo(skipped: AdSegment) {
        for (s in segments) if (s.startMs < skipped.endMs && skipped.startMs < s.endMs) undone += s.startMs
        undone += skipped.startMs
    }
}
