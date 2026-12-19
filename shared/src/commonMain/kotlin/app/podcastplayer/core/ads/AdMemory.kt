package app.podcastplayer.core.ads

import app.podcastplayer.core.transcript.TranscriptSegment

/**
 * What a podcast's past ads sounded like, so the same ads are spotted in later episodes.
 *
 * Shows run the same sponsor reads and network promos for weeks, word for word. Every time an
 * ad is found with confidence (by the PC's language model, the publisher's chapters, or a strong
 * rule-based match) its wording is remembered as short runs of words. A line in a new episode
 * that mostly repeats remembered wording is an ad again, even with no sponsor phrase in it.
 *
 * Only fingerprints are kept (hashes of four-word runs), oldest forgotten first, so it stays
 * small and holds no readable text.
 */
class AdMemory(fingerprints: Iterable<Long> = emptyList(), private val capacity: Int = DEFAULT_CAPACITY) {
    // Insertion order is age: re-seeing a fingerprint moves it to the newest end.
    private val known = LinkedHashSet<Long>().apply { fingerprints.forEach { add(it) } }

    val size: Int get() = known.size

    /** Oldest first, for saving. */
    fun fingerprints(): List<Long> = known.toList()

    fun knows(text: String): Boolean {
        val f = shingles(text)
        if (f.size < MIN_SHINGLES) return false
        return f.count { it in known } >= f.size * MATCH_SHARE
    }

    /**
     * Remembers the wording of [ads] in [segments]. Wording that also turns up outside the ads in
     * the same episode (the show's own catchphrases, a guest's name) is left out, so normal talk
     * isn't learned as an ad. Returns true if anything new was learned.
     */
    fun learn(segments: List<TranscriptSegment>, ads: List<AdSegment>): Boolean {
        val learnable = ads.filter { it.source != AdDetector.SOURCE_KNOWN && it.confidence >= LEARN_MIN_CONFIDENCE }
        if (learnable.isEmpty()) return false
        val inAd = HashSet<Long>()
        val outside = HashSet<Long>()
        for (s in segments) {
            if (!s.timed) continue
            val mid = (s.startMs + s.endMs) / 2
            if (learnable.any { mid in it }) inAd += shingles(s.text) else outside += shingles(s.text)
        }
        inAd.removeAll(outside)
        var changed = false
        for (f in inAd) {
            if (known.remove(f)) known.add(f) else { known.add(f); changed = true }
        }
        while (known.size > capacity) known.remove(known.first())
        return changed
    }

    /**
     * Forgets the wording of [span] in [segments]: the listener went back into a skipped ad, so it
     * may not have been one. Returns true if anything was forgotten.
     */
    fun forget(segments: List<TranscriptSegment>, span: AdSegment): Boolean {
        var changed = false
        for (s in segments) {
            if (!s.timed || (s.startMs + s.endMs) / 2 !in span) continue
            for (f in shingles(s.text)) if (known.remove(f)) changed = true
        }
        return changed
    }

    /**
     * The listener skipped forward from [fromMs] to [toMs] by hand. If what they skipped sounds like
     * an ad (a sponsor phrase, or wording from this show's past ads), returns it as an ad to learn
     * from, starting at the first line that sounds like one. Otherwise null: skipping a boring bit of
     * conversation teaches nothing.
     */
    fun skippedAd(segments: List<TranscriptSegment>, fromMs: Long, toMs: Long): AdSegment? {
        if (toMs - fromMs !in SKIP_MIN_MS..SKIP_MAX_MS) return null
        val inside = segments.filter { it.timed && (it.startMs + it.endMs) / 2 in fromMs until toMs }.sortedBy { it.startMs }
        if (inside.none { AdDetector.hasSponsorPhrase(it.text) || knows(it.text) }) return null
        // Most lines of an ad have no tell-tale phrase, so keep everything skipped after the first one that does.
        val start = inside.first { AdDetector.score(it.text) > 0 || knows(it.text) }.startMs
        val end = inside.last().endMs
        if (end - start < MIN_AD_MS) return null
        return AdSegment(start, end, AdDetector.SOURCE_SKIPPED, SKIPPED_CONFIDENCE)
    }

    /**
     * Ads in a new episode made of remembered wording: runs of known lines, joined across
     * short gaps (a line the transcriber heard a little differently), at least [MIN_AD_MS] long.
     */
    fun find(segments: List<TranscriptSegment>): List<AdSegment> {
        if (known.isEmpty()) return emptyList()
        val segs = segments.filter { it.timed }.sortedBy { it.startMs }
        val hits = segs.filter { knows(it.text) }
        val out = ArrayList<AdSegment>()
        var start = -1L
        var end = -1L
        for (h in hits) {
            if (start >= 0 && h.startMs - end <= JOIN_GAP_MS) {
                end = maxOf(end, h.endMs)
            } else {
                if (start >= 0 && end - start >= MIN_AD_MS) out += AdSegment(start, end, AdDetector.SOURCE_KNOWN, CONFIDENCE)
                start = h.startMs
                end = h.endMs
            }
        }
        if (start >= 0 && end - start >= MIN_AD_MS) out += AdSegment(start, end, AdDetector.SOURCE_KNOWN, CONFIDENCE)
        return out
    }

    companion object {
        const val DEFAULT_CAPACITY = 20_000
        /** Ads below this aren't trusted enough to learn from (keeps a wrong guess from spreading). */
        const val LEARN_MIN_CONFIDENCE = 0.75f
        const val CONFIDENCE = 0.85f
        const val MIN_AD_MS = 10_000L
        /** A stretch the listener skipped that sounded like an ad: trusted enough to learn from. */
        const val SKIPPED_CONFIDENCE = 0.8f
        const val SKIP_MIN_MS = 10_000L
        const val SKIP_MAX_MS = 5 * 60_000L
        const val JOIN_GAP_MS = 12_000L
        private const val WORDS = 4
        private const val MIN_SHINGLES = 3
        private const val MATCH_SHARE = 0.6

        private val nonWord = Regex("[^a-z0-9']+")

        /** Hashes of every run of four words in [text], ignoring case and punctuation. */
        fun shingles(text: String): Set<Long> {
            val words = text.lowercase().replace('’', '\'').split(nonWord).map { it.trim('\'') }.filter { it.isNotEmpty() }
            if (words.size < WORDS) return emptySet()
            val out = HashSet<Long>()
            for (i in 0..words.size - WORDS) out += fnv(words.subList(i, i + WORDS).joinToString(" "))
            return out
        }

        private fun fnv(s: String): Long {
            var h = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
            for (c in s) {
                h = h xor c.code.toLong()
                h *= 0x100000001b3L
            }
            return h
        }
    }
}
