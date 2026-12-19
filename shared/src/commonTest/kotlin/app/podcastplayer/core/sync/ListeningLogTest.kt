package app.podcastplayer.core.sync

import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.stats.EpisodeInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningLogTest {
    @Test
    fun roundTripsEventsAndEpisodes() {
        val info = EpisodeInfo(7, 2, "Show", "Ep", 60_000, 5, played = true, guid = "g", feedUrl = "f")
        val log = ListeningLog(
            writtenAt = 9,
            episodes = listOf(LogEpisode.of(info)),
            events = listOf(
                PlaybackEvent(7, PlaybackEventType.PLAY, 1000, 0, speed = 2f),
                PlaybackEvent(7, PlaybackEventType.SEEK, 2000, 10, toPositionMs = 500, device = "PC"),
            ),
        )
        val back = ListeningLog.parse(log.toJson())!!
        assertEquals(log, back)
        assertEquals(info, back.infos()[7])
        // Defaults stay out of the file.
        assertEquals(false, "toPositionMs\":null" in log.toJson())
    }

    @Test
    fun rejectsOtherFiles() {
        assertNull(ListeningLog.parse("""{"format":"something-else","writtenAt":1,"episodes":[],"events":[]}"""))
        assertNull(ListeningLog.parse("not json"))
    }
}
