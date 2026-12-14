package app.podcastplayer.core

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.DeviceVolumes
import app.podcastplayer.core.playback.OutputDevice
import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType as T
import app.podcastplayer.core.playback.SessionBuilder
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.stats.ListeningStats
import app.podcastplayer.core.stats.StatsCsv
import app.podcastplayer.core.stats.StatsText
import app.podcastplayer.core.util.ZoneOffsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutputDeviceTest {
    private val min = 60_000L
    private val earbuds = OutputDevice(AudioOutput.BLUETOOTH, "bt:00:11:22:33:44:55", "Test Earbuds")
    private val carKit = OutputDevice(AudioOutput.BLUETOOTH, "bt:66:77:88:99:AA:BB", "Test Car Kit")

    @Test fun remembersVolumePerDevice() {
        var v = DeviceVolumes()
        v = v.remember(earbuds, 6, 0, 15, now = 1)
        v = v.remember(carKit, 12, 0, 15, now = 2)
        v = v.remember(OutputDevice.PHONE_SPEAKER, 3, 0, 15, now = 3)
        assertEquals(6, v.stepFor(earbuds, 0, 15))
        assertEquals(12, v.stepFor(carKit, 0, 15))
        assertEquals(3, v.stepFor(OutputDevice.PHONE_SPEAKER, 0, 15))
        // Most recently used first.
        assertEquals(listOf("speaker", carKit.key, earbuds.key), v.entries.map { it.key })
        // Updating moves it to the front and keeps one entry per device.
        v = v.remember(earbuds, 9, 0, 15, now = 4)
        assertEquals(3, v.entries.size)
        assertEquals(earbuds.key, v.entries.first().key)
        assertEquals(9, v.stepFor(earbuds, 0, 15))
    }

    @Test fun survivesAChangeInVolumeSteps() {
        val v = DeviceVolumes().remember(earbuds, 10, 0, 15, now = 1)
        // Same loudness on a stream with 30 steps.
        assertEquals(20, v.stepFor(earbuds, 0, 30))
        assertEquals(0, DeviceVolumes.toStep(0f, 0, 15))
        assertEquals(15, DeviceVolumes.toStep(1f, 0, 15))
        assertEquals(1, DeviceVolumes.toStep(0f, 1, 15))
    }

    @Test fun forgetAndRoundTrip() {
        val v = DeviceVolumes().remember(earbuds, 5, 0, 15, now = 1).remember(carKit, 7, 0, 15, now = 2)
        val back = DeviceVolumes.decode(v.encode())
        assertEquals(v, back)
        val forgotten = back.forget(earbuds.key)
        assertNull(forgotten.stepFor(earbuds, 0, 15))
        assertEquals(7, forgotten.stepFor(carKit, 0, 15))
        assertEquals(DeviceVolumes(), DeviceVolumes.decode("not json"))
        assertEquals(DeviceVolumes(), DeviceVolumes.decode(null))
    }

    @Test fun unchangedVolumeReturnsSameEntries() {
        val v = DeviceVolumes().remember(earbuds, 5, 0, 15, now = 1)
        assertTrue(v.remember(earbuds, 5, 0, 15, now = 99) === v)
    }

    private fun ev(type: T, t: Long, pos: Long, out: AudioOutput, device: String?) =
        PlaybackEvent(1, type, t, pos, null, 1f, out, device)

    @Test fun outputChangeSplitsSessions() {
        val events = listOf(
            ev(T.PLAY, 0, 0, AudioOutput.PHONE_SPEAKER, "Phone speaker"),
            ev(T.OUTPUT_CHANGED, 10 * min, 10 * min, AudioOutput.BLUETOOTH, "Test Earbuds"),
            ev(T.PAUSE, 30 * min, 30 * min, AudioOutput.BLUETOOTH, "Test Earbuds"),
        )
        val sessions = SessionBuilder.build(events)
        assertEquals(2, sessions.size)
        assertEquals("Phone speaker", sessions[0].device)
        assertEquals(10 * min, sessions[0].wallClockMs)
        assertEquals("Test Earbuds", sessions[1].device)
        assertEquals(AudioOutput.BLUETOOTH, sessions[1].output)
        assertEquals(20 * min, sessions[1].wallClockMs)
    }

    @Test fun statsByDevice() {
        val events = listOf(
            ev(T.PLAY, 0, 0, AudioOutput.BLUETOOTH, "Test Earbuds"),
            ev(T.PAUSE, 20 * min, 20 * min, AudioOutput.BLUETOOTH, "Test Earbuds"),
            ev(T.PLAY, 60 * min, 20 * min, AudioOutput.CAR, "Test Car Kit"),
            ev(T.PAUSE, 100 * min, 60 * min, AudioOutput.CAR, "Test Car Kit"),
            // Logged before device names were recorded.
            ev(T.PLAY, 120 * min, 60 * min, AudioOutput.BLUETOOTH, null),
            ev(T.PAUSE, 125 * min, 65 * min, AudioOutput.BLUETOOTH, null),
        )
        val infos = mapOf(1L to EpisodeInfo(1, 1, "Example Show", "Episode", durationMs = 120 * min))
        val st = ListeningStats(events, infos, ZoneOffsets { 0 }, nowMillis = 200 * min)
        val r = st.report()
        assertEquals(listOf("Test Car Kit", "Test Earbuds", null), r.byDevice.map { it.device })
        assertEquals(40 * min, r.byDevice[0].listenedMs)
        assertEquals(1, r.byDevice[1].sessions)
        assertEquals("Test Car Kit (car)", StatsText.device(r.byDevice[0]))
        assertEquals("Test Earbuds", StatsText.device(r.byDevice[1]))
        assertEquals("Bluetooth (device not recorded)", StatsText.device(r.byDevice[2]))
        val csv = StatsCsv.sessions(st)
        assertTrue(csv.lines()[0].contains(",output,device,"), csv)
        assertTrue(csv.contains(",car,Test Car Kit,"), csv)
    }
}
