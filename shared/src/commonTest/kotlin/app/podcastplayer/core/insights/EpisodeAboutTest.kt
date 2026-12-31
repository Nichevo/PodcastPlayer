package app.podcastplayer.core.insights

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeAboutTest {
    @Test fun aSummaryComesFirst() =
        assertEquals("Why tides are late. How to read a tide table", EpisodeAbout.of("• Why tides are late\n- How to read a tide table", "<p>Something else entirely, and longer.</p>"))

    @Test fun showNotesWithoutTheSponsorsAndLinks() = assertEquals(
        "Two sailors on crossing the strait at night. They also talk about lamps.",
        EpisodeAbout.of(null, """<p>This episode is sponsored by Lamps Inc.</p><p>Two sailors on <a href="https://a.example/x">crossing the strait</a> at night.</p><p>They also talk about lamps.</p><p>Follow us on https://b.example</p><p>Later words</p>"""),
    )

    @Test fun nothingToSay() {
        assertNull(EpisodeAbout.of(null, null))
        assertNull(EpisodeAbout.of("", "<p>https://a.example/abc</p><p>Subscribe!</p>"))
    }

    @Test fun longOnesEndAtAWord() {
        val a = EpisodeAbout.of(null, "word ".repeat(200))!!
        assertTrue(a.length <= EpisodeAbout.MAX + 1 && a.endsWith("word…"), a)
    }
}
