package app.podcastplayer.core

import app.podcastplayer.core.books.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BetsTest {
    private fun b(title: String, author: String, stars: Int = 0, series: String? = null, part: String? = null, read: Boolean = stars > 0, average: Double? = null) =
        LibraryBook(title, setOf(title), title, author, series, part, status = if (read) ReadStatus.READ else ReadStatus.UNREAD, stars = stars, average = average)

    private val books = listOf(
        b("Sea 1", "Ann Lee", 5, "Sea", "1"), b("Sea 2", "Ann Lee", 5, "The Sea Series", "2"), b("Alone", "Ann Lee", 4), b("Dust 1", "Bo Ray", 2, "Dust", "1"), b("Dust 2", "Bo Ray", 2, "Dust", "2"),
        b("Fog", "Cy Orr", 5), b("Oak 1", "Di Fox", read = true, series = "Oak", part = "1"), b("Hill", "Ed Low", 3), b("Lake", "Ed Low", 4),
    )
    private val bets = Bets(books)
    private fun says(b: LibraryBook) = bets.of(b).reasons.map { (if (it.good) "+" else "-") + it.text }

    @Test fun yourStarsSpeak() {
        assertEquals(listOf("+You gave both books you've read in this series 5★", "+It's the next one for you", "+You usually give Ann Lee 5★ (4.7★ over 3 books)"), says(b("Sea 3", "Lee Ann", series = "Sea", part = "3")).map { it.replace("Lee Ann", "Ann Lee") })
        assertEquals(listOf("+You gave Cy Orr's Fog 5★"), says(b("Mist", "Cy Orr")))
        assertEquals(listOf("+You've read Oak 1 in this series", "+It's the next one for you"), says(b("Oak 2", "Di Fox", series = "Oak", part = "2")))
        assertEquals(emptyList(), says(b("Valley", "Ed Low", average = 3.9)))
        assertEquals(listOf("+Goodreads readers give it 4.5★"), says(b("New", "Flo Ng", average = 4.46)))
    }

    @Test fun whatToKnowFirst() {
        assertEquals(listOf("+It follows the one you're reading"), Bets(books + b("Ice 3", "Gus Hay", series = "Ice", part = "3").copy(status = ReadStatus.READING)).of(b("Ice 4", "Gus Hay", series = "Ice", part = "4")).reasons.map { "+" + it.text })
        assertEquals(listOf("+You gave both books you've read in this series 5★", "+You usually give Ann Lee 5★ (4.7★ over 3 books)", "-You haven't read book 4 yet"), says(b("Sea 5", "Ann Lee", series = "Sea", part = "5")))
        assertEquals(listOf("-You gave this series 2★ over 2 books"), says(b("Dust 3", "Bo Ray", series = "Dust", part = "3")))
        assertEquals(listOf("-Book 4 of a series you haven't started"), says(b("Ice 4", "Gus Hay", series = "Ice", part = "4")))
        // One before those you've read isn't in the way.
        assertEquals(emptyList(), says(b("Dust 1b", "Zed", series = "Ice", part = "1")))
    }

    @Test fun bestFirst() {
        val list = listOf(b("Dust 3", "Bo Ray", series = "Dust", part = "3"), b("New", "Flo Ng"), b("Mist", "Cy Orr"), b("Sea 3", "Ann Lee", series = "Sea", part = "3"), b("Sea 4", "Ann Lee", series = "Sea", part = "4"))
        assertEquals(listOf("Sea 3", "Mist", "Sea 4", "New", "Dust 3"), list.sortedByDescending { bets.of(it).stars }.map { it.title })
        assertEquals(listOf("Sea 3"), bets.others(books + list, setOf("Mist")).map { it.first.title })
        assertTrue(bets.others(books + list, setOf("Sea 3", "Mist")).isEmpty())
    }
}
