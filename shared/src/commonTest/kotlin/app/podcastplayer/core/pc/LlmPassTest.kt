package app.podcastplayer.core.pc

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.insights.ChapterChunk
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LlmPassTest {
    private fun lines(n: Int, chars: Int = 100) = List(n) { i ->
        TranscriptSegment(i * 10_000L, i * 10_000L + 9_000, "line $i " + "x".repeat(chars))
    }

    @Test
    fun windowsCoverEverythingWithOverlap() {
        val all = lines(500)
        val w = LlmPass.adWindows(all, maxChars = 5_000, overlap = 5)
        assertTrue(w.size > 1)
        assertEquals(0, w.first().first)
        assertEquals(all.size, w.last().first + w.last().lines.size)
        for (i in 1 until w.size) {
            val prevEnd = w[i - 1].first + w[i - 1].lines.size
            assertEquals(prevEnd - 5, w[i].first)
        }
        assertEquals(1, LlmPass.adWindows(lines(3)).size)
        assertTrue(LlmPass.adWindows(emptyList()).isEmpty())
    }

    @Test
    fun adAskNumbersLinesGlobally() {
        val all = lines(50)
        val w = LlmPass.Window(20, all.subList(20, 30))
        val ask = LlmPass.adAsk(w, "Show", "Ep")
        assertTrue("[20] (3:20) line 20" in ask.user)
        assertTrue("[29]" in ask.user)
        assertFalse("[30]" in ask.user)
        assertTrue("ads" in ask.schema.toString())
    }

    @Test
    fun parsesAdsInsideWindowOnly() {
        val all = lines(50)
        val w = LlmPass.Window(10, all.subList(10, 20))
        val answer = """<think>hmm</think>```json
            {"ads":[{"first":12,"last":14,"kind":"sponsor"},{"first":"16","last":15,"kind":"SELF"},{"first":40,"last":45,"kind":"promo"},{"first":18,"last":25,"kind":"weird"}]}
            ```"""
        val ads = LlmPass.parseAds(answer, w, all)
        assertEquals(3, ads.size)
        assertEquals(PcAd(120_000, 149_000, LlmPass.KIND_SPONSOR, 0.9f), ads[0])
        assertEquals(150_000, ads[1].startMs)
        assertEquals(LlmPass.KIND_SELF, ads[1].kind)
        // Clamped to the window's last line.
        assertEquals(199_000, ads[2].endMs)
        assertEquals(LlmPass.KIND_SPONSOR, ads[2].kind)
        assertTrue(LlmPass.parseAds("no json here", w, all).isEmpty())
        assertTrue(LlmPass.parseAds("""{"ads": []}""", w, all).isEmpty())
    }

    @Test
    fun mergeJoinsOverlapsDropsShortAndBoostsAgreement() {
        val found = listOf(
            PcAd(100_000, 160_000, LlmPass.KIND_SPONSOR, 0.9f),
            PcAd(150_000, 200_000, LlmPass.KIND_SPONSOR, 0.9f), // same ad from the next window
            PcAd(500_000, 505_000, LlmPass.KIND_SPONSOR, 0.9f), // a passing mention
            PcAd(900_000, 960_000, LlmPass.KIND_SELF, 0.45f),
        )
        val rules = listOf(AdSegment(110_000, 140_000, AdDetector.SOURCE_TRANSCRIPT, 0.6f))
        val out = LlmPass.mergeAds(found, rules)
        assertEquals(2, out.size)
        assertEquals(100_000, out[0].startMs)
        assertEquals(200_000, out[0].endMs)
        assertEquals(0.95f, out[0].confidence, 0.001f)
        assertEquals(0.45f, out[1].confidence, 0.001f)
        val seg = LlmPass.toAdSegments(out)
        assertEquals(AdDetector.SOURCE_AI, seg[0].source)
    }

    @Test
    fun anAdAsLongAsHalfTheEpisodeIsNotSkippedByItself() {
        // A wrong last line number, with a real ad inside it that the rules agree on.
        val found = listOf(PcAd(60_000, 1_800_000, LlmPass.KIND_SPONSOR, 0.9f))
        val rules = listOf(AdSegment(60_000, 120_000, AdDetector.SOURCE_TRANSCRIPT, 0.9f))
        assertEquals(AdDetector.UNSURE, LlmPass.mergeAds(found, rules).single().confidence)
    }

    @Test
    fun chaptersAndSummary() {
        val parsed = LlmPass.parseChapter("""{"title": "\"The Fed's next move.\"", "summary": "Rates talk."}""")
        assertNotNull(parsed)
        assertEquals("The Fed's next move", parsed.title)
        assertNull(LlmPass.parseChapter("""{"title": "  ", "summary": "x"}"""))

        val chunks = listOf(
            ChapterChunk(0, 60_000, "a", false),
            ChapterChunk(60_000, 120_000, "b", true),
            ChapterChunk(120_000, 180_000, "c", false),
        )
        val ch = LlmPass.chapters(chunks, listOf(parsed, null, null))
        assertEquals("The Fed's next move", ch[0].title)
        assertTrue(ch[1].ad)
        assertEquals("Part 3", ch[2].title)

        val summary = LlmPass.parseSummary("""{"points": ["- First idea.", "Second idea", ""]}""")
        assertEquals("• First idea.\n• Second idea", summary)
        assertNull(LlmPass.parseSummary("""{"points": []}"""))
    }

    @Test
    fun picksAModel() {
        val installed = listOf("nomic-embed-text:latest", "llama3.1:8b", "qwen3:14b", "llava:13b")
        assertEquals("qwen3:14b", LlmPass.pickModel(installed, null))
        assertEquals("llama3.1:8b", LlmPass.pickModel(installed, "llama3.1:8b"))
        assertEquals("qwen3:14b", LlmPass.pickModel(installed, "gone:1b"))
        assertEquals("custom:7b", LlmPass.pickModel(listOf("bge-m3", "custom:7b"), null))
        assertNull(LlmPass.pickModel(listOf("nomic-embed-text"), null))
        // A typical big collection: skip coders, reasoners and models too big for the card.
        val many = listOf("bonsai-2:27b", "deepseek-r1:14b", "gemma4:26b", "gpt-oss:20b", "qwen3-coder:30b", "qwen3.8:27b", "qwen4:35b-a3b")
        val sizes = mapOf("qwen4:35b-a3b" to 37_000_000_000L, "qwen3.8:27b" to 17_700_000_000L)
        assertEquals("qwen3.8:27b", LlmPass.pickModel(many, null, sizes))
        assertEquals("gemma4:26b", LlmPass.pickModel(many - "qwen3.8:27b", null, sizes))
        assertEquals("qwen3-coder:30b", LlmPass.pickModel(many, "qwen3-coder:30b", sizes))
        assertEquals("deepseek-r1:14b", LlmPass.pickModel(listOf("deepseek-r1:14b"), null))
    }

    @Test
    fun aiAdsMark() {
        val d = PcAiAds.detail("large-v3-turbo", "qwen3:14b")
        assertTrue(PcAiAds.checked(d))
        assertFalse(PcAiAds.checked(PcAiAds.detail("large-v3-turbo", null)))
        assertFalse(PcAiAds.checked(null))
    }

    @Test
    fun resultRoundTripsWithInsights() {
        val r = PcResult(
            key = "0123456789abcdef", feedUrl = "https://example.com/feed", guid = "g", audioBytes = 10, model = "m",
            createdAt = 1, segments = listOf(PcSegment(0, 1000, "hi")), llmModel = "qwen3:14b",
            ads = listOf(PcAd(0, 30_000, LlmPass.KIND_SPONSOR, 0.9f)), summary = "• a",
        )
        val back = PcResult.parse(r.toJson())
        assertEquals(r, back)
        // An older result without the new fields still reads.
        val old = PcResult.parse("""{"key":"k","feedUrl":"f","guid":"g","audioBytes":1,"model":"m","createdAt":1,"segments":[]}""")
        assertNotNull(old)
        assertNull(old.ads)
    }
}
