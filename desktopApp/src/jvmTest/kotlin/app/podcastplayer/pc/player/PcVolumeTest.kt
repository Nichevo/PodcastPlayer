package app.podcastplayer.pc.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PcVolumeTest {
    @AfterTest fun back() { PcVolume.set(1f); PcVolume.save() }

    private fun sound(vararg s: Int) = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> s.forEach { b.putShort(it.toShort()) } }.array()
    private fun numbers(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { s -> List(s.remaining()) { s.get(it).toInt() } }

    @Test fun fullVolumeLeavesTheSoundAlone() {
        val b = sound(1, -2, 32767, -32768)
        PcVolume.apply(b, 0, b.size, 1f, 1f)
        assertEquals(listOf(1, -2, 32767, -32768), numbers(b))
    }

    @Test fun itSlidesToTheNewVolumeAndOnlyInItsPart() {
        val b = sound(1000, 1000, 1000, -1000, 1000, -1000, 7, 7)
        PcVolume.apply(b, 4, 8, 1f, 0f)
        assertEquals(listOf(1000, 1000, 500, -500, 0, 0, 7, 7), numbers(b))
    }

    @Test fun silenceComesBackAsItWas() {
        PcVolume.set(0.6f); PcVolume.mute()
        assertEquals(0f, PcVolume.level.value.gain)
        PcVolume.save()
        assertTrue(Prefs.value.muted); assertEquals(0.6f, Prefs.value.volume)
        PcVolume.mute()
        assertEquals(0.36f, PcVolume.level.value.gain, 0.001f)
        // A step while it's silent starts from nothing.
        PcVolume.mute(); PcVolume.step(up = true)
        assertEquals(0.05f, PcVolume.level.value.heard)
        PcVolume.set(0f); PcVolume.step(up = false)
        assertEquals(0f, PcVolume.level.value.heard)
    }
}
