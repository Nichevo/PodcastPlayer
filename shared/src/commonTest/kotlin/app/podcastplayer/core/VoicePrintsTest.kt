package app.podcastplayer.core

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.audio.VoiceFeatures
import app.podcastplayer.core.audio.VoicePrintMaker
import app.podcastplayer.core.audio.VoicePrints
import app.podcastplayer.core.audio.VoiceTurn
import app.podcastplayer.core.audio.Voices
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePrintsTest {
    private val rnd = Random(7)
    private val dims = 64

    private fun random() = FloatArray(dims) { (rnd.nextDouble() + rnd.nextDouble() + rnd.nextDouble() - 1.5).toFloat() }
    private fun unit(v: FloatArray): FloatArray { val l = sqrt(v.sumOf { (it * it).toDouble() }).toFloat(); return FloatArray(v.size) { v[it] / l } }

    /** Prints of one person: around [centre], about 0.6 alike, as real ones are. */
    private fun person(centre: FloatArray, n: Int) = List(n) { val r = unit(random()); unit(FloatArray(dims) { d -> centre[d] + 0.8f * r[d] }) }

    /** Nothing in the overall tone tells the voices apart, as with two similar voices. */
    private fun flat(seconds: Int) = SoundProfile(FloatArray(seconds) { -20f }, FloatArray(seconds) { 900f }, FloatArray(seconds * SoundProfile.VOICE_DIMS) { 1f })

    @Test fun tellsApartVoicesWithTheSameTone() {
        val a = unit(random())
        val b = unit(random())
        val ad = unit(random())
        val prints = VoicePrints(person(a, 20) + person(b, 40) + person(ad, 10) + person(a, 10) + listOf(null) + person(b, 5))
        val ads = listOf(AdSegment(120_000, 140_000, AdDetector.SOURCE_AI, 0.9f))
        assertEquals(1, Voices.summarise(flat(172), ads).voices)

        val s = Voices.summarise(flat(172), ads, prints = prints)
        assertEquals(2, s.voices)
        // Whoever talks most is voice 0, and the quiet moment goes to whoever spoke before it.
        assertEquals(listOf(1, 0, VoiceTurn.AD, 1, 0), s.turns.map { it.voice })
        assertEquals(listOf(90_000L, 62_000L).map { it }.sorted(), s.talkMs().sorted())
        assertEquals(20_000L, s.adMs)
    }

    @Test fun onePersonStaysOneVoice() {
        val prints = VoicePrints(person(unit(random()), 1_500))
        assertEquals(1, Voices.summarise(flat(3_000), emptyList(), prints = prints).voices)
    }

    @Test fun aPasserByIsNotAVoice() {
        val prints = VoicePrints(person(unit(random()), 100) + person(unit(random()), 2) + person(unit(random()), 100))
        assertEquals(2, Voices.summarise(flat(404), emptyList(), prints = prints).voices)
    }

    @Test fun survivesSavingAndLoading() {
        val p = VoicePrints(person(unit(random()), 3) + listOf(null))
        val back = assertNotNull(VoicePrints.decode(p.encode()))
        assertEquals(4, back.prints.size)
        assertNull(back.prints[3])
        val x = p.prints[1]!!
        val y = back.prints[1]!!
        assertTrue(x.indices.sumOf { (x[it] * y[it]).toDouble() } > 0.999)
        assertNull(VoicePrints.decode(p.encode().copyOf(50)))
        assertNull(VoicePrints.decode(ByteArray(0)))
    }

    @Test fun oneprintPerTwoSecondsWhateverTheChunks() {
        val rate = VoiceFeatures.RATE
        val seconds = 11
        // Two seconds of silence in the middle.
        val audio = FloatArray(seconds * rate) { i -> if (i / rate in 4..5) 0f else (0.1 * sin(2 * PI * 200 * i / rate)).toFloat() }
        var calls = 0
        val maker = VoicePrintMaker { f, frames ->
            calls++
            assertEquals(198, frames)
            assertEquals(frames * VoiceFeatures.BANDS, f.size)
            // Each band's average is taken out.
            assertTrue(abs((0 until frames).sumOf { f[it * VoiceFeatures.BANDS + 5].toDouble() } / frames) < 0.01)
            floatArrayOf(3f, 4f)
        }
        var i = 0
        while (i < audio.size) {
            val n = minOf(7_777, audio.size - i)
            maker.add(audio.copyOfRange(i, i + n), i * 1000L / rate)
            i += n
        }
        val r = maker.result().prints
        assertEquals(5, r.size) // the last second doesn't fill a window
        assertEquals(4, calls)
        assertNull(r[2])
        assertEquals(0.6f, r[0]!![0])
    }
}
