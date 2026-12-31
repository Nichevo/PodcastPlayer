package app.podcastplayer.pc.player

import app.podcastplayer.core.export.TranscriptFiles
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.pc.PcSegment
import app.podcastplayer.core.stats.EpisodeInfo
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.util.ZoneOffsets
import app.podcastplayer.pc.AppFiles
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpokenTest {
    private val said = listOf(
        "The Lighthouse keeper's lamp went out.", "Nobody saw it until morning.", "A second lamp was brought by boat.", "They named the boat after her.",
    ).mapIndexed { i, t -> TranscriptSegment(i * 10_000L, i * 10_000L + 10_000, t) }

    private fun hits(q: String) = Spoken.hits(said, Spoken.words(q)).map { it.startMs / 10_000 }

    @BeforeTest fun empty() = listOf(AppFiles.results, AppFiles.phoneTranscripts, AppFiles.feedTranscripts, Spoken.texts).forEach { d -> d.listFiles().orEmpty().forEach { it.delete() } }

    @Test fun findsWordsInALineOrTwoThatFollow() {
        assertEquals(listOf(0L, 2L), hits("lamp"))
        assertEquals(listOf(0L), hits("LAMP keeper’s"))
        // One word in each of two lines, once.
        assertEquals(listOf(0L), hits("lamp morning"))
        assertEquals(emptyList(), hits("keeper named"))
        // The start of a word is enough, the middle isn't.
        assertEquals(listOf(0L), hits("light"))
        assertEquals(emptyList(), hits("house"))
        assertEquals(listOf(2L), hits("\"second lamp\""))
        assertEquals(emptyList(), hits("\"lamp second\""))
    }

    @Test fun marksWhatWasFound() {
        val text = said[0].text
        assertEquals(listOf("Light", "lamp"), Spoken.marks(text, Spoken.words("light lamp")).map { text.substring(it) })
    }

    @Test fun looksInEveryKindOfTranscriptOnce() {
        val key = PcFiles.key("feed", "a")
        val mine = SyncEpisode(key, "feed", "a", "Lamps", "Harbour Talk", publishedAt = 50)
        val segments = said.map { PcSegment(it.startMs, it.endMs, it.text) }
        File(AppFiles.results, "$key.json").writeText(PcResult(key = key, feedUrl = "feed", guid = "a", audioBytes = 1, model = "m", createdAt = 1, segments = segments).toJson())
        // The same episode as the phone wrote it down, and one that only the phone's history knows.
        fun text(info: EpisodeInfo) = TranscriptFiles.text(info, said + TranscriptSegment(3_725_000, 3_726_000, "The last lamp"), TranscriptSource.ON_DEVICE, null, ZoneOffsets { 0 }, audioUrl = "http://x/b.mp3")
        val old = EpisodeInfo(2, 1, "Harbour Talk", "Old lamps", publishedAt = 90, guid = "b", feedUrl = "feed")
        File(Spoken.texts, "1.txt").writeText(text(EpisodeInfo(1, 1, "Harbour Talk", "Lamps", guid = "a", feedUrl = "feed")))
        File(Spoken.texts, "2.txt").writeText(text(old))
        File(Spoken.texts, "3.txt").writeText(text(EpisodeInfo(3, 1, "Gone Show", "Gone")))
        File(AppFiles.feedTranscripts, "none.json").writeText("[]")
        val known = Known(mapOf(key to mine), listOf(old), emptyList()) { null }
        val found = Spoken.find("lamp", known)!!
        assertEquals(listOf("Old lamps", "Lamps", "Gone"), found.episodes.map { it.episode.title })
        assertEquals(listOf(false, false, true), found.episodes.map { it.lost })
        assertEquals(3_725_000, found.episodes[0].hits.last().startMs)
        assertEquals(3, found.looked)
        assertEquals("b", found.episodes[0].episode.guid)
        assertEquals(5, Spoken.lines(found.episodes[0].episode.key).size)
        assertEquals(listOf("Lamps"), Spoken.find("lamp", known, setOf(key))!!.episodes.map { it.episode.title })
        assertNull(Spoken.find("lamp", known) { true })
    }

    @Test fun aClipIsWhatWasJustSaid() {
        val e = SyncEpisode("k", "f", "g", "T", durationMs = 40_000)
        val d = ClipDraft.just(e, 34_000, said)
        assertEquals(10_000L..40_000L, d.from..d.to)
        assertEquals("Nobody saw it until morning. A second lamp was brought by boat. They named the boat after her.", d.text)
        // The line that has only just begun isn't in it.
        assertEquals(30_000, ClipDraft.just(e, 30_500, said).to)
        // Without a transcript: the last half minute.
        assertEquals(4_000L..34_000L, ClipDraft.just(e, 34_000, emptyList()).let { it.from..it.to })
        assertEquals("A second lamp was brought by boat.", d.start(19_000).end(31_000).text)
        assertTrue(d.start(39_900).let { it.to - it.from } >= 1000)
        assertEquals(40_000, d.end(99_000).to)
    }

    @Test fun starsAndClipsGoToThePhoneAndBack() {
        val f = File.createTempFile("marks", ".json").apply { delete() }
        val store = MarkStore(f)
        val e = SyncEpisode("k", "f", "g", "T", "Show", audioUrl = "http://x")
        val dropbox = HashMap<String, String>()
        var writes = 0
        fun go(s: MarkStore) = s.exchange(dropbox::get) { p, t -> dropbox[p] = t; writes++ }
        go(store); assertEquals(0, writes)
        store.star(e, 4)
        val c = store.save(e, 1_000L..9_000L, "words", " ")
        assertNull(c.clip.note)
        go(store); go(store); assertEquals(1, writes)
        // The phone takes the star off and writes a note.
        val there = app.podcastplayer.core.sync.Marks.parse(dropbox.values.single())!!
        val later = System.currentTimeMillis() + 60_000
        dropbox["sync/marks-phone.json"] = there.copy(stars = there.stars.mapValues { it.value.copy(stars = 0, at = later) }, clips = there.clips.mapValues { it.value.copy(clip = it.value.clip.copy(note = "n"), at = later) }).toJson()
        go(store)
        assertEquals(0, store.data.value.of(e.copy(favourite = true)))
        assertEquals("n", store.data.value.kept.single().clip.note)
        // Deleted here, though the phone's clock is ahead.
        store.delete(c.id)
        val again = MarkStore(f); go(again)
        assertTrue(again.data.value.kept.isEmpty())
        again.bringBack(c.id); assertEquals(1, again.data.value.kept.size)
    }

    @Test fun manyTranscriptsAreQuick() {
        val line = "and then we talked about the weather and what it does to boats for a while "
        val segments = (0 until 900).map { PcSegment(it * 4_000L, it * 4_000L + 4_000, line + it) }
        repeat(300) { i -> File(AppFiles.results, "k$i.json").writeText(PcResult(key = "k$i", feedUrl = "f", guid = "$i", audioBytes = 1, model = "m", createdAt = 1, segments = if (i % 50 == 0) segments + PcSegment(9_000_000, 9_000_100, "a rare heron") else segments).toJson()) }
        val began = System.currentTimeMillis()
        val found = Spoken.find("heron", Known(emptyMap(), emptyList(), emptyList()) { null })!!
        println("300 transcripts of an hour: ${System.currentTimeMillis() - began} ms")
        assertEquals(6, found.places)
    }
}
