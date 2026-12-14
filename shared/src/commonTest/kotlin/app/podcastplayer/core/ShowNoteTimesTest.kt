package app.podcastplayer.core

import app.podcastplayer.core.feed.ShowNoteTimes
import kotlin.test.Test
import kotlin.test.assertEquals

class ShowNoteTimesTest {
    private fun secs(text: String, duration: Long? = null) = ShowNoteTimes.find(text, duration).map { it.seconds }

    @Test fun findsChapterStyleTimes() {
        val notes = "Topics:\n(00:00) Intro\n[05:10] Soil\n1:02:03 - Wrap up"
        assertEquals(listOf(0L, 310L, 3723L), secs(notes))
        val t = ShowNoteTimes.find(notes)[1]
        assertEquals("05:10", notes.substring(t.start, t.end))
    }

    @Test fun skipsClockTimesAndNonsense() {
        assertEquals(emptyList(), secs("Doors at 10:30 am and 11:15pm, see you"))
        assertEquals(emptyList(), secs("Version 1.2:30 and 12:75 and 1:23:45:67"))
        assertEquals(listOf(70L), secs("1:10 talk\n2:00:00 beyond the end", duration = 3600))
    }

    @Test fun loneTimeNeedsToStartALine() {
        assertEquals(emptyList(), secs("We read John 3:16 together."))
        assertEquals(listOf(754L), secs("Intro\n12:34 the big question"))
    }
}
