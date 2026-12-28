package app.podcastplayer.pc

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Finding, fetching and checking new versions, against a stand-in for GitHub. */
class UpdatesTest {
    private val dir = Files.createTempDirectory("updates").toFile()
    private val tools = "0123456789abcdef"
    private val zip = zip("PodcastPlayer/PodcastPlayer.exe" to "new", "PodcastPlayer\\runtime\\release" to "java", "PodcastPlayer/app/a.jar" to "x".repeat(400_000))
    private var served = zip
    private var cutAt = 0
    private val asked = ArrayList<String?>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")
            asked += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (cutAt > 0 && from == 0) {
                // Says the whole size, sends a part, and hangs up.
                x.sendResponseHeaders(200, served.size.toLong())
                runCatching { x.responseBody.write(served, 0, cutAt); x.responseBody.flush() }
                x.close()
            } else {
                x.sendResponseHeaders(if (from > 0) 206 else 200, (served.size - from).toLong())
                runCatching { x.responseBody.use { it.write(served, from, served.size - from) } }
            }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val source = ReleaseSource(base)
    private val sha = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }

    @AfterTest fun stop() { server.stop(0); dir.deleteRecursively() }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z -> z.setLevel(0); for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun asset(name: String, version: String, digest: String? = "sha256:$sha", from: String = "$base/Nichevo/PodcastPlayer/releases/download") =
        """{"name":"$name","size":${zip.size},"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"$from/v$version/$name"}"""

    private fun release(version: String, extra: String = "", tag: String = "v$version", body: String = "What's new\\nMore", assets: String = asset("PodcastPlayer-$version-windows.zip", version) + "," + asset("PodcastPlayer-$version-tools-$tools.zip", version)) =
        """{"tag_name":"$tag","body":"$body","published_at":"2026-12-29T00:00:00Z"$extra,"assets":[$assets]}"""

    @Test fun readsTheList() {
        val list = Updates.read(
            "[" + listOf(
                release("1.9.0"), release("1.10.0"), release("1.0.88", body = "\\r\\n  Fixes  \\r\\n"), release("2.0.0", extra = ",\"draft\":true"), release("2.0.1", extra = ",\"prerelease\":true"),
                release("2.0.2", tag = "phone-2"), release("2.0.3", assets = ""), release("2.0.4", assets = asset("PodcastPlayer-2.0.4-windows.zip", "2.0.4", digest = null)),
                release("2.0.5", assets = asset("PodcastPlayer-2.0.5-windows.zip", "2.0.5", from = "https://example.com")),
            ).joinToString(",") + "]", source,
        )
        assertEquals(listOf("1.10.0", "1.9.0", "1.0.88"), list.map { it.version })
        assertEquals(listOf("What's new", "Fixes"), list.map { it.what }.distinct())
        assertTrue(list[0].fileFor("fedcba9876543210")!!.whole); assertTrue(list[0].fileFor(null)!!.whole); assertFalse(list[0].fileFor(tools)!!.whole)
    }

    @Test fun onlyAStandInOnThisPc() {
        assertTrue(ReleaseSource("http://127.0.0.1:80").testing)
        for (bad in listOf("http://127.0.0.1:80/x", "http://127.0.0.1.example.com:80", "https://example.com", "")) {
            val s = ReleaseSource(bad)
            assertFalse(s.testing); assertTrue(s.list.startsWith("https://api.github.com/repos/"))
        }
        assertFalse(ReleaseSource(null).ours("https://github.com/someone/else/releases/download/v1/a.zip"))
        assertTrue(ReleaseSource(null).ours("https://github.com/nichevo/podcastplayer/releases/download/v1.0.0/a.zip"))
    }

    private fun file(digest: String = sha) = ReleaseFile("a-windows.zip", "$base/a.zip", zip.size.toLong(), digest)

    @Test fun oneChangedByteIsRefused() {
        served = zip.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        assertFailsWith<Updates.Refused> { Updates.download(file(), File(dir, "u.zip"), 1) }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun carriesOnWhereItWasCutOff() {
        cutAt = 100_000
        val dest = File(dir, "u.zip")
        Updates.download(file(), dest, 1)
        assertTrue(dest.readBytes().contentEquals(zip)); assertEquals(1, dir.listFiles()!!.size)
        assertEquals(2, asked.size); assertNull(asked[0]); assertTrue(asked[1]!!.startsWith("bytes="))
    }

    @Test fun nothingGetsOutOfItsFolder() {
        val bad = File(dir, "bad.zip").apply { writeBytes(zip("PodcastPlayer/../../../evil.txt" to "x")) }
        assertFailsWith<Updates.Refused> { Updates.unpack(bad, File(dir, "app-new")) }
    }

    private fun installed(): Installed {
        val app = File(dir, "PodcastPlayer").apply { mkdirs() }
        File(app, "PodcastPlayer.exe").writeText("old"); File(app, "tools").mkdirs(); File(app, "tools/version.txt").writeText(tools + "\r\n")
        return Installed(app, "PodcastPlayer.exe")
    }

    private fun updater(version: String = "1.0.5", fetch: () -> List<Release>) = Updater(File(dir, "data").apply { mkdirs() }, version, installed(), source) { fetch() }

    private val offered = listOf(Release("1.0.6", "New things", "", listOf(file().copy(name = "x-tools-$tools.zip"), file())))

    /** Runs an update to its end, which here is always a failure: there's no PowerShell to start, or it's stopped before. */
    private fun run(u: Updater, save: () -> Unit) {
        u.update(save) {}
        val done = CountDownLatch(1)
        Thread { while (u.ui.value.step != null || u.ui.value.problem == null) Thread.sleep(20); done.countDown() }.start()
        assertTrue(done.await(20, TimeUnit.SECONDS))
    }

    @Test fun aFailedSaveStopsIt() {
        val u = updater { offered }
        File(dir, "data/library.json").writeText("mine")
        run(u) { throw java.io.IOException("The drive is full") }
        assertTrue("nothing was changed" in u.ui.value.problem!! && "The drive is full" in u.ui.value.problem!!)
        assertEquals("old", File(dir, "PodcastPlayer/PodcastPlayer.exe").readText())
        assertFalse(File(dir, "PodcastPlayer-new").exists()); assertEquals(0, File(dir, "data/updates").listFiles().orEmpty().size)
    }

    @Test fun unpacksBesideTheAppAndBacksUp() {
        val u = updater { offered }
        val new = u.prepare(installed(), offered[0].fileFor(tools)!!)
        assertEquals("new", File(new, "PodcastPlayer.exe").readText()); assertEquals("java", File(new, "runtime/release").readText())
        File(dir, "data/library.json").writeText("mine")
        for (i in 1..5) { u.backUp("1.0.$i"); Thread.sleep(15) }
        assertEquals(setOf("before-1.0.3", "before-1.0.4", "before-1.0.5"), File(dir, "data/update-backups").list()!!.toSet())
        assertEquals("mine", File(dir, "data/update-backups/before-1.0.5/library.json").readText())
    }

    @Test fun aNewVersionIsNoticedOnce() {
        assertFalse(updater("1.0.5") { offered }.ui.value.justUpdated)
        val u = updater("1.0.6") { offered }
        assertTrue(u.ui.value.justUpdated); assertEquals("1.0.5", u.ui.value.previous)
        assertFalse(updater("1.0.6") { offered }.ui.value.justUpdated)
        assertTrue(u.look()); assertNull(u.ui.value.next); assertEquals(listOf("1.0.6"), u.ui.value.brought.map { it.version })
    }

    @Test fun beingOfflineIsOnlyToldWhenAsked() {
        val u = updater { throw java.net.ConnectException() }
        assertTrue(u.due(System.currentTimeMillis()))
        assertFalse(u.look(asked = false)); assertNull(u.ui.value.problem); assertFalse(u.due(System.currentTimeMillis()))
        assertFalse(u.look()); assertTrue("can't be reached" in u.ui.value.problem!!)
    }

    @Test fun aFailedSwapIsTold() {
        File(dir, "data/updates").mkdirs(); File(dir, "data/updates/result.txt").writeText("The new version did not start.")
        assertTrue("still the version from before" in updater { offered }.ui.value.problem!!)
        assertNull(updater { offered }.ui.value.problem)
    }
}
