package app.podcastplayer.core

import app.podcastplayer.core.discovery.AddInput
import app.podcastplayer.core.discovery.PodcastIndexAuth
import app.podcastplayer.core.discovery.SearchDecoders
import app.podcastplayer.core.discovery.ShareLinks
import app.podcastplayer.core.export.ExportPages
import app.podcastplayer.core.feed.ChaptersJson
import app.podcastplayer.core.playback.*
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.util.Rfc822Date
import kotlin.test.Test
import kotlin.test.assertEquals

class MiscTest {
    @Test fun speedSnapsAndClamps() {
        assertEquals(2.05f, Speed.normalize(2.04f))
        assertEquals(3.0f, Speed.normalize(9f))
        assertEquals(0.5f, Speed.normalize(0.1f))
        assertEquals("2.0x", Speed.label(2f))
        assertEquals("1.25x", Speed.label(1.25f))
        assertEquals("1.5x", Speed.label(1.5f))
        assertEquals(1800.0, Speed.secondsSaved(3600.0, 2f))
    }

    @Test fun durations() {
        assertEquals(3723.0, Durations.parseToSeconds("1:02:03"))
        assertEquals(65.0, Durations.parseToSeconds("01:05"))
        assertEquals(null, Durations.parseToSeconds("abc"))
        assertEquals("1:02:03", Durations.clock(3723))
        assertEquals("2:05", Durations.clock(125))
        assertEquals("1h 2m", Durations.short(3723))
    }

    @Test fun dates() {
        assertEquals(1749528000000L, Rfc822Date.parseMillis("10 Jun 2025 04:00 GMT"))
        assertEquals(1749528000000L, Rfc822Date.parseMillis("2025-06-10T04:00:00Z"))
        assertEquals(1749528000000L, Rfc822Date.parseMillis("2025-06-10T06:00:00+02:00"))
        assertEquals(1749528000000L, Rfc822Date.parseMillis("Tue, 10 Jun 25 04:00:00 +0000"))
        assertEquals(null, Rfc822Date.parseMillis("not a date"))
    }

    @Test fun shareLinks() {
        assertEquals(AddInput.ApplePodcastsId(123456789), ShareLinks.classify("https://podcasts.apple.com/us/podcast/some-show/id123456789?i=1000"))
        assertEquals(AddInput.FeedUrl("https://feeds.example.com/show"), ShareLinks.classify("feed://feeds.example.com/show"))
        assertEquals(AddInput.FeedUrl("https://example.com/rss"), ShareLinks.classify("Listen here: https://example.com/rss."))
        assertEquals(AddInput.SearchTerm("history podcast"), ShareLinks.classify("history podcast"))
    }

    @Test fun podcastIndexSignature() {
        val h = PodcastIndexAuth.headers("key", "secret", 1700000000, "PodcastPlayer/0.1")
        // sha1("keysecret1700000000")
        assertEquals("b9d0e0b5f5c1a1ed0a7a8c25ea5b04e2c66b5b52".length, h.getValue("Authorization").length)
        assertEquals("1700000000", h["X-Auth-Date"])
    }

    @Test fun chaptersJson() {
        val c = ChaptersJson.parse("""{"version":"1.2.0","chapters":[{"startTime":90,"title":"B"},{"startTime":0,"title":"A","img":"i.jpg","toc":false}]}""")
        assertEquals(listOf("A", "B"), c.map { it.title })
        assertEquals("i.jpg", c[0].imageUrl)
    }

    @Test fun searchDecoders() {
        val it = SearchDecoders.itunes("""{"resultCount":2,"results":[{"collectionName":"Show","artistName":"Me","feedUrl":"https://e.com/f","artworkUrl600":"a.jpg"},{"collectionName":"No feed"}]}""")
        assertEquals(1, it.size)
        val pi = SearchDecoders.podcastIndex("""{"status":"true","feeds":[{"title":"S","url":"https://e.com/x","artwork":"","image":"i.jpg","dead":0},{"title":"Dead","url":"https://d","dead":1}]}""")
        assertEquals(listOf("i.jpg"), pi.map { it.imageUrl })
        // The same feed listed twice: one row, because the lists are keyed by feed.
        assertEquals(1, SearchDecoders.itunes("""{"results":[{"collectionName":"Show","feedUrl":"https://e.com/f"},{"collectionName":"Show (again)","feedUrl":"https://e.com/f"}]}""").size)
        assertEquals(1, SearchDecoders.podcastIndex("""{"feeds":[{"title":"S","url":"https://e.com/x"},{"title":"S2","url":"https://e.com/x"}]}""").size)
    }

    @Test fun safeFileNames() {
        assertEquals("What now", ExportPages.safeName("What now?..."))
        // Cut before an emoji rather than through it, and never ending in a full stop or space.
        assertEquals("abc", ExportPages.safeName("abc\uD83C\uDF99 on air", max = 4))
        assertEquals("abc", ExportPages.safeName("abc. def", max = 5))
        assertEquals("Untitled", ExportPages.safeName(" ... "))
    }

    @Test fun sessionsSplitOnSpeedChange() {
        val ev = listOf(
            PlaybackEvent(1, PlaybackEventType.PLAY, 0, 0, speed = 1f),
            PlaybackEvent(1, PlaybackEventType.SPEED_CHANGE, 10_000, 10_000, speed = 2f),
            PlaybackEvent(1, PlaybackEventType.PAUSE, 20_000, 30_000, speed = 2f),
        )
        val s = SessionBuilder.build(ev)
        assertEquals(2, s.size)
        assertEquals(listOf(1f, 2f), s.map { it.speed })
        assertEquals(30_000L, s.last().endPositionMs)
    }
}
