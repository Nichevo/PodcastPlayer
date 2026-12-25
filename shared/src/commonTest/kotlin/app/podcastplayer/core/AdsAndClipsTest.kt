package app.podcastplayer.core

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.ads.AdSkipState
import app.podcastplayer.core.clips.ByteArrayReader
import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.clips.Mp3Frames
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdsAndClipsTest {
    private fun line(startSec: Int, endSec: Int, text: String) = TranscriptSegment(startSec * 1000L, endSec * 1000L, text)

    // A made-up episode: talk, a mid-roll sponsor read, more talk.
    private val episode = listOf(
        line(0, 20, "Welcome back to the programme, today we are talking about tide pools."),
        line(20, 45, "There is a lot to cover about crabs and anemones."),
        line(45, 60, "Before we start, this episode is brought to you by Examplely."),
        line(60, 80, "Examplely makes planning trips easy, and listeners get twenty percent off."),
        line(80, 95, "Go to examplely dot com slash tides and use code TIDES at checkout."),
        line(95, 105, "Terms apply."),
        line(105, 130, "Okay, back to the show. So, anemones are animals, not plants."),
        line(130, 170, "They catch food with stinging cells along their tentacles."),
        line(170, 200, "Our guest has studied them for many years on rocky shores."),
    )

    @Test fun findsSponsorRead() {
        val ads = AdDetector.detect(episode)
        assertEquals(1, ads.size)
        val ad = ads[0]
        assertEquals(45_000L, ad.startMs)
        assertTrue(ad.endMs in 105_000L..130_000L, "ends at ${ad.endMs}")
        assertTrue(ad.confidence >= 0.5f)
    }

    /** [n] one-minute sponsor reads in a row, from [fromSec]. */
    private fun reads(fromSec: Int, n: Int) = (0 until n).flatMap { i ->
        val t = fromSec + i * 60
        listOf(
            line(t, t + 15, "This episode is brought to you by Examplely number $i."),
            line(t + 15, t + 30, "It makes planning trips easy, and you can get started right now."),
            line(t + 30, t + 45, "Go to examplely dot com slash tides and use code TIDES for a discount."),
            line(t + 45, t + 60, "Terms apply."),
        )
    }

    @Test fun aLongBreakOfManyAdsIsFound() {
        val before = listOf(line(0, 30, "Crabs live between the rocks."), line(30, 60, "They come out when the water rises."))
        val after = listOf(line(420, 450, "Okay, back to the show. Anemones are animals."), line(450, 480, "They have tentacles."))
        val ad = AdDetector.detect(before + reads(60, 6) + after).single()
        assertEquals(60_000L, ad.startMs)
        assertEquals(420_000L, ad.endMs)
        assertTrue(ad.confidence >= 0.5f)
        // Twenty minutes of it is an episode about shopping.
        assertTrue(AdDetector.detect(reads(0, 20)).isEmpty())
        // Now and then a sponsor phrase in a long stretch: offered, but not skipped by itself.
        val thin = (0 until 24).map { i -> line(i * 15, i * 15 + 15, if (i % 6 == 0) "They have a free trial." else "You can sign up and get started right now.") }
        assertEquals(AdDetector.UNSURE, AdDetector.detect(thin).single().confidence)
    }

    @Test fun normalTalkIsNotAnAd() {
        val talk = listOf(
            line(0, 30, "We went to the coast and checked out the rock pools."),
            line(30, 60, "You can read more about it on our website."),
            line(60, 90, "The tide was low so we could walk right out."),
        )
        assertTrue(AdDetector.detect(talk).isEmpty())
    }

    @Test fun chapterAds() {
        val chapters = listOf(Chapter(0.0, "Intro"), Chapter(300.0, "Sponsor: Examplely"), Chapter(360.0, "Main topic"))
        val ads = AdDetector.fromChapters(chapters, durationMs = 3_600_000)
        assertEquals(listOf(AdSegment(300_000, 360_000, AdDetector.SOURCE_CHAPTER, 0.9f)), ads)
        val merged = AdDetector.combine(ads, listOf(AdSegment(350_000, 370_000, AdDetector.SOURCE_TRANSCRIPT, 0.6f)))
        assertEquals(1, merged.size)
        assertEquals(370_000L, merged[0].endMs)
    }

    @Test fun skipStateOffersThenAutoSkipsAndRespectsUndo() {
        val ad = AdSegment(60_000, 120_000, AdDetector.SOURCE_TRANSCRIPT, 0.8f)
        val offer = AdSkipState(listOf(ad), autoSkip = false)
        assertIs<AdSkipState.Action.None>(offer.check(10_000))
        assertIs<AdSkipState.Action.Offer>(offer.check(61_000))

        val auto = AdSkipState(listOf(ad), autoSkip = true)
        assertIs<AdSkipState.Action.AutoSkip>(auto.check(61_000))
        // Seeking into the middle of an ad only offers the skip.
        assertIs<AdSkipState.Action.Offer>(auto.check(90_000))
        auto.undo(ad)
        assertIs<AdSkipState.Action.Offer>(auto.check(61_000))
        // Not confident enough to skip on its own.
        assertIs<AdSkipState.Action.Offer>(AdSkipState(listOf(ad.copy(confidence = 0.3f)), autoSkip = true).check(61_000))
    }

    @Test fun backToBackAdsAreSkippedInOneJump() {
        // Two sponsor reads 4 s apart, then a plug for another show right after, then the episode.
        val first = AdSegment(60_000, 120_000, AdDetector.SOURCE_AI, 0.9f)
        val second = AdSegment(124_000, 180_000, AdDetector.SOURCE_AI, 0.9f)
        val plug = AdSegment(180_000, 210_000, AdDetector.SOURCE_AI, 0.45f)
        val later = AdSegment(900_000, 960_000, AdDetector.SOURCE_AI, 0.9f)
        val state = AdSkipState(listOf(later, plug, second, first), autoSkip = true)

        val skip = assertIs<AdSkipState.Action.AutoSkip>(state.check(61_000))
        assertEquals(60_000L, skip.segment.startMs)
        assertEquals(210_000L, skip.segment.endMs)
        // A manual skip from inside the second ad also clears the rest of the break.
        assertEquals(210_000L, state.breakAt(150_000)?.endMs)
        // Ads far apart are separate breaks.
        assertEquals(960_000L, state.breakAt(901_000)?.endMs)
        assertNull(state.breakAt(300_000))

        // Undo puts every ad in the break back, and none of them auto-skip again.
        state.undo(skip.segment)
        assertIs<AdSkipState.Action.Offer>(state.check(61_000))
        assertIs<AdSkipState.Action.Offer>(state.check(125_000))
        assertIs<AdSkipState.Action.AutoSkip>(state.check(901_000))
    }

    @Test fun breakStopsAtAnAdTheListenerChoseToHear() {
        val first = AdSegment(60_000, 120_000, AdDetector.SOURCE_TRANSCRIPT, 0.9f)
        val second = AdSegment(125_000, 180_000, AdDetector.SOURCE_TRANSCRIPT, 0.9f)
        val state = AdSkipState(listOf(first, second), autoSkip = true)
        state.undo(second)
        assertEquals(120_000L, state.breakAt(61_000)?.endMs)
    }

    /** Builds a fake MPEG-1 Layer III stream: 128 kbps, 44.1 kHz, 1152 samples (~26.1 ms) per frame. */
    private fun fakeMp3(frames: Int, id3: Boolean): ByteArray {
        val frameSize = 144 * 128_000 / 44_100 // 417, no padding
        val out = ArrayList<Byte>()
        if (id3) {
            out += listOf('I', 'D', '3').map { it.code.toByte() }
            out += listOf(4, 0, 0, 0, 0, 0, 20).map { it.toByte() } // version, flags, size 20 (syncsafe)
            repeat(20) { out += 0 }
        }
        repeat(frames) { i ->
            out += 0xFF.toByte(); out += 0xFB.toByte(); out += 0x90.toByte(); out += 0x00
            repeat(frameSize - 4) { out += (i % 7).toByte() }
        }
        return out.toByteArray()
    }

    @Test fun mp3CutOnFrameBoundaries() {
        val header = assertNotNull(Mp3Frames.parseHeader(0xFF, 0xFB, 0x90))
        assertEquals(417, header.sizeBytes)
        assertEquals(1152, header.samples)

        val bytes = fakeMp3(frames = 400, id3 = true) // ~10.4 s
        val reader = ByteArrayReader(bytes)
        assertEquals(30L, Mp3Frames.id3Size(reader))
        assertEquals(10_448L, Mp3Frames.durationMs(reader))

        val range = assertNotNull(Mp3Frames.byteRange(reader, 2_000, 4_000))
        assertEquals(0L, (range.first - 30) % 417)
        assertEquals(0L, (range.last + 1 - 30) % 417)
        val startFrame = (range.first - 30) / 417
        val endFrame = (range.last + 1 - 30) / 417
        assertEquals(76L, startFrame) // 76 * 26.12 ms = 1.985 s, the frame containing 2.0 s
        assertEquals(154L, endFrame) // first frame starting at or after 4.0 s

        assertNull(Mp3Frames.byteRange(reader, 20_000, 25_000))
        assertNull(Mp3Frames.byteRange(ByteArrayReader(ByteArray(5000) { 1 }), 0, 1000))
    }

    /** An MP3 of silence (MPEG-1 Layer III, 44.1 kHz), each frame at its own bit rate, and the byte each begins at. */
    private fun mp3(kbps: List<Int>, padded: Boolean = true, note: String? = null): Pair<ByteArray, List<Int>> {
        val rates = listOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val starts = ArrayList<Int>()
        val out = ArrayList<Byte>()
        var owed = 0
        kbps.forEachIndexed { i, k ->
            owed += 144_000 * k % 44_100
            val pad = if (padded && owed >= 44_100) 1 else 0
            if (pad == 1) owed -= 44_100
            starts += out.size
            val frame = ByteArray(144_000 * k / 44_100 + pad)
            byteArrayOf(0xFF.toByte(), 0xFB.toByte(), (rates.indexOf(k) * 16 + pad * 2).toByte()).copyInto(frame)
            if (i == 0) note?.encodeToByteArray()?.copyInto(frame, 36)
            out.addAll(frame.asList())
        }
        return out.toByteArray() to starts
    }

    @Test fun aPieceOfAnMp3TellsWhereEveryMinuteBegins() {
        for (kbps in listOf(64, 128, 160, 320)) for (padded in listOf(true, false)) {
            val (bytes, starts) = mp3(List(5_000) { kbps }, padded)
            // Cut in the middle of a frame, as when a piece is asked for by its bytes.
            val piece = assertNotNull(Mp3Frames.piece(bytes.copyOfRange(300_001, 316_385)), "$kbps")
            assertEquals(starts.first { it >= 300_001 }, 300_001 + piece.start)
            for (ms in listOf(0L, 26, 27, 1_000, 61_234, 130_000)) {
                val frame = (ms * 44_100 / 1_152_000).toInt()
                assertEquals(starts[frame].toDouble(), assertNotNull(piece.bytesBefore(ms)).toDouble(), 1.0, "$kbps kbps, $ms ms")
            }
        }
    }

    @Test fun placesInAnMp3AreOnlyWorkedOutAtAConstantBitRate() {
        val varied = mp3(List(300) { if (it % 9 == 4) 96 else 128 }).first
        assertNull(assertNotNull(Mp3Frames.piece(varied.copyOf(16_384))).frameBytes)
        // The rate changes on the way, as where an ad was joined on.
        val joined = mp3(List(20) { 128 } + List(60) { 96 }).first
        assertNull(assertNotNull(Mp3Frames.piece(joined.copyOf(16_384))).frameBytes)

        // The first frame can hold a note instead of sound, which also tells whether the rate is constant.
        val (constant, starts) = mp3(List(300) { 128 }, note = "Info")
        val piece = assertNotNull(Mp3Frames.piece(constant.copyOf(16_384)))
        assertEquals(starts[1], piece.start)
        assertEquals(417.96, assertNotNull(piece.frameBytes), 0.01)
        assertNull(assertNotNull(Mp3Frames.piece(mp3(List(300) { 128 }, note = "Xing").first.copyOf(16_384))).frameBytes)
    }

    @Test fun otherFilesAreNotTakenForAnMp3() {
        assertNull(Mp3Frames.piece(ByteArray(16_384)))
        assertNull(Mp3Frames.piece(ByteArray(16_384) { 0xFF.toByte() }))
        assertNull(Mp3Frames.piece("<!DOCTYPE html><html><body>Sign in to the Wi-Fi".encodeToByteArray()))
        // Bytes that look like a frame header here and there, in something else.
        val noise = kotlin.random.Random(7).nextBytes(16_384)
        for (i in 0 until 16_000 step 700) byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte()).copyInto(noise, i)
        assertNull(Mp3Frames.piece(noise))
        // Too short to be sure.
        assertNull(Mp3Frames.piece(mp3(List(4) { 128 }).first))
    }

    @Test fun clipExport() {
        val c = ClipRecord(
            id = 7, podcastTitle = "Tide Talk", episodeTitle = "Anemones: a/b test?", episodeGuid = "g1",
            feedUrl = "https://example.com/feed.xml", startMs = 125_000, endMs = 140_000,
            text = "They catch food with stinging cells.", createdAtMillis = 0, audioFile = "a.mp3",
        )
        val md = ClipExport.markdown(listOf(c)) { "1 Jan" }
        assertTrue("## Tide Talk" in md)
        assertTrue("**2:05–2:20**" in md)
        assertTrue("> They catch food" in md)
        assertEquals(listOf(c), ClipExport.parseJson(ClipExport.json(listOf(c))))
        assertEquals("Tide Talk - Anemones ab test - 2m05s (7).mp3", ClipExport.fileName(c, "mp3"))
        assertTrue(ClipExport.shareText(c).startsWith("“They catch food"))
    }
}
