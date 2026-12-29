package app.podcastplayer.books

import app.podcastplayer.books.ui.Typed
import app.podcastplayer.core.books.BookPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FinderTest {
    private fun page(name: String, to: String = "https://shop.example/x/1") = BookPage.named(name, to, "https://a.co/d/1")

    @Test fun shopPagesNameTheBook() {
        page("Dune: Herbert, Frank: 9780441172719: Amazon.com: Books").let { assertEquals("9780441172719", it.isbn); assertEquals("https://a.co/d/1", it.link) }
        assertEquals("Dune (Dune Chronicles, Book 1)", page("Amazon.com: Dune (Dune Chronicles, Book 1) eBook : Herbert, Frank: Kindle Store").title)
        // A page that asks if you're a person says nothing about a book.
        assertNull(page("Verify human").title)
        assertNull(page("Amazon.com").title)
        assertEquals("the way of kings", page("Robot Check", "https://www.amazon.com/The-Way-of-Kings/dp/B003P2WO5E").title?.lowercase())
    }

    @Test fun typedWithAnAuthor() {
        assertEquals(Typed("Quiet Machines", "Ruth Adair"), Typed.of(" Quiet Machines by Ruth Adair "))
        assertEquals(Typed("Stand by", ""), Typed.of("Stand by"))
    }
}
