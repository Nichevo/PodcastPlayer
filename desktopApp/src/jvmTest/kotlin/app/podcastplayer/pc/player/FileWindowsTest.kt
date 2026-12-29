package app.podcastplayer.pc.player

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class FileWindowsTest {
    @Test fun anIdIsWrittenTheWayWindowsKeepsIt() {
        val b = FileWindows.bytes("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")
        assertEquals("9c5a1cdc8ae8de4da5a160f82a20aef7", b.joinToString("") { "%02x".format(it) })
    }

    @Test fun aSavedListEndsInCsv() {
        assertEquals(File("a", "books.csv"), FileWindows.csv(File("a", "books")))
        assertEquals(File("a", "books.CSV"), FileWindows.csv(File("a", "books.CSV")))
    }
}
