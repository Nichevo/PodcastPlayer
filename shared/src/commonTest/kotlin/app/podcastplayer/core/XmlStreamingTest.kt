package app.podcastplayer.core

import app.podcastplayer.core.feed.RssParser
import app.podcastplayer.core.xml.XmlParser
import kotlin.test.Test
import kotlin.test.assertEquals

class XmlStreamingTest {
    @Test fun consumedElementsAreLeftOutOfTheTree() {
        val xml = """<rss a="1"><channel><title>T</title><item><t>1</t></item><item><t>2</t></item></channel></rss>"""
        val seen = mutableListOf<String>()
        val root = XmlParser.parse(xml) { el, parent, rootAttrs ->
            if (el.name != "item") return@parse false
            assertEquals("channel", parent)
            assertEquals("1", rootAttrs["a"])
            seen += el.childText("t")!!
            true
        }
        assertEquals(listOf("1", "2"), seen)
        assertEquals(listOf("title"), root.child("channel")!!.children.map { it.name })
    }

    @Test fun feedItemsStillParsedInOrderWithPrefixes() {
        val xml = """<?xml version="1.0"?>
            <rss xmlns:it="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>Show</title>
            <item><title>One</title><guid>1</guid><enclosure url="https://example.com/1.mp3" type="audio/mpeg"/><it:duration>60</it:duration></item>
            <item><title>Two</title><guid>2</guid><enclosure url="https://example.com/2.mp3" type="audio/mpeg"/><it:duration>1:00:00</it:duration></item>
            </channel></rss>"""
        val p = RssParser.parse("https://example.com/feed", xml)
        assertEquals("Show", p.title)
        assertEquals(listOf("One", "Two"), p.episodes.map { it.title })
        assertEquals(listOf(60L, 3600L), p.episodes.map { it.durationSeconds })
    }
}
