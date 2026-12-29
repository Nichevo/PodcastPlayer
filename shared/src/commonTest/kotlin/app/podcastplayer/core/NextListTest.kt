package app.podcastplayer.core

import app.podcastplayer.core.books.Bets
import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.Facet
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.books.LibraryShelf
import app.podcastplayer.core.books.LibraryView
import app.podcastplayer.core.books.NextBook
import app.podcastplayer.core.books.NextList
import app.podcastplayer.core.books.NextOrder
import app.podcastplayer.core.books.NextView
import app.podcastplayer.core.books.NextWhy
import app.podcastplayer.core.books.ReadStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class NextListTest {
    private fun book(id: String, author: String, series: String? = null, pages: Int? = null, average: Double? = null, stars: Int = 0, have: Boolean = false) = LibraryBook(
        id, setOf(id), id, author, series, pages = pages, average = average, stars = stars, status = if (stars > 0) ReadStatus.READ else ReadStatus.UNREAD, forms = if (have) setOf(BookForm.EPUB) else emptySet(),
    )
    private val salt = book("Salt Two", "Ann Lee", "Salt", pages = 500, average = 3.9, have = true)
    private val home = book("Home", "Tom Reed", pages = 200, average = 4.4)
    private val bets = Bets(listOf(book("Salt One", "Ann Lee", "Salt", stars = 5), salt, home))
    private val rows = listOf(
        NextList.row(NextBook(1, "Salt Two", "Ann Lee", addedOn = "2026-01-02"), salt, bets, "2026-11-29"),
        NextList.row(NextBook(2, "Home", "Tom Reed", note = "From a friend", addedOn = "2026-12-20"), home, bets, "2026-11-29"),
        // Only a link so far.
        NextList.row(NextBook(3, "", link = "https://shop.example/1", addedOn = "2026-12-01"), null, bets, "2026-11-29"),
    )
    private fun shown(v: NextView, query: String = "") = NextList.page(rows, v, query).rows.map { it.line.at }
    private fun only(f: Facet, key: String) = NextView(LibraryView(picked = mapOf(f to setOf(key))))

    @Test fun reasonsComeFromYourStarsAndTheLine() {
        assertEquals(setOf(NextWhy.SERIES, NextWhy.AUTHOR), rows[0].why)
        assertEquals(setOf(NextWhy.READERS, NextWhy.NOTE, NextWhy.NEW), rows[1].why)
        assertEquals(setOf(NextWhy.NEW), rows[2].why)
    }

    @Test fun filtersCountWhatTheyWouldShow() {
        assertEquals(listOf(1L, 2, 3), shown(NextView()))
        assertEquals(listOf(1L), shown(only(Facet.COPY, LibraryShelf.HAVE)))
        assertEquals(listOf(2L, 3), shown(only(Facet.COPY, LibraryShelf.UNKNOWN)))
        val page = NextList.page(rows, only(Facet.COPY, LibraryShelf.UNKNOWN).copy(why = setOf(NextWhy.NOTE)))
        assertEquals(listOf(2L), page.rows.map { it.line.at })
        assertEquals(2, page.why.toMap()[NextWhy.NEW])
        assertEquals(listOf(1), page.facets.getValue(Facet.LENGTH).filter { it.count > 0 }.map { it.count })
    }

    @Test fun orderedAndSearched() {
        assertEquals(listOf(2L, 1, 3), shown(NextView(order = NextOrder.SHORT)))
        assertEquals(listOf(2L, 1, 3), shown(NextView(order = NextOrder.READERS)))
        assertEquals(listOf(3L, 2, 1), shown(NextView(order = NextOrder.ADDED)))
        assertEquals(1L, shown(NextView(order = NextOrder.BEST)).first())
        assertEquals(listOf(1L), shown(NextView(), "ann salt"))
    }
}
