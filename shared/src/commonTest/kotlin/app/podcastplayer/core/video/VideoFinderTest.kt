package app.podcastplayer.core.video

import app.podcastplayer.core.feed.ParsedEpisode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class VideoFinderTest {
    private fun ep(title: String, at: Long = 1_000_000_000_000, notes: String? = null, url: String = "https://x/a.mp3", mime: String? = "audio/mpeg") =
        ParsedEpisode(guid = "g", title = title, audioUrl = url, mimeType = mime, publishedAtMillis = at, showNotesHtml = notes)

    @Test
    fun findsYoutubeIdsInNotes() {
        val notes = """Watch: <a href="https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10">video</a> and https://youtu.be/dQw4w9WgXcQ"""
        assertEquals(listOf("dQw4w9WgXcQ"), VideoFinder.youtubeIds(notes))
        assertEquals("dQw4w9WgXcQ", VideoFinder.fromNotes(ep("A", notes = notes))?.youtubeId)
        // Two different videos: likely clips mentioned, not the episode.
        assertNull(VideoFinder.fromNotes(ep("A", notes = "youtu.be/dQw4w9WgXcQ youtu.be/aaaaaaaaaaa")))
    }

    @Test
    fun videoEnclosure() {
        assertEquals("feed", VideoFinder.fromFeed(ep("A", url = "https://x/v.mp4", mime = "video/mp4"))?.foundBy)
        assertNull(VideoFinder.fromFeed(ep("A")))
    }

    @Test
    fun channelFeedMatchesByTitleAndDate() {
        val xml = """<?xml version="1.0"?><feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns="http://www.w3.org/2005/Atom">
            <entry><yt:videoId>AAAAAAAAAAA</yt:videoId><title>Something else entirely</title><published>2001-09-09T01:00:00+00:00</published></entry>
            <entry><yt:videoId>BBBBBBBBBBB</yt:videoId><title>Lutnick Testifies, Market Rallies | All-In</title><published>2001-09-09T03:00:00+00:00</published></entry>
            <entry><yt:videoId>CCCCCCCCCCC</yt:videoId><title>Lutnick Testifies, Market Rallies</title><published>2001-10-20T03:00:00+00:00</published></entry>
            </feed>"""
        val vids = VideoFinder.parseChannelFeed(xml)
        assertEquals(3, vids.size)
        val m = VideoFinder.match(ep("Lutnick Testifies, Market Rallies, RSI Potential", at = 1_000_000_000_000), vids)
        assertEquals("BBBBBBBBBBB", m?.id)
    }

    @Test
    fun channelIdsAndHandles() {
        assertEquals(listOf("UCabcdefghijklmnopqrstuv"), VideoFinder.channelIds("see https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv/videos"))
        assertEquals(listOf("@allin"), VideoFinder.handles("https://youtube.com/@allin"))
        assertEquals("UCabcdefghijklmnopqrstuv", VideoFinder.channelIdFromPage("""..."externalId":"UCabcdefghijklmnopqrstuv",..."""))
    }

    @Test
    fun searchMatchUsesTitleAndLength() {
        val r = listOf(
            SearchResult("AAAAAAAAAAA", "Lutnick Testifies, Market Rallies | All-In Podcast", 4_000_000),
            SearchResult("BBBBBBBBBBB", "Lutnick Testifies, Market Rallies (short clip)", 300_000),
            SearchResult("CCCCCCCCCCC", "Something else", 4_000_000),
        )
        assertEquals("AAAAAAAAAAA", VideoFinder.matchSearch("Lutnick Testifies, Market Rallies, RSI Potential", 4_680_000, r)?.id)
        assertNull(VideoFinder.matchSearch("Totally different episode", 4_000_000, r))
    }

    @Test
    fun sameShowMatchesChannelNames() {
        assertTrue(VideoFinder.sameShow("The Diary Of A CEO with Steven Bartlett", "The Diary Of A CEO"))
        assertTrue(VideoFinder.sameShow("Hard Fork", "Hard Fork Podcast"))
        assertFalse(VideoFinder.sameShow("Hard Fork", "Fork Knife Reviews"))
        assertFalse(VideoFinder.sameShow("The Daily", "Daily Mail"))
    }
}
