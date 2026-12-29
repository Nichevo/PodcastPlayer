package app.podcastplayer.core

import app.podcastplayer.core.reader.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadingTest {
    private val pc = BookReading("T", "A", Place(3, 40), .4, at = 100, on = "PC", marks = listOf(Mark("a", 0, 5, 9, Mark.Kind.YELLOW, "word", made = 10), Mark("b", 1, 7, made = 20)), days = listOf(ReadDay("2026-12-29", 60, 900)))

    @Test fun laterPlaceAndEveryMark() {
        val phone = BookReading("T", "A", Place(5, 0), .6, at = 200, on = "phone", marks = listOf(Mark("a", 0, 5, 9, Mark.Kind.YELLOW, "word", note = "why", made = 10, at = 30), Mark("b", 1, 7, made = 20, at = 40, off = true), Mark("c", 0, 0, made = 50)), days = listOf(ReadDay("2026-12-29", 30, 1)))
        val both = pc.plus(phone)
        assertEquals(Place(5, 0) to "phone", both.place to both.on)
        assertEquals(listOf("c", "a"), both.shown.map { it.id })
        assertEquals("why", both.shown.last().note)
        assertEquals(pc.days, both.days)
        // Whoever reads the other's first, both end up with the same.
        assertEquals(both.copy(days = phone.days), phone.plus(pc))
        assertEquals(both, both.plus(phone))
    }

    @Test fun files() {
        val a = ReadingFile(books = mapOf("x" to pc))
        val b = ReadingFile(books = mapOf("y" to pc.copy(title = "Y")))
        val all = a.plus(ReadingFile.parse(b.toJson())!!)
        assertEquals(setOf("x", "y"), all.books.keys)
        assertEquals(emptyList(), all.books.getValue("y").days)
        assertEquals(null, ReadingFile.parse("no"))
    }

    @Test fun days() = assertEquals(listOf(ReadDay("2026-12-29", 90, 1000), ReadDay("2026-12-30", 5, 6)), pc.read("2026-12-29", 30, 100).read("2026-12-30", 5, 6).days)

    @Test fun pace() {
        var p = ReadingPace()
        repeat(60) { p = p.page(1000, 30_000) }
        assertTrue(p.perMinute in 1950.0..2050.0)
        assertEquals(p, p.page(1000, 500)); assertEquals(p, p.page(1000, 3_600_000)); assertEquals(p, p.page(20, 9_000))
        assertEquals("1 h 5 min", ReadingPace.words(65)); assertEquals("2 h", ReadingPace.words(120)); assertEquals("5 min", ReadingPace.words(5))
    }

    @Test fun pictures() {
        fun b(vararg i: Int) = ByteArray(40) { (i.getOrElse(it) { 0 }).toByte() }
        assertEquals(258 to 3, PictureSize.of(b(0x89, 0x50, 0x4E, 0x47, 13, 10, 26, 10, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 2, 0, 0, 0, 3)))
        assertEquals(300 to 200, PictureSize.of(b(0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 1, 1, 0xFF, 0xC0, 0, 17, 8, 0, 200, 1, 44)))
        assertEquals(null, PictureSize.of(b(1, 2, 3))); assertEquals(null, PictureSize.of(ByteArray(0)))
    }

    @Test fun sidesOfThePage() {
        assertEquals(listOf(-1, 1), listOf(true, false).map(ReaderLook.Taps.SIDES::way))
        assertEquals(listOf(1, 1), listOf(true, false).map(ReaderLook.Taps.ONWARD::way))
        assertEquals(listOf(1, -1), listOf(true, false).map(ReaderLook.Taps.SWAPPED::way))
    }
}
