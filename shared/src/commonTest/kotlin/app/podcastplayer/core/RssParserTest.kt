package app.podcastplayer.core

import app.podcastplayer.core.feed.RssParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RssParserTest {
    // Made-up feed for tests; not a real podcast.
    private val feed = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
             xmlns:content="http://purl.org/rss/1.0/modules/content/"
             xmlns:pc="https://podcastindex.org/namespace/1.0"
             xmlns:psc="http://podlove.org/simple-chapters">
          <channel>
            <title>The Example Hour</title>
            <link>https://example.com/show</link>
            <language>en</language>
            <itunes:author>Example Media</itunes:author>
            <itunes:image href="https://example.com/art.jpg"/>
            <itunes:category text="Technology"><itunes:category text="Software"/></itunes:category>
            <description><![CDATA[A <b>made-up</b> show.]]></description>
            <pc:guid>11111111-2222-3333-4444-555555555555</pc:guid>
            <item>
              <title>Episode 2: Tom &amp; Jerry&#8217;s &quot;Day&quot;</title>
              <guid isPermaLink="false">ep-2</guid>
              <pubDate>Tue, 10 Jun 2025 04:00:00 +0000</pubDate>
              <enclosure url="https://cdn.example.com/ep2.mp3" length="12345678" type="audio/mpeg"/>
              <itunes:duration>1:02:03</itunes:duration>
              <itunes:season>1</itunes:season>
              <itunes:episode>2</itunes:episode>
              <itunes:explicit>no</itunes:explicit>
              <content:encoded><![CDATA[<p>Notes with <a href="https://example.com">a link</a></p>]]></content:encoded>
              <description>Short notes</description>
              <pc:transcript url="https://example.com/ep2.vtt" type="text/vtt"/>
              <pc:chapters url="https://example.com/ep2.json" type="application/json+chapters"/>
              <pc:person role="host" img="https://example.com/a.jpg">Alex Example</pc:person>
              <psc:chapters version="1.2">
                <psc:chapter start="00:00:00" title="Intro"/>
                <psc:chapter start="00:05:30.5" title="Main"/>
              </psc:chapters>
            </item>
            <item>
              <title>Episode 1</title>
              <pubDate>Mon, 02 Jun 2025 09:30:00 EST</pubDate>
              <enclosure url="https://cdn.example.com/ep1.mp3" type="audio/mpeg" length="0"/>
              <itunes:duration>3600</itunes:duration>
            </item>
            <item><title>No audio, skipped</title></item>
          </channel>
        </rss>
    """.trimIndent()

    @Test
    fun parsesChannel() {
        val p = RssParser.parse("https://example.com/feed.xml", feed)
        assertEquals("The Example Hour", p.title)
        assertEquals("Example Media", p.author)
        assertEquals("https://example.com/art.jpg", p.imageUrl)
        assertEquals(listOf("Technology", "Software"), p.categories)
        assertEquals("A <b>made-up</b> show.", p.description)
        assertEquals("11111111-2222-3333-4444-555555555555", p.podcastGuid)
        assertEquals(2, p.episodes.size)
    }

    @Test
    fun parsesEpisodeDetails() {
        val e = RssParser.parse("u", feed).episodes[0]
        assertEquals("Episode 2: Tom & Jerry’s \"Day\"", e.title)
        assertEquals("ep-2", e.guid)
        assertEquals("https://cdn.example.com/ep2.mp3", e.audioUrl)
        assertEquals(12345678L, e.sizeBytes)
        assertEquals(3723L, e.durationSeconds)
        assertEquals(1749528000000L, e.publishedAtMillis)
        assertEquals(1, e.season)
        assertEquals(2, e.episodeNumber)
        assertTrue(e.showNotesHtml!!.contains("<a href"))
        assertEquals("text/vtt", e.transcripts.single().type)
        assertEquals("https://example.com/ep2.json", e.chaptersUrl)
        assertEquals("Alex Example", e.persons.single().name)
        assertEquals(listOf(0.0, 330.5), e.inlineChapters.map { it.startSeconds })
    }

    @Test
    fun fallsBackToEnclosureForGuid() {
        val e = RssParser.parse("u", feed).episodes[1]
        assertEquals("https://cdn.example.com/ep1.mp3", e.guid)
        assertNull(e.sizeBytes)
        assertEquals(3600L, e.durationSeconds)
        assertEquals(1748874600000L, e.publishedAtMillis) // 09:30 EST = 14:30 UTC
    }

    @Test
    fun picturesAreNotTheAudio() {
        fun item(inside: String) = """<rss xmlns:media="http://search.yahoo.com/mrss/"><channel><title>A</title><item><title>x</title>$inside</item></channel></rss>"""
        fun audio(inside: String) = RssParser.parse("u", item(inside)).episodes.map { it.audioUrl }
        val picture = """<enclosure url="https://e.com/a.jpg" type="image/jpeg" length="9"/>"""
        assertEquals(listOf("https://e.com/a.mp3"), audio(picture + """<enclosure url="https://e.com/a.mp3" type="audio/mpeg" length="5"/>"""))
        assertEquals(emptyList(), audio(picture))
        assertEquals(emptyList(), audio("""<media:content url="https://e.com/a.jpg" medium="image"/>"""))
        assertEquals(listOf("https://e.com/b.mp3"), audio("""<media:content url="https://e.com/a.jpg"/><media:content url="https://e.com/b.mp3" type="audio/mpeg"/>"""))
        // An odd type is still taken at its word when it's all there is.
        assertEquals(listOf("https://e.com/play/1"), audio("""<enclosure url="https://e.com/play/1" type="application/octet-stream"/>"""))
    }

    @Test
    fun toleratesBrokenMarkup() {
        val broken = """<rss><channel><title>A & B</title><item><title>x</title>
            <enclosure url="https://e.com/a.mp3"/><description>1 < 2 &unknown; <br></description></item></channel></rss>"""
        val p = RssParser.parse("u", broken)
        assertEquals("A & B", p.title)
        assertEquals(1, p.episodes.size)
    }
}
