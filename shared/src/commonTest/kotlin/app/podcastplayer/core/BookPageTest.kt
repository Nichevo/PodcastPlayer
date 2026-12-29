package app.podcastplayer.core

import app.podcastplayer.core.books.BookPage
import app.podcastplayer.core.books.ShopTitle
import app.podcastplayer.core.books.SharedBook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookPageTest {
    private val shop = "https://www.amazon.com/Salt-Coast-1-Mara-Ellison-ebook/dp/B0AAAAAAA1?qid=17&sr=8-1&th=1"

    @Test fun aShopPageSaysTheTitleItsLinkDoesNot() {
        assertEquals("https://www.amazon.com/dp/B0AAAAAAA1", BookPage.address(shop))
        assertEquals("https://www.amazon.co.uk/dp/0441172717", BookPage.address("https://www.amazon.co.uk/gp/product/0441172717/ref=x"))
        val b = BookPage.read(
            """<title>The Grey Road - Kindle edition by Ellison, Mara. Kindle eBooks @ Amazon.com.</title>
            <span id="productTitle" class="a-size-large">     The Grey Road: A Salt &amp; Coast Novel   </span>
            <span class="author notFaded" data-width=""> <a class="a-link-normal" href="/x">Mara Ellison</a> <span class="contribution"><span class="c">(Author)</span></span></span>
            <span class="author notFaded" data-width=""> <a class="a-link-normal" href="/y">Tom Reader</a> <span class="contribution"><span class="c">(Narrator)</span></span></span>
            <a href="/z"> Book 1 of 3: Salt Coast </a>""", shop, shop,
        )
        assertEquals("The Grey Road: A Salt & Coast Novel (Salt Coast, #1)", b.title)
        assertEquals("Mara Ellison", b.author)
        assertEquals("Salt Coast" to "1", ShopTitle.of(b.title!!).let { it.series to it.part })
    }

    @Test fun otherPagesSayItForSearchEngines() {
        val link = "https://www.goodreads.com/book/show/1-grey"
        val b = BookPage.read("""<script type="application/ld+json">{"@context":"https://schema.org","@type":"Book","name":"The Grey Road (Salt Coast, #1)","author":[{"@type":"Person","name":"Mara Ellison"}]}</script>""", link, link)
        assertEquals("The Grey Road (Salt Coast, #1)" to "Mara Ellison", b.title to b.author)
        val s = BookPage.read("""<script type='application/ld+json'>{"@graph":[{"@type":"WebPage"},{"@type":["Product","Book"],"name":"Home","author":"Ann Lee","isbn":"9780441172719"}]}</script>""", link, link)
        assertEquals(SharedBook("Home", "9780441172719", link, "Ann Lee"), s)
    }

    @Test fun aPageThatWasRefusedLeavesTheWordsOfTheLink() {
        val b = BookPage.read("<title>Robot Check</title>", shop, shop)
        assertEquals("Salt Coast 1 Mara Ellison", b.title)
        assertNull(b.author)
    }

    @Test fun withoutThePageTheSeriesInTheLinkFindsTheBook() {
        assertEquals("salt coast mara ellison", BookPage.question(shop)?.get("keywords"))
        fun one(title: String, part: String, language: String = "english", by: String = "Mara Ellison") =
            """{"title":"$title","language":"$language","authors":[{"name":"$by"}],"series":[{"title":"Quintet","sequence":"9"},{"title":"Salt Coast","sequence":"$part"}]}"""
        val found = BookPage.heard("""{"products":[${one("Der graue Weg", "1", "german")},${one("The Second Road", "2")},${one("The Grey Road", "1")},${one("Salt Coast Cooking", "1", by = "Tom Cook")}]}""", shop)
        assertEquals(listOf("The Grey Road (Salt Coast, #1)", "The Second Road (Salt Coast, #2)"), found.map { it.title })
        assertEquals("Mara Ellison", found.first().author)
        assertTrue(BookPage.heard("nonsense", shop).isEmpty())
    }

    @Test fun theCatalogueHasToAnswerAboutTheSameBook() {
        val link = SharedBook("Salt Coast 1 Mara Ellison", null, shop)
        assertFalse(link.fits("American Film", "American Film Institute"))
        assertFalse(link.fits("The Great English Short-Story Writers, Volume 1", "Daniel Defoe"))
        assertTrue(link.fits("Salt Coast", "Mara Ellison"))
        val page = SharedBook("The Grey Road: A Salt Coast Novel", null, shop, "Mara Ellison")
        assertTrue(page.fits("The Grey Road", "Mara Ellison"))
        assertFalse(page.fits("The Grey Road", "John Ames"))
    }
}
