package app.podcastplayer.pc.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.pc.AppFiles
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test

/** Temporary: draws the Audiobooks page with made-up books into the build log. */
class BookShotTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun draw() {
        if (System.getenv("CI") == null) return
        val folder = File(AppFiles.dir, "made-up").apply { mkdirs() }
        val names = listOf("The Lantern Road", "Salt and Cedar", "A Winter of Kites", "The Quiet Engine", "Harbour Nine", "The Glass Orchard: A Long Subtitle That Wraps", "Small Hours", "The Mapmaker's Debt", "Red Tin Moon", "Under the Weir", "Nine Lamps", "The Last Ferry")
        val files = names.mapIndexed { i, n ->
            val ch = (0 until 22).joinToString(",") { c -> """{"title":"Chapter ${c + 1}","startMs":${c * 1_500_000L}}""" }
            """{"folder":"${folder.path}","path":"$n.m4b","bytes":${300_000_000L + i * 90_000_000L},"modifiedAt":$i,"durationMs":33000000,"tags":{"title":"$n","artist":"${listOf("Ann Lee", "Bo Ray", "Cy Marlow")[i % 3]}","composer":"Dee Finch","comment":"A made-up book about a road, a lantern and a long walk home.","series":"${if (i < 7) "Lamps" else "Ferries"}","part":"${i % 7 + 1}","audible_asin":"M$i"},"chapters":[$ch]}"""
        }
        File(AppFiles.dir, "books-files.json").writeText("""{"files":[${files.joinToString(",")}]}""")
        Prefs.change { it.copy(bookFolders = listOf(folder.path)) }
        // Two series the shop has more of than the library.
        val first = Books(SeriesFinder(File(AppFiles.dir, "none.json"), 0) { "{}" }).data.value.books.sortedBy { it.asin!!.drop(1).toInt() }
        val refs = first.joinToString(",") { b -> """"${b.id}":{"series":[{"id":"${b.series}","title":"${b.series}","part":"${b.seriesPart}"}],"language":"english"}""" }
        fun shop(s: String) = first.filter { it.series == s }.map { """{"asin":"${it.asin}","title":"${it.title}","part":"${it.seriesPart}","author":"Ann Lee","releasedOn":"2015-01-0${it.seriesPart}","language":"english"}""" }
        val more = listOf("""{"asin":"N1","title":"The Lantern Returns","part":"8","author":"Ann Lee","releasedOn":"2099-03-14"}""", """{"asin":"N2","title":"A Short Lamp","part":"2.5","author":"Ann Lee","releasedOn":"2016-03-14"}""")
        File(AppFiles.dir, "book-series.json").writeText("""{"books":{$refs},"series":{"Lamps":{"id":"Lamps","title":"Lamps","books":[${(shop("Lamps") + more).joinToString(",")}]},"Ferries":{"id":"Ferries","title":"Ferries","books":[${shop("Ferries").joinToString(",")}]}}}""")
        val books = Books()
        val all = books.data.value.books
        all.forEachIndexed { i, b ->
            for (small in listOf(true, false)) ImageIO.write(BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color.getHSBColor(i / 12f, .45f, .75f); fillRect(0, 0, 300, 300) } }, "jpg", books.cover(b.id, small))
        }
        books.change(all[0].id) { it.heard(20_100_000, all[0].durationMs, "pc", 5) }
        books.change(all[1].id) { it.heard(5_000_000, all[1].durationMs, "pc", 4).withMark(1_600_000, 9) }
        books.setStatus(all[4].id, BookStatus.FINISHED)
        books.wantOnPhone(all[0].id, true)
        val turn = Turn()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val desk = BookDesk(books, BookPlayer(books, scope, turn), BookServer(books), turn) {}
        books.setPaper(all[2].id, true)
        val now = BookNow(all[0], true, 20_100_000, 2f)
        for ((shot, start) in listOf("a" to false, "b" to true).withIndex()) {
            val scene = ImageComposeScene(1400, 860, Density(1f)) {
                MaterialTheme {
                    androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color(0xFFFAF9FF)) {
                        Column {
                            Box(Modifier.weight(1f)) { BooksPage(desk, true, start.second) }
                            BookBar(desk, now)
                        }
                    }
                }
            }
            var image = scene.render(0)
            repeat(20) { Thread.sleep(100); image = scene.render((it + 1) * 100_000_000L) }
            val bytes = image.encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 80)!!.bytes
            Base64.getEncoder().encodeToString(bytes).chunked(4000).forEachIndexed { i, c -> println("SHOT$shot:$i:$c") }
        }
    }
}
