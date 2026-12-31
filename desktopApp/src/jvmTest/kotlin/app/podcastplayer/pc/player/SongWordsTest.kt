package app.podcastplayer.pc.player

import app.podcastplayer.core.music.Lyrics
import app.podcastplayer.core.music.LyricsFrom
import app.podcastplayer.pc.AppFiles
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lyrics are asked for once and kept, against a stand-in for LRCLIB. */
class SongWordsTest {
    private val folder get() = File(AppFiles.dir, "words-music")
    private val asked = ArrayList<String>()
    private var status = 200
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api/") { ex ->
            val q = URLDecoder.decode(ex.requestURI.rawQuery, "UTF-8")
            synchronized(asked) { asked += ex.requestURI.path + " " + q }
            fun hit(title: String, words: String) = """{"id":1,"trackName":"$title","artistName":"Orla Finch","duration":200,$words}"""
            val body = when {
                "track_name=One&" in q -> hit("One", """"plainLyrics":"a","syncedLyrics":"[00:01.00]a"""")
                "track_name=Hum&" in q -> hit("Hum", """"instrumental":true""")
                "track_name=Live&" in q && ex.requestURI.path == "/api/search" -> "[" + hit("Live", """"plainLyrics":"a\nb"""") + "]"
                ex.requestURI.path == "/api/search" -> "[]"
                else -> null
            }
            val code = if (status != 200) status else if (body == null) 404 else 200
            if (code == 429) ex.responseHeaders.add("Retry-After", "30")
            val bytes = body.orEmpty().toByteArray()
            if (code == 200) { ex.sendResponseHeaders(200, bytes.size.toLong()); ex.responseBody.write(bytes) } else ex.sendResponseHeaders(code, -1)
            ex.close()
        }
        start()
    }
    private var time = 1_000_000_000_000L

    private fun clean() { listOf("music.json", "music-files.json", "music-lyrics.json").forEach { File(AppFiles.dir, it).delete() }; AppFiles.musicLyrics.deleteRecursively(); folder.deleteRecursively() }

    @BeforeTest
    fun before() {
        assertTrue("build" in AppFiles.dir.path, "not in the real folder: ${AppFiles.dir}")
        clean()
        folder.mkdirs()
        Prefs.change { it.copy(musicFolders = listOf(folder.path), lyrics = true) }
        File(AppFiles.dir, "music-files.json").writeText(listOf("One", "Hum", "Live (2011 Remaster)", "Nothing").joinToString(",", """{"files":[""", "]}") { t ->
            """{"folder":"${folder.path.replace("\\", "\\\\")}","path":"$t.mp3","bytes":1,"modifiedAt":1,"durationMs":200000,"tags":{"title":"$t","artist":"Orla Finch"},"addedAt":1}"""
        })
    }

    @AfterTest
    fun after() { server.stop(0); clean(); Prefs.change { it.copy(musicFolders = emptyList()) } }

    private fun words(m: Music) = SongWords(m, "http://127.0.0.1:${server.address.port}", restMs = 0) { time }
    private fun SongWords.all() { while (step()) { /* on */ } }
    private fun Music.id(title: String) = data.value.songs.first { it.title.startsWith(title) }.id

    @Test
    fun eachIsAskedForOnce() {
        val m = Music()
        val w = words(m)
        w.playing = { m.id("Nothing") }
        w.all()
        assertTrue("Nothing" in asked.first(), "what's playing goes first")
        assertEquals("[00:01.00]a", w.of(m.id("One"))?.text)
        assertTrue(w.state.value.known.getValue(m.id("Hum")).instrumental)
        assertEquals("a\nb", w.of(m.id("Live"))?.text)
        assertNull(w.of(m.id("Nothing")))
        assertEquals(setOf(m.id("One"), m.id("Live")), w.ready(m.data.value.byId.keys).keys)
        val n = asked.size
        val later = words(m)
        later.all()
        assertEquals(n, asked.size)
        assertEquals(LyricsFrom.LRCLIB, later.of(m.id("One"))?.from)
        // Months later, only the ones that aren't there yet, or don't follow the music.
        time += 91 * 86_400_000L
        later.all()
        assertTrue(asked.drop(n).none { "=One&" in it || "=Hum&" in it } && asked.size > n)
    }

    @Test
    fun byHandStays() {
        val m = Music()
        val w = words(m)
        w.choose(m.id("One"), Lyrics.of("mine", LyricsFrom.PASTED))
        w.choose(m.id("Live"), null)
        w.all()
        assertEquals("mine", w.of(m.id("One"))?.text)
        assertNull(w.of(m.id("Live")))
        w.again(m.data.value.byId.getValue(m.id("One")))
        assertEquals("[00:01.00]a", w.of(m.id("One"))?.text)
        w.moved(mapOf(m.id("One") to "0123456789abcdef"))
        assertNull(w.of(m.id("One")))
        assertEquals("[00:01.00]a", w.of("0123456789abcdef")?.text)
    }

    @Test
    fun waitsWhenItsToldTo() {
        val m = Music()
        val w = words(m)
        status = 429
        w.all()
        assertEquals(1, asked.size)
        time += 29_000
        w.all()
        assertEquals(1, asked.size)
        status = 200
        time += 2_000
        w.all()
        assertEquals("[00:01.00]a", w.of(m.id("One"))?.text)
        assertNull(w.state.value.problem)
    }

    @Test
    fun offAsksNothing() {
        Prefs.change { it.copy(lyrics = false) }
        words(Music()).all()
        assertTrue(asked.isEmpty())
    }
}
