package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.LibraryBook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReadAloudTest {
    private fun still(seconds: Float) = FloatArray((seconds * Reciter.RATE).toInt())
    private fun sound(seconds: Float) = FloatArray((seconds * Reciter.RATE).toInt()) { if (it % 2 == 0) .3f else -.3f }
    private fun seconds(x: FloatArray) = Math.round(x.size * 100f / Reciter.RATE) / 100f

    @Test fun pausesAreEven() {
        // 20 ms stay on both sides, a comma's pause as it is, and a long one becomes 0.45 s.
        assertEquals(2.04f, seconds(Reciter.tidy(still(1f) + sound(2f) + still(.7f))))
        assertEquals(2.24f, seconds(Reciter.tidy(still(1f) + sound(1f) + still(.2f) + sound(1f) + still(.7f))))
        assertEquals(2.47f, seconds(Reciter.tidy(sound(1f) + still(1.5f) + sound(1f) + still(.02f))))
        assertEquals(0, Reciter.tidy(still(1f)).size)
    }

    @Test fun everyVoiceHasItsSample() = Reader.entries.forEach { assertNotNull(Reader::class.java.getResource("/${it.sample}"), it.label) }

    @Test fun onlyBooksItCanRead() {
        fun book(form: BookForm, locked: Boolean = false) = LibraryBook("b", setOf("b"), "Tale", "Ann Lee", ebooks = listOf(Ebook("e", form, "Tale", "Ann Lee", locked = locked)))
        assertNull(BookMaker.cant(book(BookForm.EPUB)))
        assertNotNull(BookMaker.cant(book(BookForm.PDF)))
        assertNotNull(BookMaker.cant(book(BookForm.EPUB, locked = true)))
    }
}
