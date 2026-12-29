package app.podcastplayer.core

import app.podcastplayer.core.reader.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadingStoreTest {
    private val dir = kotlin.io.path.createTempDirectory("reading").toFile().also { it.deleteOnExit() }
    private val box = HashMap<String, String>()
    private var writes = 0
    private val pc = ReadingStore(File(dir, "pc.json"), ReadingFile.PC, ReadingFile.PHONE)
    private val phone = ReadingStore(File(dir, "phone.json"), ReadingFile.PHONE, ReadingFile.PC)
    private fun ReadingStore.sync() = sync({ box[it] }, { p, b -> writes++; box[p] = b.decodeToString() })
    private fun at(part: Int, at: Long, on: String, vararg marks: Mark) = BookReading("T", "A", Place(part, 0), part / 10.0, at, on, marks.toList())

    @Test fun placeGoesOverAndBack() {
        pc.keep("x", at(2, 100, "PC", Mark("a", 1, 5, made = 90)), ReadingPace())
        pc.sync(); phone.sync()
        assertEquals(Place(2) to "PC", phone.book("x")!!.let { it.place to it.on })
        phone.keep("x", phone.book("x")!!.copy(place = Place(4), far = .4, at = 200, on = "phone"), ReadingPace())
        phone.sync(); pc.sync()
        assertEquals(Place(4), pc.book("x")!!.place)
        assertEquals(listOf("a"), pc.book("x")!!.shown.map { it.id })
        // The PC takes the bookmark off: it goes on the phone too, and doesn't come back.
        pc.keep("x", pc.book("x")!!.let { b -> b.with(b.marks.single().copy(off = true, at = 300)) }, ReadingPace())
        pc.sync(); phone.sync(); pc.sync()
        assertEquals(emptyList(), phone.book("x")!!.shown + pc.book("x")!!.shown)
    }

    @Test fun openBooksKeepWhatCameIn() {
        val open = at(1, 100, "PC")
        phone.keep("x", at(5, 400, "phone", Mark("b", 5, 0, made = 390)), ReadingPace()); phone.sync(); pc.sync()
        // The PC's reader still has the old one in hand.
        pc.keep("x", open, ReadingPace())
        assertEquals(Place(5), pc.book("x")!!.place)
        assertEquals(listOf("b"), pc.book("x")!!.shown.map { it.id })
    }

    @Test fun writesOnlyNews() {
        pc.sync(); assertEquals(0, writes)
        pc.keep("x", at(1, 100, "PC"), ReadingPace()); pc.sync(); pc.sync(); pc.sync()
        assertEquals(1, writes)
        val again = ReadingStore(File(dir, "pc.json"), ReadingFile.PC, ReadingFile.PHONE)
        assertEquals(Place(1), again.book("x")!!.place); again.sync()
        assertEquals(1, writes); assertNull(again.book("y"))
    }
}
