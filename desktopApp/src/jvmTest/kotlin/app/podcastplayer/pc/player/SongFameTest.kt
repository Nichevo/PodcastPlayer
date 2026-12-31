package app.podcastplayer.pc.player

import app.podcastplayer.pc.AppFiles
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Artists are looked up once and kept, against a stand-in for MusicBrainz and ListenBrainz. */
class SongFameTest {
    private val folder get() = File(AppFiles.dir, "fame-music")
    private val asked = ArrayList<String>()
    private var busy = false
    private var expired = false
    private fun top(vararg s: Pair<String, Int>) = s.joinToString(",", "[", "]") { """{"recording_name":"${it.first}","total_user_count":${it.second}}""" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val path = ex.requestURI.path
            val q = URLDecoder.decode(ex.requestURI.rawQuery.orEmpty(), "UTF-8")
            synchronized(asked) { asked += "$path $q" }
            val code = ex.requestHeaders.getFirst("Authorization")
            if (path.startsWith("/ws/2")) assertNull(code, "the code is for ListenBrainz only")
            val refused = path.startsWith("/1/") && (code != "Token $CODE" || expired)
            val body = when {
                path == "/1/validate-token" -> """{"valid":${!refused}}"""
                // Two go by the name, and the second is the right one.
                "\"Orla Finch\"" in q -> """{"artists":[{"id":"wrong","name":"Orla Finch"},{"id":"orla","name":"Orla Finch"}]}"""
                "\"Pike\"" in q -> """{"artists":[{"id":"pike","name":"Pike"}]}"""
                path.startsWith("/ws/2") -> """{"artists":[]}"""
                path.endsWith("/top-recordings-for-artist/wrong") -> top("Else" to 5)
                path.endsWith("/top-recordings-for-artist/orla") -> top("One" to 900, "New" to 700, "Two" to 90)
                path.endsWith("/top-recordings-for-artist/pike") -> top("Third" to 50)
                path.endsWith("/top-recordings-for-artist/near") -> top("Close By" to 4000)
                path.endsWith("/lb-radio/artist/orla") -> """{"orla":[{"similar_artist_name":"Orla Finch"}],"near":[{"similar_artist_name":"The Nears"}]}"""
                else -> null
            }
            val status = if (busy) 503 else if (refused && path != "/1/validate-token") 401 else if (body == null) 404 else 200
            if (status == 200) {
                val zip = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(body!!.toByteArray()) } }.toByteArray()
                ex.responseHeaders.add("Content-Encoding", "gzip")
                ex.sendResponseHeaders(200, zip.size.toLong()); ex.responseBody.write(zip)
            } else ex.sendResponseHeaders(status, -1)
            ex.close()
        }
        start()
    }
    private var time = System.currentTimeMillis()

    private fun clean() { listOf("music.json", "music-files.json", "music-popularity.json").forEach { File(AppFiles.dir, it).delete() }; folder.deleteRecursively() }
    private fun list(vararg songs: Pair<String, String>) = File(AppFiles.dir, "music-files.json").writeText(songs.joinToString(",", """{"files":[""", "]}") { (t, a) ->
        """{"folder":"${folder.path.replace("\\", "\\\\")}","path":"$t.mp3","bytes":1,"modifiedAt":1,"durationMs":200000,"tags":{"title":"$t","artist":"$a"},"addedAt":1}"""
    })

    @BeforeTest
    fun before() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        clean()
        folder.mkdirs()
        Prefs.change { it.copy(musicFolders = listOf(folder.path), songFame = true, listenBrainz = CODE) }
        list("One (2011 Remaster)" to "Orla Finch feat. Tom", "Two" to "Orla Finch", "Rare" to "Orla Finch", "Third" to "Pike", "Lost" to "Nobody Known")
    }

    @AfterTest
    fun after() { server.stop(0); clean(); Prefs.change { it.copy(musicFolders = emptyList(), listenBrainz = "") } }

    private fun fame(m: Music) = "http://127.0.0.1:${server.address.port}".let { at ->
        SongFame(m, at, at, restMs = 0, appleRestMs = 0, now = { time }).also { f ->
            f.apple = { url -> """{"results":[{"trackName":"${if ("New" in url) "New" else "x"}","artistName":"Orla Finch","previewUrl":"https://x/a.m4a","trackViewUrl":"https://x/a"}]}""" }
        }
    }
    private fun SongFame.all() { while (step()) { /* on */ } }
    private fun Music.song(title: String) = data.value.songs.first { it.title.startsWith(title) }

    @Test
    fun looksUpEachArtistOnceAndSuggests() {
        val m = Music()
        m.star(mapOf(m.song("Two").id to 5))
        val f = fame(m)
        f.all()
        assertTrue("Orla" in asked.first(), "the ones that are liked go first")
        assertEquals(900 to 1, m.song("One").let { it.listeners to it.rank })
        assertEquals(90 to 3, m.song("Two").let { it.listeners to it.rank })
        assertEquals(50, m.song("Third").listeners)
        assertNull(m.song("Rare").listeners)
        assertNull(m.song("Lost").popularity)
        assertEquals(mapOf("New" to "You gave Two 5 stars", "Close By" to "Fans of Orla Finch play this a lot"), f.news.value.associate { it.title to it.why })
        assertEquals("https://x/a.m4a", f.news.value.first { it.title == "New" }.preview)
        assertNull(f.news.value.first { it.title == "Close By" }.preview)
        assertEquals(3 to 3, f.state.value.let { it.done to it.of })

        // It's kept, and not asked for again.
        val n = asked.size
        val again = Music()
        val later = fame(again)
        assertEquals(900, again.song("One").listeners)
        later.all()
        assertEquals(n, asked.size)
        assertEquals(2, later.news.value.size)

        later.want(later.news.value.first { it.title == "New" }, true)
        later.want(later.news.value.first { it.title == "Close By" }, false)
        assertTrue(later.news.value.isEmpty())
        assertEquals(listOf(true, false), Music().data.value.wants.values.map { it.want })
    }

    @Test
    fun aNewSongAsksForItsArtistAgain() {
        fame(Music()).all()
        val n = asked.size
        list("Two" to "Orla Finch", "New" to "Orla Finch", "Third" to "Pike")
        val m = Music()
        fame(m).all()
        assertEquals(700, m.song("New").listeners)
        assertTrue(asked.drop(n).none { "Pike" in it || "pike" in it })
    }

    @Test
    fun waitsWhenTheyAreBusyAndWhenItsOff() {
        val m = Music()
        val f = fame(m)
        busy = true
        kotlin.test.assertFailsWith<IOException> { f.step() }
        assertFalse(f.step())
        assertEquals(1, asked.size)
        assertEquals("MusicBrainz asks to wait a while", f.state.value.problem)
        busy = false
        time += 61_000
        f.all()
        assertEquals(900, m.song("One").listeners)
        assertNull(f.state.value.problem)
        val n = asked.size
        Prefs.change { it.copy(songFame = false) }
        time += 100 * 86_400_000L
        assertFalse(f.step())
        assertEquals(n, asked.size)
    }

    @Test
    fun asksNothingWithoutACodeThatWorks() {
        Prefs.change { it.copy(listenBrainz = "") }
        val m = Music()
        val f = fame(m)
        assertFalse(f.step())
        assertTrue(asked.isEmpty() && f.state.value.needsCode)
        assertTrue(f.useCode("no code!")!!.startsWith("That doesn't look"))
        assertTrue(f.useCode("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")!!.startsWith("ListenBrainz doesn't know"))
        assertEquals("", Prefs.value.listenBrainz)
        assertNull(f.useCode(" $CODE "))
        f.all()
        assertEquals(900, m.song("One").listeners)
        assertFalse(f.state.value.needsCode)
        // It was made anew on their page: what's known stays, and it asks for the new one.
        expired = true
        time += 100 * 86_400_000L
        kotlin.test.assertFailsWith<IOException> { f.all() }
        val n = asked.size
        time += 86_400_000L
        assertFalse(f.step())
        assertTrue(f.state.value.needsCode && f.state.value.problem != null)
        assertEquals(n, asked.size)
        assertEquals(900, m.song("One").listeners)
    }

    private companion object { const val CODE = "12345678-1234-1234-1234-123456789012" }
}
