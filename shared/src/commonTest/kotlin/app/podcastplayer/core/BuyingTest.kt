package app.podcastplayer.core

import app.podcastplayer.core.books.Buy
import app.podcastplayer.core.books.Buying
import app.podcastplayer.core.books.ShopOffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuyingTest {
    private fun book(title: String, by: String, price: String = "14.99", about: String = "A story.") =
        """{"wrapperType":"ebook","kind":"ebook","trackName":"$title","artistName":"$by","price":$price,"formattedPrice":"${'$'}$price","currency":"NZD","trackViewUrl":"https://books.apple.com/nz/book/x/id1?uo=4","description":"$about"}"""
    private fun answer(vararg b: String) = """{"resultCount":${b.size},"results":[${b.joinToString(",")}]}"""
    private val without = "At the Publisher's request, this title is being sold without Digital Rights Management Software (DRM) applied."

    @Test fun readsApplesAnswer() {
        val o = Buy.apple(answer(book("Summary of The Salt Road", "Quick Reads", "2.99"), book("The Salt Road: A Novel", "Mara Ellison & Bo Ray", about = without)), "The Salt Road: A Novel", "Mara Ellison")!!
        assertEquals("NZ$14.99", o.text)
        assertEquals("https://books.apple.com/nz/book/x/id1", o.link)
        assertTrue(o.free)
        assertFalse(Buy.apple(answer(book("The Salt Road", "Mara Ellison")), "The Salt Road", "Mara Ellison")!!.free)
    }

    @Test fun anotherBookIsNotTaken() {
        assertNull(Buy.apple(answer(book("The Salt Road", "Someone Else"), book("The Salt Wind", "Mara Ellison")), "The Salt Road", "Mara Ellison"))
        assertNull(Buy.apple(answer(), "The Salt Road", "Mara Ellison"))
        // Without an author nothing is sure.
        assertEquals(0, Buy.fits("Home", "", "Home", "Ann Lee"))
        assertFailsWith<Exception> { Buy.apple("<html>Forbidden</html>", "The Salt Road", "Mara Ellison") }
    }

    @Test fun aSubtitleIsNoOtherBook() {
        assertEquals("NZ$14.99", Buy.apple(answer(book("The Salt Road: A Novel", "Mara Ellison"), book("The Salt Road Box Set", "Mara Ellison", "3.00"), book("The Salt Road: Books 1-3", "Mara Ellison", "4.00")), "The Salt Road", "Mara Ellison")?.text)
        // Two books of a series: which one can't be told.
        assertNull(Buy.apple(answer(book("Salt: The Road", "Mara Ellison"), book("Salt: The Wind", "Mara Ellison")), "Salt", "Mara Ellison"))
        assertEquals("NZ$5.00", Buy.apple(answer(book("Salt: The Road", "Mara Ellison"), book("Salt", "Mara Ellison", "5.00")), "Salt", "Mara Ellison")?.text)
    }

    @Test fun amazonComesLast() {
        val none = Buy.links("The Salt Road", "Mara Ellison", null, Buying(ShopOffer(14.99, "NZD"), at = 1), "NZ")
        assertEquals(listOf("Kobo", "eBooks.com", "Author's or publisher's own shop", "Amazon, for Kindle"), none.map { it.shop })
        assertEquals("about NZ$14.99", none[0].price)
        assertFalse(none.any { it.good })
        assertTrue(none[0].url.startsWith("https://www.kobo.com/nz/en/search?query=The%20Salt%20Road%20Mara%20Ellison"))
        assertTrue("i=digital-text" in none.last().url)
        val free = Buy.links("The Salt Road", "Mara Ellison", "https://www.amazon.com/Salt-Road-ebook/dp/B00ABCDEFG?ref=x", Buying(ShopOffer(14.99, "NZD", free = true), ShopOffer(4.0, "USD", "https://www.smashwords.com/books/view/1", true), 1), "nz")
        assertEquals(listOf("Smashwords", "Kobo", "eBooks.com", "Amazon, for Kindle"), free.map { it.shop })
        assertEquals("US$4.00", free[0].price)
        assertEquals("https://www.amazon.com/dp/B00ABCDEFG", free.last().url)
        assertTrue(free.take(3).all { it.good })
        // Smashwords alone says nothing about the other shops.
        assertEquals(listOf(true, false, false, false), Buy.links("The Salt Road", "Mara Ellison", null, Buying(smashwords = ShopOffer(4.0, "USD", "x", true), at = 1), "nz").map { it.good })
    }

    @Test fun saysWhatIsKnown() {
        assertEquals("Free", ShopOffer(0.0, "USD").text)
        assertEquals("US$9.90", ShopOffer(9.9, "USD").text)
        assertNull(ShopOffer().text)
        assertTrue(Buying(ShopOffer(free = true), at = 1).drmFree)
        assertFalse(Buying(ShopOffer(1.0), at = 1).drmFree)
        assertEquals("Not looked up yet.", Buy.word(null))
        assertTrue("only by Amazon" in Buy.word(Buying(at = 1)))
    }
}
