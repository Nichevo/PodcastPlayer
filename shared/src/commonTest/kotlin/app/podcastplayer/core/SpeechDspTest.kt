package app.podcastplayer.core

import app.podcastplayer.core.audio.SpeechDsp
import app.podcastplayer.core.audio.SpeechEffects
import app.podcastplayer.core.audio.VolumeBoost
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeechDspTest {
    private fun tone(freq: Double, amp: Double, frames: Int, rate: Int = 44100) =
        FloatArray(frames * 2) { i -> (amp * sin(2 * PI * freq * (i / 2) / rate)).toFloat() }

    private fun rms(s: FloatArray, from: Int = 0) = sqrt(s.drop(from).sumOf { (it * it).toDouble() } / (s.size - from))

    @Test fun offLeavesSamplesAlone() {
        val dsp = SpeechDsp(44100, 2)
        val s = tone(440.0, 0.5, 1000)
        val copy = s.copyOf()
        dsp.process(s)
        assertTrue(s.contentEquals(copy))
    }

    @Test fun monoAveragesChannels() {
        val dsp = SpeechDsp(44100, 2)
        dsp.effects = SpeechEffects(mono = true)
        val s = floatArrayOf(0.8f, 0.0f, -0.2f, 0.4f)
        dsp.process(s)
        assertEquals(0.4f, s[0], 1e-6f); assertEquals(0.4f, s[1], 1e-6f)
        assertEquals(0.1f, s[2], 1e-6f); assertEquals(0.1f, s[3], 1e-6f)
    }

    @Test fun boostIsLouderButNeverClips() {
        val dsp = SpeechDsp(44100, 2)
        dsp.effects = SpeechEffects(boost = VolumeBoost.HIGH)
        val quiet = tone(300.0, 0.1, 4000)
        val before = rms(quiet)
        dsp.process(quiet)
        assertTrue(rms(quiet) > before * 2.2, "quiet speech should get about 9 dB louder")

        val loud = tone(300.0, 0.95, 4000)
        dsp.process(loud)
        assertTrue(loud.all { abs(it) <= 1f })
    }

    @Test fun clarityCutsRumbleKeepsSpeech() {
        val rumble = tone(40.0, 0.5, 44100)
        val voice = tone(2500.0, 0.3, 44100)
        val d1 = SpeechDsp(44100, 2).apply { effects = SpeechEffects(voiceClarity = true) }
        val d2 = SpeechDsp(44100, 2).apply { effects = SpeechEffects(voiceClarity = true) }
        val r0 = rms(rumble); val v0 = rms(voice)
        d1.process(rumble); d2.process(voice)
        // Skip the filters' first few ms while they settle.
        assertTrue(rms(rumble, 4000) < r0 * 0.25, "40 Hz rumble should drop a lot")
        assertTrue(rms(voice, 4000) > v0 * 1.1, "2.5 kHz should come out louder")
    }

    @Test fun softLimitIsMonotonicAndBounded() {
        var last = -2.0
        for (i in -300..300) {
            val y = SpeechDsp.softLimit(i / 100.0)
            assertTrue(y >= last - 1e-12 && abs(y) < 1.0)
            last = y
        }
        assertEquals(0.3, SpeechDsp.softLimit(0.3), 1e-12)
    }
}
