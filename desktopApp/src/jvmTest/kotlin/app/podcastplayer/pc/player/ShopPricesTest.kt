package app.podcastplayer.pc.player

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Prices and copy protection, against made-up shops. */
class ShopPricesTest {
    private val dir = Files.createTempDirectory("prices").toFile()
    private val asked = ArrayList<String>()
    private var fetched = 0
    private var offline = false
    private val day = 24 * 3_600_000L

    private fun apple(url: String): String {
        asked += url.substringAfter("term=")
        if (offline) throw IOException("HTTP 403")
        return if ("Salt" in url) """{"results":[{"trackName":"The Salt Road","artistName":"Mara Ellison","price":12.5,"currency":"NZD","trackViewUrl":"https://a/b","description":"Sold without Digital Rights Management Software (DRM) applied."}]}""" else """{"results":[]}"""
    }
    private fun entry(title: String, by: String, price: String, id: Int) = "<entry>\n\t<title>$title</title>\n\t<link>https://www.smashwords.com/books/view/$id</link>\n\t<description>About &lt;title&gt;</description>\n\t<g:price>$price USD</g:price>\n\t<g:brand>$by</g:brand>\n</entry>\n"
    private val feed = "<rss><channel>\n" + entry("Nine Winters (Northern Tales Book 1)", "J. K. Arden", "4.99", 7) + entry("Nine Winters", "Someone Else", "1.00", 8) + entry("Tom &amp; Ann: A Story", "Bo Ray", "0.00", 9) + entry("Nine Winters Later", "J. K. Arden", "2.00", 10) + "</channel></rss>"

    private fun shops() = ShopPrices(dir.resolve("w.json"), dir.resolve("s.gz"), 0, ::apple) { fetched++; if (offline) throw IOException("offline"); feed.byteInputStream() }
    private val salt = ToBuy("salt", "The Salt Road", "Mara Ellison")
    private val nine = ToBuy("nine", "Nine Winters", "J. K. Arden")
    private val tom = ToBuy("tom", "Tom & Ann", "Bo Ray")

    @Test fun looksInBothShopsAndKeepsTheAnswers() {
        val s = shops()
        assertTrue(s.refresh(listOf(salt, nine, ToBuy("x", "No author", "")), 100 * day))
        val f = s.found.value
        assertEquals(setOf("salt", "nine"), f.keys)
        assertEquals("NZ$12.50", f.getValue("salt").price)
        assertTrue(f.getValue("salt").drmFree)
        assertNull(f.getValue("salt").smashwords)
        assertEquals("https://www.smashwords.com/books/view/7", f.getValue("nine").smashwords?.link)
        assertEquals("US$4.99", f.getValue("nine").price)
        assertNull(f.getValue("nine").apple)
        // Nothing is asked twice, also not after a restart.
        assertTrue(shops().refresh(listOf(salt, nine), 101 * day))
        assertEquals(2, asked.size)
        // A book that's new on the list doesn't need the whole list again.
        val again = shops()
        assertTrue(again.refresh(listOf(salt, nine, tom), 102 * day))
        assertEquals(3, asked.size)
        assertEquals(1, fetched)
        assertEquals("Free", again.found.value.getValue("tom").price)
        // After a week there are new prices at one, after two at the other.
        shops().refresh(listOf(salt, nine, tom), 108 * day)
        assertEquals(2 to 3, fetched to asked.size)
        shops().refresh(listOf(salt), 116 * day)
        assertEquals(4, asked.size)
    }

    @Test fun aShopThatDoesntAnswerChangesNothing() {
        val s = shops()
        s.refresh(listOf(salt, nine), 100 * day)
        offline = true
        assertFalse(s.refresh(listOf(salt, nine), 130 * day))
        assertEquals("NZ$12.50", s.found.value.getValue("salt").price)
        assertEquals("US$4.99", s.found.value.getValue("nine").price)
        // It stops at the first that fails.
        assertEquals(3, asked.size)
        assertFalse(dir.resolve("s.gz.part").exists())
    }

    @Test fun switchedOffItAsksNobody() {
        assertTrue(shops().refresh(listOf(salt), 100 * day) { false })
        assertEquals(0 to 0, fetched to asked.size)
    }
}
