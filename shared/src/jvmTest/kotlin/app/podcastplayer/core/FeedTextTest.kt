package app.podcastplayer.core

import app.podcastplayer.core.feed.FeedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FeedTextTest {
    private val xml = """<?xml version="1.0" encoding="ISO-8859-1"?><rss><channel><title>Café</title></channel></rss>"""

    @Test fun usesTheFeedsOwnEncoding() {
        assertEquals(xml, FeedText.decode(xml.toByteArray(Charsets.ISO_8859_1)))
        val plain = "<rss>Café</rss>"
        assertEquals(plain, FeedText.decode(plain.toByteArray(Charsets.UTF_8)))
        val unknown = """<?xml version="1.0" encoding="made-up"?><rss>é</rss>"""
        assertEquals(unknown, FeedText.decode(unknown.toByteArray(Charsets.UTF_8)))
    }

    @Test fun theServerAndTheByteOrderMarkComeFirst() {
        // The server says UTF-8, whatever the first line claims.
        assertEquals(xml, FeedText.decode(xml.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        assertEquals(xml, FeedText.decode(bom + xml.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1))
        assertEquals("<rss>é</rss>", FeedText.decode("\uFEFF<rss>é</rss>".toByteArray(Charsets.UTF_16LE)))
        assertEquals("", FeedText.decode(ByteArray(0)))
    }

    @Test fun readsTheContentTypeHeader() {
        assertEquals(Charsets.ISO_8859_1, FeedText.charsetOf("text/xml; charset=iso-8859-1"))
        assertEquals(Charsets.UTF_8, FeedText.charsetOf("application/rss+xml;charset=\"utf-8\""))
        assertNull(FeedText.charsetOf("application/rss+xml"))
        assertNull(FeedText.charsetOf("text/xml; charset=nonsense"))
        assertNull(FeedText.charsetOf(null))
    }
}
