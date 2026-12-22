package app.podcastplayer.core.audio

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A stretch of one voice. [voice] is 0 for whoever talks most, 1 next, …; [AD] for ads. */
data class VoiceTurn(val startMs: Long, val endMs: Long, val voice: Int) {
    companion object { const val AD = -1 }
}

data class VoiceSummary(
    val turns: List<VoiceTurn>,
    val voices: Int,
    /** Each voice's average voiceprint, by voice; empty when voices were only guessed from their tone. */
    val centres: List<FloatArray> = emptyList(),
) {
    /** The show voice heard at [ms], or null (nobody, or an ad). */
    fun voiceAt(ms: Long): Int? = turnAt(ms)?.voice?.takeIf { it >= 0 }

    private fun turnAt(ms: Long): VoiceTurn? {
        val i = turns.binarySearch { if (it.endMs <= ms) -1 else if (it.startMs > ms) 1 else 0 }
        return turns.getOrNull(i)
    }

    /** Who (or [VoiceTurn.AD]) is heard longest between two times, or null if nobody is. */
    fun mostlyAt(startMs: Long, endMs: Long): Int? {
        var i = turns.binarySearch { if (it.endMs <= startMs) -1 else 1 }.let { if (it < 0) -it - 1 else it }
        val heard = HashMap<Int, Long>()
        while (i < turns.size && turns[i].startMs < endMs) {
            val t = turns[i++]
            heard[t.voice] = (heard[t.voice] ?: 0) + minOf(t.endMs, endMs) - maxOf(t.startMs, startMs)
        }
        return heard.maxByOrNull { it.value }?.key
    }

    /** Talk time per voice (index = voice), then ads last. */
    fun talkMs(): List<Long> = List(voices) { v -> turns.filter { it.voice == v }.sumOf { it.endMs - it.startMs } }
    val adMs: Long get() = turns.filter { it.voice == VoiceTurn.AD }.sumOf { it.endMs - it.startMs }
}

/** Why an ad break was marked, in a few words each ("+5 dB", "brighter", "new voice", "sponsor phrase"). */
data class AdReason(val ad: AdSegment, val reasons: List<String>, val count: Int)

/**
 * Works out who is talking when. With [VoicePrints] (a speaker recognition model) it can tell
 * similar voices apart. Without them it falls back to a rough guess from the [SoundProfile]'s
 * overall tone, which can merge people who sound alike: it groups stretches (transcript lines,
 * or a few seconds each when there's no transcript) whose voices sound alike, and picks how many voices there seem to be (one to four).
 * Ads are left out of the grouping (they bring voices of their own) and shown as ads.
 */
object Voices {
    private const val MAX_VOICES = 4
    private const val WINDOW_MS = 4_000L
    /** How far apart (in standardised fingerprint units) two voices must be to count as two people. */
    private const val MIN_VOICE_GAP = 1.5

    /** [units]: stretches to label, usually transcript lines (start, end in ms). */
    fun summarise(profile: SoundProfile, ads: List<AdSegment>, units: List<Pair<Long, Long>> = emptyList(), prints: VoicePrints? = null): VoiceSummary {
        if (prints != null && prints.prints.any { it != null }) return fromPrints(prints, ads)
        val total = profile.seconds * 1000L
        val spans = (units.takeIf { it.size >= 8 } ?: (0 until total step WINDOW_MS).map { it to minOf(total, it + WINDOW_MS) })
            .filter { it.second > it.first }
            .sortedBy { it.first }
        val typical = profile.typicalLoudDb()
        val isAd = spans.map { (a, b) -> ads.any { val mid = (a + b) / 2; mid in it } }
        // Stretches that touch an ad at all are left out of the grouping: half ad, half show, they'd look like a voice of their own.
        val touchesAd = spans.map { (a, b) -> ads.any { it.startMs < b && a < it.endMs } }
        val feats = spans.mapIndexed { i, (a, b) -> if (touchesAd[i]) null else meanVoice(profile, a, b, typical) }
        val talk = spans.indices.filter { !isAd[it] && feats[it] != null }
        val labels = IntArray(spans.size) { -2 }
        var k = 0
        if (talk.isNotEmpty()) {
            val x = normalise(talk.map { feats[it]!! })
            val weights = talk.map { (spans[it].second - spans[it].first).toDouble() }
            val (assign, kk) = cluster(x, weights)
            k = kk
            // Voice 0 talks most.
            val time = DoubleArray(k)
            assign.forEachIndexed { i, c -> time[c] += weights[i] }
            val order = (0 until k).sortedByDescending { time[it] }
            val rank = IntArray(k).also { r -> order.forEachIndexed { pos, c -> r[c] = pos } }
            talk.forEachIndexed { i, idx -> labels[idx] = rank[assign[i]] }
        }
        spans.indices.forEach { if (isAd[it]) labels[it] = VoiceTurn.AD }
        return VoiceSummary(turns(spans, labels), k)
    }

    /** Each voiceprint's stretch, sorted into people. Prints that touch an ad are left out, as above. */
    private fun fromPrints(prints: VoicePrints, ads: List<AdSegment>): VoiceSummary {
        val w = VoicePrints.WINDOW_MS
        val spans = prints.prints.indices.map { it * w to (it + 1) * w }
        val talk = spans.indices.filter { i -> prints.prints[i] != null && ads.none { it.startMs < spans[i].second && spans[i].first < it.endMs } }
        val (group, k) = VoiceGroups.group(talk.map { prints.prints[it]!! }, MAX_VOICES)
        // Voice 0 talks most.
        val order = (0 until k).sortedByDescending { g -> group.count { it == g } }
        val labels = IntArray(spans.size) { -2 }
        talk.forEachIndexed { i, idx -> labels[idx] = order.indexOf(group[i]) }
        spans.forEachIndexed { i, (a, b) -> if (ads.any { (a + b) / 2 in it }) labels[i] = VoiceTurn.AD }
        val centres = order.map { g -> VoiceGroups.centre(talk.indices.filter { group[it] == g }.map { prints.prints[talk[it]]!! }) }
        return VoiceSummary(turns(spans, labels), k, centres)
    }

    /** Joins neighbouring stretches of the same voice; quiet stretches (label -2) take their neighbour's. */
    private fun turns(spans: List<Pair<Long, Long>>, labels: IntArray): List<VoiceTurn> {
        val turns = ArrayList<VoiceTurn>()
        spans.forEachIndexed { i, (a, b) ->
            val v = if (labels[i] == -2) turns.lastOrNull()?.voice ?: return@forEachIndexed else labels[i]
            val last = turns.lastOrNull()
            if (last != null && last.voice == v && a - last.endMs < 3_000) turns[turns.lastIndex] = last.copy(endMs = b)
            else turns += VoiceTurn(a, b, v)
        }
        return turns
    }

    /**
     * Why each ad break was marked: how it came to be found, and how it sounds different from
     * the rest of the episode (louder, brighter or darker, a voice not heard in the show).
     * Ads within 20 s of each other are one break, as the player skips them.
     */
    fun adReasons(profile: SoundProfile?, ads: List<AdSegment>, summary: VoiceSummary? = null): List<AdReason> {
        val breaks = ArrayList<Pair<AdSegment, MutableList<AdSegment>>>()
        for (a in ads.sortedBy { it.startMs }) {
            val last = breaks.lastOrNull()
            if (last != null && a.startMs <= last.first.endMs + 20_000) {
                breaks[breaks.lastIndex] = last.first.copy(endMs = maxOf(last.first.endMs, a.endMs)) to last.second.apply { add(a) }
            } else breaks += a to mutableListOf(a)
        }
        val typicalLoud = profile?.typicalLoudDb() ?: Float.NaN
        val typicalTone = profile?.typicalToneHz() ?: Float.NaN
        return breaks.map { (span, parts) ->
            val r = ArrayList<String>()
            if (profile != null) {
                val loud = SoundProfile.median(secondsOf(profile.loudDb, span).filter { it > SoundProfile.SILENT_DB })
                val tone = SoundProfile.median(secondsOf(profile.toneHz, span))
                val dLoud = loud - typicalLoud
                if (!dLoud.isNaN() && abs(dLoud) >= 2f) r += (if (dLoud > 0) "+" else "−") + "${abs(dLoud).roundToInt()} dB"
                if (!tone.isNaN() && !typicalTone.isNaN()) {
                    val ratio = tone / typicalTone
                    if (ratio >= 1.15f) r += "brighter" else if (ratio <= 0.87f) r += "darker"
                }
                if (summary != null && newVoice(profile, span, summary)) r += "new voice"
            }
            val sources = parts.map { it.source }.toSet()
            if (AdDetector.SOURCE_KNOWN in sources) r += "seen in past episodes"
            if (AdDetector.SOURCE_AI in sources) r += "found by PC AI"
            if (AdDetector.SOURCE_TRANSCRIPT in sources) r += "sponsor phrase"
            if (AdDetector.SOURCE_CHAPTER in sources) r += "publisher's chapter"
            AdReason(span, r, parts.size)
        }
    }

    /** How much louder ads are than the show (dB), or null without enough to go on. */
    fun loudnessJumpDb(profile: SoundProfile, ad: AdSegment): Float? {
        val loud = SoundProfile.median(secondsOf(profile.loudDb, ad).filter { it > SoundProfile.SILENT_DB })
        val d = loud - profile.typicalLoudDb()
        return d.takeIf { !it.isNaN() }
    }

    private fun secondsOf(values: FloatArray, span: AdSegment): List<Float> {
        val a = (span.startMs / 1000).toInt().coerceAtLeast(0)
        val b = ((span.endMs + 999) / 1000).toInt().coerceAtMost(values.size)
        return (a until b).map { values[it] }.filter { !it.isNaN() }
    }

    /** True if the ad's voice is unlike every show voice (further than most show stretches are from their own voice). */
    private fun newVoice(profile: SoundProfile, span: AdSegment, summary: VoiceSummary): Boolean {
        if (summary.voices == 0) return false
        val typical = profile.typicalLoudDb()
        val ad = meanVoice(profile, span.startMs, span.endMs, typical) ?: return false
        val show = summary.turns.filter { it.voice >= 0 }
        val centres = (0 until summary.voices).mapNotNull { v ->
            val ts = show.filter { it.voice == v }
            val vs = ts.mapNotNull { meanVoice(profile, it.startMs, it.endMs, typical) }
            if (vs.isEmpty()) null else mean(vs)
        }
        if (centres.isEmpty()) return false
        val spread = show.mapNotNull { t -> meanVoice(profile, t.startMs, t.endMs, typical)?.let { f -> centres[t.voice.coerceAtMost(centres.lastIndex)].let { dist(f, it) } } }
            .sorted()
        if (spread.size < 4) return false
        val p80 = spread[(spread.size * 0.8).toInt().coerceAtMost(spread.lastIndex)]
        return centres.minOf { dist(ad, it) } > p80 * 1.2
    }

    private fun meanVoice(profile: SoundProfile, fromMs: Long, toMs: Long, typicalDb: Float): DoubleArray? {
        val a = (fromMs / 1000).toInt().coerceAtLeast(0)
        val b = ((toMs + 999) / 1000).toInt().coerceAtMost(profile.seconds)
        val acc = DoubleArray(SoundProfile.VOICE_DIMS)
        var n = 0
        for (s in a until b) {
            val l = profile.loudDb[s]
            if (l.isNaN() || l < typicalDb - 15) continue
            val v = profile.voiceAt(s)
            if (v[0].isNaN()) continue
            for (d in v.indices) acc[d] += v[d]
            n++
        }
        return if (n == 0) null else DoubleArray(acc.size) { acc[it] / n }
    }

    private fun mean(vs: List<DoubleArray>) = DoubleArray(vs[0].size) { d -> vs.sumOf { it[d] } / vs.size }

    private fun dist(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (d in a.indices) { val t = a[d] - b[d]; s += t * t }
        return sqrt(s)
    }

    private fun normalise(x: List<DoubleArray>): List<DoubleArray> {
        val dims = x[0].size
        val mean = DoubleArray(dims) { d -> x.sumOf { it[d] } / x.size }
        val sd = DoubleArray(dims) { d -> sqrt(x.sumOf { (it[d] - mean[d]).let { t -> t * t } } / x.size).coerceAtLeast(1e-6) }
        return x.map { v -> DoubleArray(dims) { d -> (v[d] - mean[d]) / sd[d] } }
    }

    /** Weighted k-means for k = 1..4; keeps adding a voice while it explains clearly more and isn't tiny. */
    private fun cluster(x: List<DoubleArray>, w: List<Double>): Pair<IntArray, Int> {
        var best = IntArray(x.size) to 1
        var bestCost = cost(x, w, best.first, 1)
        if (x.size < 6) return best
        val totalW = w.sum()
        for (k in 2..MAX_VOICES) {
            val assign = kmeans(x, w, k)
            val c = cost(x, w, assign, k)
            val shares = DoubleArray(k).also { s -> assign.forEachIndexed { i, a -> s[a] += w[i] } }
            // A new voice must explain clearly more, not be tiny, and sound clearly unlike the others.
            val cs = centres(x, w, assign, k)
            val closest = (0 until k).minOf { a -> (0 until k).filter { it != a }.minOf { b -> dist(cs[a], cs[b]) } }
            if (c > bestCost * 0.8 || shares.any { it < totalW * 0.04 } || closest < MIN_VOICE_GAP) break
            best = assign to k
            bestCost = c
        }
        return best
    }

    private fun centres(x: List<DoubleArray>, w: List<Double>, assign: IntArray, k: Int): List<DoubleArray> {
        val dims = x[0].size
        val c = List(k) { DoubleArray(dims) }
        val n = DoubleArray(k)
        x.forEachIndexed { i, v -> val a = assign[i]; n[a] += w[i]; for (d in 0 until dims) c[a][d] += v[d] * w[i] }
        for (a in 0 until k) if (n[a] > 0) for (d in 0 until dims) c[a][d] /= n[a]
        return c
    }

    private fun cost(x: List<DoubleArray>, w: List<Double>, assign: IntArray, k: Int): Double {
        val c = centres(x, w, assign, k)
        return x.indices.sumOf { i -> dist(x[i], c[assign[i]]).let { it * it } * w[i] }
    }

    private fun kmeans(x: List<DoubleArray>, w: List<Double>, k: Int): IntArray {
        // Deterministic farthest-point start: the heaviest stretch, then whatever is furthest from those chosen.
        val seeds = mutableListOf(x[w.indices.maxBy { w[it] }])
        while (seeds.size < k) seeds += x[x.indices.maxBy { i -> seeds.minOf { dist(x[i], it) } }]
        var c: List<DoubleArray> = seeds
        val assign = IntArray(x.size)
        repeat(25) {
            var changed = false
            for (i in x.indices) {
                val a = c.indices.minBy { dist(x[i], c[it]) }
                if (a != assign[i]) { assign[i] = a; changed = true }
            }
            c = centres(x, w, assign, k)
            if (!changed && it > 0) return assign
        }
        return assign
    }
}
