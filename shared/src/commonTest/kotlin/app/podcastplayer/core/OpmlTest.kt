package app.podcastplayer.core

import app.podcastplayer.core.opml.Opml
import app.podcastplayer.core.opml.OpmlFeed
import kotlin.test.Test
import kotlin.test.assertEquals

class OpmlTest {
    // Made-up subscriptions.
    private val sample = """
        <?xml version="1.0" encoding="utf-8"?>
        <opml version="1.0">
          <head><title>Exported subscriptions</title></head>
          <body>
            <outline text="feeds">
              <outline type="rss" text="Example One" xmlUrl="https://feeds.example.com/one" />
              <outline type="rss" text="Example &amp; Two" xmlUrl="https://feeds.example.com/two" />
              <outline type="rss" text="Duplicate" xmlUrl="https://feeds.example.com/one" />
            </outline>
          </body>
        </opml>
    """.trimIndent()

    @Test
    fun parsesNestedOutlines() {
        val feeds = Opml.parse(sample)
        assertEquals(
            listOf(
                OpmlFeed("Example One", "https://feeds.example.com/one"),
                OpmlFeed("Example & Two", "https://feeds.example.com/two"),
            ),
            feeds,
        )
    }

    @Test
    fun roundTrips() {
        val feeds = listOf(OpmlFeed("A \"quoted\" <show>", "https://e.com/feed?a=1&b=2"))
        assertEquals(feeds, Opml.parse(Opml.write(feeds)))
    }
}
