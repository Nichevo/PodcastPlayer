package app.podcastplayer.core

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.audio.SoundAnalyzer
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.audio.VoiceTurn
import app.podcastplayer.core.audio.Voices
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SoundProfileTest {
    private val rate = 16_000

    /** A buzzy "voice": a few harmonics of [f0], wobbling in loudness, at [gain]. */
    private fun voice(seconds: Int, f0: Double, harmonics: List<Double>, gain: Double, seed: Int): FloatArray {
        val rnd = Random(seed)
        return FloatArray(seconds * rate) { i ->
            val t = i.toDouble() / rate
            val wob = 1 + 0.3 * sin(2 * PI * 3 * t) // syllable-ish loudness wobble
            var v = 0.0
            harmonics.forEachIndexed { h, a -> v += a * sin(2 * PI * f0 * (h + 1) * t) }
            v *= wob
            (gain * (v + 0.02 * (rnd.nextDouble() - 0.5))).toFloat()
        }
    }

    private val hostA = { s: Int, seed: Int -> voice(s, 110.0, listOf(1.0, 0.8, 0.5, 0.2, 0.1), 0.08, seed) }
    private val guestB = { s: Int, seed: Int -> voice(s, 210.0, listOf(0.3, 1.0, 0.2, 0.6, 0.1, 0.3), 0.08, seed) }
    private val adVoice = { s: Int, seed: Int -> voice(s, 320.0, listOf(0.2, 0.3, 0.5, 1.0, 0.8, 0.6, 0.5), 0.2, seed) }

    private fun episode(): Pair<SoundProfile, AdSegment> {
        val parts = listOf(hostA(20, 1), guestB(20, 2), hostA(10, 3), adVoice(15, 4), guestB(15, 5), hostA(10, 6))
        val an = SoundAnalyzer()
        var at = 0L
        // Fed in odd-sized chunks, as a decoder would.
        for (p in parts) {
            var i = 0
            while (i < p.size) {
                val n = minOf(7_777, p.size - i)
                an.add(p.copyOfRange(i, i + n), at + i * 1000L / rate)
                i += n
            }
            at += p.size * 1000L / rate
        }
        return an.result() to AdSegment(50_000, 65_000, AdDetector.SOURCE_AI, 0.9f)
    }

    @Test fun measuresLoudnessAndTone() {
        val (p, _) = episode()
        assertEquals(90, p.seconds)
        assertTrue(p.coverage > 0.98f)
        // The ad is louder (gain 0.2 vs 0.08 is about +8 dB) and brighter.
        val show = p.loudDb[5]
        val ad = p.loudDb[55]
        assertTrue(ad - show in 5f..12f, "ad ${ad - show} dB")
        assertTrue(p.toneHz[55] > p.toneHz[5] * 1.3f)
    }

    @Test fun survivesSavingAndLoading() {
        val (p, _) = episode()
        val back = assertNotNull(SoundProfile.decode(p.encode()))
        assertEquals(p.seconds, back.seconds)
        assertTrue(abs(p.loudDb[30] - back.loudDb[30]) < 0.02f)
        assertTrue(abs(p.voiceAt(30)[3] - back.voiceAt(30)[3]) < 0.01f)
    }

    @Test fun tellsTheTwoVoicesApartAndExplainsTheAd() {
        val (p, ad) = episode()
        val s = Voices.summarise(p, listOf(ad))
        assertEquals(2, s.voices)
        fun voiceAt(ms: Long) = s.turns.first { ms >= it.startMs && ms < it.endMs }.voice
        val host = voiceAt(5_000)
        val guest = voiceAt(30_000)
        assertTrue(host != guest && host >= 0 && guest >= 0)
        assertEquals(host, voiceAt(45_000))
        assertEquals(guest, voiceAt(70_000))
        assertEquals(VoiceTurn.AD, voiceAt(57_000))
        // Host talks 40 s, guest 35 s: host is voice 0.
        assertEquals(0, host)

        val why = Voices.adReasons(p, listOf(ad), s).single().reasons
        assertTrue(why.first().startsWith("+"), why.toString())
        assertTrue("brighter" in why, why.toString())
        assertTrue("new voice" in why, why.toString())
        assertTrue("found by PC AI" in why)
    }
}
