package app.podcastplayer.core

import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.playback.PlayerShelf
import app.podcastplayer.core.playback.ShelfButton
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutoChaptersTest {
    /** One 10-second line of [words] words, every 10 seconds, for [minutes] minutes. */
    private fun lines(minutes: Int, words: Int = 25) = (0 until minutes * 6).map { i ->
        TranscriptSegment(i * 10_000L, i * 10_000L + 10_000, List(words) { "word$i" }.joinToString(" "))
    }

    @Test
    fun hourLongEpisodeSplitsIntoFiveMinuteChapters() {
        val chunks = AutoChapters.chunks(lines(60, words = 5), durationMs = 3_600_000)
        assertEquals(12, chunks.size)
        assertEquals(0, chunks.first().startMs)
        assertEquals(300_000, chunks[1].startMs)
        assertTrue(chunks.none { it.ad })
    }

    @Test
    fun longChunksStopAtTheWordLimit() {
        val chunks = AutoChapters.chunks(lines(10, words = 100))
        assertTrue(chunks.size > 2)
        assertTrue(chunks.all { it.text.split(' ').size <= AutoChapters.MAX_WORDS })
    }

    @Test
    fun adsBecomeTheirOwnChunks() {
        val ad = AdSegment(120_000, 180_000, "transcript", 0.9f)
        val chunks = AutoChapters.chunks(lines(20, words = 10), listOf(ad))
        val adChunk = chunks.single { it.ad }
        assertEquals(120_000, adChunk.startMs)
        assertEquals(0, chunks.first().startMs)
        assertTrue(chunks.indexOf(adChunk) == 1)
        assertEquals(180_000, chunks[2].startMs)
    }

    @Test
    fun untimedOrEmptyTranscriptsGiveNothing() {
        assertEquals(emptyList(), AutoChapters.chunks(listOf(TranscriptSegment(-1, -1, "hello"))))
        assertEquals(emptyList(), AutoChapters.chunks(emptyList()))
    }

    @Test
    fun shortTailFoldsIntoThePreviousChapter() {
        val l = lines(5, words = 20) + TranscriptSegment(300_000, 305_000, "Thanks for listening.")
        val chunks = AutoChapters.chunks(l, durationMs = 305_000)
        assertEquals(1, chunks.size)
        assertTrue(chunks[0].text.endsWith("Thanks for listening."))
    }

    @Test
    fun titlesAreTidied() {
        assertEquals("The guests discuss inflation", AutoChapters.title("* The guests discuss inflation.\n"))
        val long = AutoChapters.title("- " + "word ".repeat(40), maxChars = 30)
        assertTrue(long.endsWith("…") && long.length <= 31)
    }

    @Test
    fun chaptersRoundTrip() {
        val c = listOf(AutoChapter(0, "Intro"), AutoChapter(60_000, "Ad break", ad = true))
        assertEquals(c, AutoChapters.decode(AutoChapters.encode(c)))
        assertEquals(emptyList(), AutoChapters.decode("not json"))
        assertEquals("Intro.", AutoChapters.summaryInput(c))
    }

    @Test
    fun shelfParsesFormatsAndReorders() {
        assertEquals(PlayerShelf.defaults, PlayerShelf.parse(null))
        assertEquals(emptyList(), PlayerShelf.parse(""))
        val s = PlayerShelf.parse("star,nonsense,speed,star")
        assertEquals(listOf(ShelfButton.STAR, ShelfButton.SPEED), s)
        assertEquals("speed,star", PlayerShelf.format(PlayerShelf.move(s, ShelfButton.SPEED, up = true)))
        assertEquals(s, PlayerShelf.move(s, ShelfButton.STAR, up = true))
        val full = ShelfButton.entries.take(PlayerShelf.MAX)
        assertEquals(full, PlayerShelf.toggle(full, ShelfButton.SHARE))
        assertEquals(full - ShelfButton.SPEED, PlayerShelf.toggle(full, ShelfButton.SPEED))
    }
}
