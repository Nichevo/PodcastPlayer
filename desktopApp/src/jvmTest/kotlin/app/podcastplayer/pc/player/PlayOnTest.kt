package app.podcastplayer.pc.player

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Playing on HomePods, with a pretend sender that talks like the real one. No HomePod is needed, or touched. */
class PlayOnTest {
    private class Pretend(val refuse: Boolean = false) {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var stream = 0L
        @Volatile var got = 0L
        @Volatile var heard = 0L
        @Volatile var state = "waiting"
        @Volatile var ended = false
        val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = pool
            createContext("/") { x -> runCatching { answer(x) } }
            start()
        }
        val link = SenderLink(server.address.port, "secret", { !ended }, { ended = true })

        private fun HttpExchange.say(code: Int, text: String) { val b = text.toByteArray(); sendResponseHeaders(code, b.size.toLong()); responseBody.use { it.write(b) } }
        private fun status() = """{"state":"$state","stream":$stream,"frames_received":$got,"frames_heard":$heard,"devices":[{"name":"A","connected":true,"volume":58},{"name":"B","connected":true,"volume":null}]}"""

        private fun answer(x: HttpExchange) {
            if (x.requestHeaders.getFirst("X-HomePod-Sender") != "secret") return x.say(403, """{"error":"no","code":"token"}""")
            val path = x.requestURI.path
            if (path == "/v1/pcm") {
                val mine = x.requestURI.query.substringAfter("stream=").toLong()
                val buf = ByteArray(8192)
                // A read can end part-way through a frame.
                var bytes = 0L
                while (mine == stream) { val n = x.requestBody.read(buf); if (n < 0) break; bytes += n; if (mine == stream) got = bytes / 4 }
                return x.say(200, status())
            }
            val body = x.requestBody.readBytes().decodeToString()
            if (path != "/v1/status") calls += (path.removePrefix("/v1/") + " " + body).trim()
            when (path) {
                "/v1/play" -> {
                    if (refuse) return x.say(409, """{"error":"HomePod B refused","code":"refused"}""")
                    stream++; got = 0; heard = 0; state = "waiting"
                }
                "/v1/flush" -> { stream++; got = 0; heard = 0; state = "waiting" }
                "/v1/drain" -> {
                    val want = (Json.parseToJsonElement(body) as JsonObject)["frames"]!!.jsonPrimitive.long
                    while (got < want) Thread.sleep(5)
                    heard = want; state = "ended"
                    return x.say(200, status().dropLast(1) + ""","drained":true}""")
                }
                "/v1/devices" -> return x.say(200, """{"devices":[{"name":"B","model":"m","homepod":true},{"name":"TV","model":"t","homepod":false},{"name":"A","model":"m","homepod":true}]}""")
            }
            x.say(200, status())
        }
    }

    private val started = CopyOnWriteArrayList<List<String>>()
    private var pretend = Pretend()
    private val homePods = HomePods({ null }) { allow -> started += allow; pretend.also { it.ended = false }.link }
    private val on = PlayOn(homePods, listOf("A", "B"))

    @AfterTest fun stop() { homePods.close(); pretend.server.stop(0) }

    private fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 5_000_000_000; while (!ok()) { assertTrue(System.nanoTime() < end, what); Thread.sleep(10) } }
    private fun second() = ByteArray(AudioEngine.RATE * 4)
    private fun devices(call: String) = Json.parseToJsonElement(call.removePrefix("play ")).jsonObject["devices"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }

    @Test fun nothingIsStartedBeforeAHomePodIsPicked() {
        assertEquals(emptyList(), on.state.value.chosen)
        assertTrue(started.isEmpty())
    }

    @Test fun allOfThemPlayAsOneAndThePlaceIsWhatWasHeard() {
        on.choose(listOf("A", "B"))
        assertTrue(pretend.calls.isEmpty(), "picking alone doesn't connect")
        val out = on.open(1_000)
        assertEquals(listOf("A", "B"), devices(pretend.calls.first()))
        out.write(second(), 0, second().size)
        until("the sound arrives") { pretend.got == AudioEngine.RATE.toLong() }
        assertEquals(0, out.frames, "sent isn't heard")
        pretend.heard = 10_000; pretend.state = "paused"
        until("the place follows") { out.frames == 10_000L }
        out.drain()
        assertEquals(AudioEngine.RATE.toLong(), out.frames)
        until("the loudness is known") { on.state.value.volumes == mapOf("A" to 58) }
    }

    /** The real sender says so 1.5 seconds before it's heard. */
    @Test fun playingIsNotHeardYet() {
        on.choose(listOf("A"))
        val out = on.open(1_000)
        out.write(second(), 0, second().size)
        pretend.state = "playing"
        repeat(40) { assertEquals(0, out.frames); Thread.sleep(10) }
        pretend.heard = 5_000
        until("it's heard") { out.frames >= 5_000L }
    }

    @Test fun itWaitsWhenEnoughIsOnItsWay() {
        on.choose(listOf("A"))
        val out = on.open(1_000)
        var seconds = 0
        val writer = thread(isDaemon = true) { runCatching { repeat(20) { out.write(second(), 0, second().size); seconds++ } } }
        Thread.sleep(700)
        assertTrue(seconds in 4..6, "$seconds seconds were sent ahead")
        out.close()
        writer.join(2_000); assertFalse(writer.isAlive, "closing ends the waiting")
        until("silence") { "flush {}" in pretend.calls }
    }

    @Test fun closingLateDoesNotStopWhatCameAfter() {
        on.choose(listOf("A"))
        val first = on.open(1_000)
        val second = on.open(1_000)
        first.close()
        second.write(second(), 0, 4_000)
        until("the second one plays on") { pretend.got == 1_000L }
        assertTrue(pretend.calls.none { it.startsWith("flush") })
    }

    @Test fun aSenderThatRefusesSaysWhy() {
        pretend.server.stop(0)
        pretend = Pretend(refuse = true)
        on.choose(listOf("A", "B"))
        assertEquals("Couldn't play on the HomePods: HomePod B refused", assertFailsWith<NoSpeaker> { on.open(1_000) }.message)
    }

    @Test fun speakersThatAreLostEndIt() {
        on.choose(listOf("A"))
        val out = on.open(1_000)
        pretend.stream += 5
        until("it's noticed") { out.problem != null }
        assertFailsWith<IOException> { out.write(second(), 0, 4) }
    }

    @Test fun backToThisPcMovesThePlayersFirstAndThenLetsGo() {
        on.choose(listOf("A"))
        val out = on.open(1_000)
        on.onChange { out.close() }
        on.volume("A", 20)
        on.choose(emptyList())
        until("they're free") { pretend.calls.lastOrNull() == "stop {}" }
        assertEquals(listOf("play", "volume", "flush", "stop"), pretend.calls.map { it.substringBefore(' ') })
        assertTrue(on.state.value.volumes.isEmpty())
    }

    @Test fun oneSliderMovesThemTogetherAndKeepsTheirBalance() {
        on.choose(listOf("A", "B"))
        on.volume(0.9f)
        assertTrue(on.state.value.volumes.isEmpty(), "not before it's known how loud they are")
        on.open(1_000)
        until("connected") { on.state.value.volumes.isNotEmpty() }
        on.volume("A", 40); on.volume("B", 20)
        on.volume(0.6f)
        assertEquals(mapOf("A" to 60, "B" to 30), on.state.value.volumes)
        on.mute()
        assertEquals(0f, on.state.value.loudest(1f))
        on.mute()
        assertEquals(mapOf("A" to 60, "B" to 30), on.state.value.volumes)
        until("they're told") { pretend.calls.filter { it.startsWith("volume") }.takeLast(2).toSet() == setOf("""volume {"device":"A","volume":60}""", """volume {"device":"B","volume":30}""") }
    }

    @Test fun thePcsLoudnessGoesAlongWhenItPlaysToo() {
        try {
            PcVolume.set(0.8f)
            on.choose(listOf("A"), withPc = true)
            on.volume("A", 40)
            on.volume(0.4f)
            assertEquals(mapOf("A" to 20), on.state.value.volumes)
            assertEquals(0.4f, PcVolume.level.value.at, 0.01f)
            // Only this PC again: it can be picked, and is then as loud as it was made.
            on.choose(emptyList())
            assertFalse(on.state.value.withPc)
        } finally { PcVolume.set(1f) }
    }

    @Test fun onlyHomePodsAreFoundAndTheyAreRemembered() {
        var kept = emptyList<String>()
        val fresh = PlayOn(homePods, remember = { kept = it })
        fresh.look()
        until("found") { kept.isNotEmpty() }
        assertEquals(listOf("A", "B"), kept)
        assertEquals(kept, fresh.state.value.homePods)
        // One that the sender wasn't started for needs it to start again.
        fresh.choose(listOf("B")); fresh.open(1_000).close()
        assertEquals(listOf(emptyList(), listOf("A", "B")), started.map { it.sorted() })
    }
}
