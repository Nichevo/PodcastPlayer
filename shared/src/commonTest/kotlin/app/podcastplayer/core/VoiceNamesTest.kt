package app.podcastplayer.core

import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.audio.EpisodeClues
import app.podcastplayer.core.audio.EpisodeVoices
import app.podcastplayer.core.audio.NameSource
import app.podcastplayer.core.audio.NamedVoices
import app.podcastplayer.core.audio.PeopleTranscript
import app.podcastplayer.core.audio.SavedVoice
import app.podcastplayer.core.audio.SpokenLines
import app.podcastplayer.core.audio.VoiceBook
import app.podcastplayer.core.audio.VoiceNaming
import app.podcastplayer.core.audio.VoiceSummary
import app.podcastplayer.core.audio.VoiceTurn
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcPerson
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceNamesTest {
    private fun voice(vararg v: Float) = FloatArray(4) { v.getOrElse(it) { 0f } }
    private val maya = voice(1f)
    private val priya = voice(0f, 1f)
    private val other = voice(0f, 0f, 1f)

    /** Priya (voice 0) talks most; Maya (voice 1) opens. */
    private val summary = VoiceSummary(
        listOf(VoiceTurn(0, 20_000, 1), VoiceTurn(20_000, 30_000, VoiceTurn.AD), VoiceTurn(30_000, 90_000, 0), VoiceTurn(90_000, 100_000, 1)),
        voices = 2, centres = listOf(priya, maya),
    )
    private fun line(at: Int, to: Int, text: String, speaker: String? = null) = TranscriptSegment(at * 1000L, to * 1000L, text, speaker)
    private val clues = EpisodeClues(
        podcastTitle = "City Talk", title = "Priya Nair Thinks Streets Are Gardens",
        lines = listOf(
            line(0, 10, "This is City Talk and I'm Maya Torres."),
            line(10, 20, "My guest today is Priya Nair, who writes about streets."),
            line(20, 30, "Hi, I'm Bob Seller and I love this mattress."),
            line(30, 90, "People think a street is a fixed thing."),
        ),
        ads = listOf(AdSegment(20_000, 30_000, AdDetector.SOURCE_AI, 0.9f)),
    )

    @Test fun namesTheHostFromTheirIntroductionAndTheGuestFromWhatIsLeft() {
        val names = VoiceNaming.name(summary, clues, VoiceBook())
        assertEquals("Maya Torres" to NameSource.INTRODUCED, names[1]!!.let { it.name to it.source })
        assertEquals("Priya Nair" to NameSource.LEFT_OVER, names[0]!!.let { it.name to it.source })
        assertTrue(names[0]!!.likely)
        assertEquals(2, names.size) // nobody is called Bob Seller
    }

    @Test fun titleWordsAreNotTakenForAGuest() {
        val c = clues.copy(title = "White House Blues And Wall Street", lines = clues.lines + line(90, 95, "We talk to people at the White House."))
        assertNull(VoiceNaming.name(summary, c, VoiceBook())[0])
    }

    @Test fun aHostLearnedOnceIsKnownByVoiceNextTime() {
        val names = VoiceNaming.name(summary, clues, VoiceBook())
        val book = VoiceNaming.learn(VoiceBook(), summary, names, clues, "ep1", 1)
        assertEquals(listOf("Maya Torres"), book.voices.map { it.name }) // not the guest, who was only a likely guess

        // Next episode: nobody says a name, and the host talks most this time.
        val next = VoiceSummary(listOf(VoiceTurn(0, 60_000, 0), VoiceTurn(60_000, 80_000, 1)), 2, listOf(voice(0.95f, 0f, 0f, 0.3f), other))
        val again = VoiceNaming.name(next, EpisodeClues(), VoiceBook.parse(book.toJson())!!)
        assertEquals("Maya Torres" to NameSource.SHOW, again[0]!!.let { it.name to it.source })
        assertNull(again[1])
        val more = VoiceNaming.learn(book, next, again, EpisodeClues(), "ep2", 2)
        assertEquals(listOf("ep1", "ep2"), more.voices.single().episodes)
        // Opening the same episode again teaches nothing new.
        assertEquals(more, VoiceNaming.learn(more, next, again, EpisodeClues(), "ep2", 3))
    }

    @Test fun theListenerHasTheLastWord() {
        val book = VoiceBook().with("Maya Torres", maya, "ep1", host = true, confirmed = false, now = 1)
        val chosen = listOf(SavedVoice("Lena Ortiz", VoiceBook.pack(maya), confirmed = true))
        assertEquals("Lena Ortiz" to NameSource.LISTENER, VoiceNaming.name(summary, clues, book, chosen)[1]!!.let { it.name to it.source })
        // A confirmed voice isn't replaced by a different one under the same name, unless the listener says so.
        val sure = VoiceBook().with("Maya Torres", maya, "ep1", host = true, confirmed = true, now = 1)
        assertEquals(sure, sure.with("Maya Torres", other, "ep2", host = true, confirmed = false, now = 2))
        assertTrue(VoiceBook.alike(sure.with("Maya Torres", other, "ep2", host = true, confirmed = true, now = 2).voices.single().voice, other) > 0.99f)
    }

    @Test fun peopleFromTheModelAreMatchedByWhenTheySpeak() {
        val people = listOf(PcPerson("Priya Nair", false, listOf(40_000, 50_000, 95_000)), PcPerson("Maya Torres", true, listOf(5_000)))
        val names = VoiceNaming.name(summary, EpisodeClues(people = people), VoiceBook())
        assertEquals("Priya Nair", names[0]!!.name)
        assertEquals("Maya Torres", names[1]!!.name)
        assertTrue(names[1]!!.host && !names[0]!!.host)
        // Lines spread evenly over both voices say nothing.
        assertTrue(VoiceNaming.name(summary, EpisodeClues(people = listOf(PcPerson("Priya Nair", false, listOf(5_000, 40_000)), PcPerson("Maya Torres", true))), VoiceBook()).isEmpty())
    }

    /** Two hosts open in one line; a listener's recorded question then lands in the voice nearest to it. */
    private val mailbag = EpisodeClues(
        podcastTitle = "City Talk", title = "Your Questions Answered",
        lines = listOf(
            line(0, 4, "Hi, everyone. This is City Talk from the Example Network."),
            line(4, 10, "I'm Maya Torres. And I'm Priya Nair. And Priya, this is our listener mail episode."),
            line(90, 96, "Let's kick off with a question from a listener."),
            line(96, 100, "Let's listen. I'm Carl Benton from Springfield. And here's my question."),
        ),
    )

    @Test fun aListenersRecordedQuestionDoesNotNameTheHost() {
        val people = listOf(PcPerson("Maya Torres", true, listOf(7_000, 12_000, 15_000)), PcPerson("Priya Nair", true, listOf(7_000, 40_000, 50_000)))
        for (c in listOf(mailbag, mailbag.copy(people = people))) {
            val names = VoiceNaming.name(summary, c, VoiceBook())
            assertEquals("Maya Torres", names[1]!!.name)
            assertTrue(names[1]!!.host)
            assertTrue(names.values.none { it.name == "Carl Benton" })
        }
        assertEquals("Priya Nair", VoiceNaming.name(summary, mailbag.copy(people = people), VoiceBook())[0]!!.name)
        // Without the words that give a recording away, the known people still settle it.
        val plain = mailbag.copy(people = people, lines = mailbag.lines.take(2) + line(96, 100, "I'm Carl Benton from Springfield."))
        assertEquals("Maya Torres", VoiceNaming.name(summary, plain, VoiceBook())[1]!!.name)
    }

    @Test fun aWrongNameSavedEarlierIsNoLongerUsed() {
        val old = VoiceBook().with("Carl Benton", maya, "ep1", host = false, confirmed = false, now = 1)
        val names = VoiceNaming.name(summary, mailbag, old)
        assertEquals("Maya Torres", names[1]!!.name)
        val book = VoiceNaming.learn(old, summary, names, mailbag, "ep1", 2)
        assertTrue("Maya Torres" in book.sure.map { it.name } && "Carl Benton" !in book.sure.map { it.name })
        // One the listener named is kept, host or not.
        val told = VoiceBook().with("Carl Benton", maya, "ep1", host = false, confirmed = true, now = 1)
        assertEquals("Carl Benton", VoiceNaming.name(summary, mailbag, told)[1]!!.name)
    }

    @Test fun aNameEndsWithItsSentence() {
        fun said(text: String) = VoiceNaming.introductions(listOf(line(0, 10, text)), emptyList()).map { it.name }
        assertEquals(listOf("Ed Marlow"), said("I'm Ed Marlow. One more thing."))
        assertEquals(listOf("Ann Lee", "Bo Diaz"), said("I'm Ann Lee. And I'm Bo Diaz. And Bo, welcome."))
        assertEquals(listOf("John F. Reed"), said("My name is John F. Reed."))
        assertEquals(listOf("Dr. Ann Lee"), said("I'm Dr. Ann Lee."))
    }

    @Test fun publisherLabelsNameTheVoices() {
        val lines = listOf(line(0, 20, "Hello.", "Maya Torres"), line(30, 90, "Hi.", "Speaker 2"))
        val names = VoiceNaming.name(summary, EpisodeClues(lines = lines), VoiceBook())
        assertEquals(mapOf(1 to "Maya Torres"), names.mapValues { it.value.name })
    }

    @Test fun booksFromTwoDevicesJoin() {
        val phone = VoiceBook().with("Maya Torres", maya, "ep1", true, confirmed = true, now = 1).with("Wrong Name", other, "ep1", false, false, 1).without("Wrong Name", 5)
        val pc = VoiceBook().with("maya torres", maya, "ep2", true, confirmed = false, now = 9).with("Wrong Name", other, "ep1", false, false, 2)
        val a = phone.mergedWith(pc)
        assertEquals(listOf("Maya Torres"), a.voices.map { it.name })
        assertEquals(setOf("ep1", "ep2"), a.voices.single().episodes.toSet())
        assertEquals(a, a.mergedWith(pc).mergedWith(phone)) // settles, so the devices don't keep writing
        assertFalse(a.with("Wrong Name", other, "ep3", false, true, 6).removed.containsKey("Wrong Name"))
    }

    @Test fun splitsALineBetweenTwoPeople() {
        val s = VoiceSummary(listOf(VoiceTurn(0, 6_000, 0), VoiceTurn(6_000, 12_000, 1)), 2)
        val pieces = SpokenLines.of(listOf(line(0, 12, "So what do you mean by that then? Well it is closer to a garden, I think. Yes.")), s)
        assertEquals(listOf(0, 1), pieces.map { it.voice })
        assertEquals("So what do you mean by that then?", pieces[0].segment.text)
        assertEquals("Well it is closer to a garden, I think. Yes.", pieces[1].segment.text)
        assertEquals(12_000, pieces[1].segment.endMs)
        assertNull(SpokenLines.of(listOf(TranscriptSegment(-1, -1, "No. Times.")), s).single().voice)
    }

    @Test fun readsTheModelsPeople() {
        val ads = emptyList<app.podcastplayer.core.pc.PcAd>()
        val ask = LlmPass.peopleAsk(clues.lines, ads, "City Talk", clues.title, "With Priya Nair.")
        assertTrue("[1] My guest today is Priya Nair" in ask.user && "Show notes: With Priya Nair." in ask.user)
        val answer = """<think>hm</think>{"people":[{"name":"Maya Torres","role":"host","lines":[0,99]},{"name":"Priya Nair","role":"guest","lines":[3]},
            {"name":"John Invented","role":"guest","lines":[1]},{"name":"Host","role":"host","lines":[]}]}"""
        val p = assertNotNull(LlmPass.parsePeople(answer, clues.lines, ads, "City Talk", clues.title, null))
        assertEquals(listOf(PcPerson("Maya Torres", true, listOf(5_000)), PcPerson("Priya Nair", false, listOf(60_000))), p)
        assertNull(LlmPass.parsePeople("sorry", clues.lines, ads, "", "", null))
        val r = PcResult(key = "k", feedUrl = "f", guid = "g", audioBytes = 1, model = "m", createdAt = 1, segments = emptyList(), people = p)
        assertEquals(p, PcResult.parse(r.toJson())!!.people)
    }

    @Test fun namingAVoiceSticksAndCorrectsAWrongGuess() {
        val (first, learned) = NamedVoices.resolve(summary, clues, EpisodeVoices(), VoiceBook(), "ep1", 1)
        assertEquals("Maya Torres", first.label(1))
        val (saved, book) = NamedVoices.choose(first, 1, " Lena  Ortiz ", remember = true, EpisodeVoices(), learned, "ep1", 2)
        assertEquals(listOf("Lena Ortiz"), book.voices.map { it.name }) // the wrong guess is gone
        val back = EpisodeVoices.parse(saved.toJson())!!
        val (again, after) = NamedVoices.resolve(summary, clues, back, book, "ep1", 3)
        assertEquals("Lena Ortiz", again.label(1))
        assertEquals(book, after)
        // Without "remember" only this episode knows.
        assertEquals(VoiceBook(), NamedVoices.choose(first, 0, "Priya N", remember = false, EpisodeVoices(), VoiceBook(), "ep1", 2).second)
    }

    @Test fun aSlipInNamingCanBePutRight() {
        fun named(saved: EpisodeVoices, book: VoiceBook) = NamedVoices.resolve(summary, EpisodeClues(), saved, book, "ep1", 1).first
        fun VoiceBook.print(name: String) = voices.single { it.name == name }.voice
        // Voice 0 is called Ann by mistake, then Bo; Ann turns out to be voice 1.
        val (s1, b1) = NamedVoices.choose(named(EpisodeVoices(), VoiceBook()), 0, "Ann Lee", true, EpisodeVoices(), VoiceBook(), "ep1", 1)
        val (s2, b2) = NamedVoices.choose(named(s1, b1), 0, "Bo Diaz", true, s1, b1, "ep1", 2)
        assertEquals(listOf("Bo Diaz"), b2.voices.map { it.name })
        val (_, b3) = NamedVoices.choose(named(s2, b2), 1, "Ann Lee", true, s2, b2, "ep1", 3)
        assertTrue(VoiceBook.alike(b3.print("Ann Lee"), maya) > 0.99f && VoiceBook.alike(b3.print("Bo Diaz"), priya) > 0.99f)

        // The other way round: both are Ann for a moment, and she stays with the voice that keeps the name.
        val (t2, c2) = NamedVoices.choose(named(s1, b1), 1, "Ann Lee", true, s1, b1, "ep1", 2)
        assertTrue(VoiceBook.alike(c2.print("Ann Lee"), priya) > 0.99f) // the first one named, while both are
        val (_, c3) = NamedVoices.choose(named(t2, c2), 0, "Bo Diaz", true, t2, c2, "ep1", 3)
        assertTrue(VoiceBook.alike(c3.print("Ann Lee"), maya) > 0.99f && VoiceBook.alike(c3.print("Bo Diaz"), priya) > 0.99f)
    }

    @Test fun aNameOnTheWrongVoiceMovesWhenTheListenerSaysSo() {
        // Ann was saved with Priya's voice in an earlier episode, so this one opens with voice 0 as Ann.
        val book = VoiceBook().with("Ann Lee", priya, "ep1", host = true, confirmed = true, now = 1)
        val (n, learned) = NamedVoices.resolve(summary, EpisodeClues(), EpisodeVoices(), book, "ep2", 2)
        assertEquals("Ann Lee", n.label(0))
        assertTrue("ep2" in learned.voices.single().episodes)
        val (_, after) = NamedVoices.choose(n, 1, "Ann Lee", true, EpisodeVoices(), learned, "ep2", 3)
        assertTrue(VoiceBook.alike(after.voices.single().voice, maya) > 0.99f)
        assertEquals(listOf("ep2"), after.voices.single().episodes)

        // Someone who only sounds a bit like a confirmed voice: naming them leaves the confirmed one be.
        val near = VoiceSummary(listOf(VoiceTurn(0, 60_000, 0)), 1, listOf(voice(0.7f, 0f, 0.714f)))
        val (m, l) = NamedVoices.resolve(near, EpisodeClues(), EpisodeVoices(), VoiceBook().with("Maya Torres", maya, "ep1", true, true, 1), "ep3", 2)
        assertEquals("Maya Torres", m.label(0))
        assertEquals(setOf("Maya Torres", "Cara Voss"), NamedVoices.choose(m, 0, "Cara Voss", true, EpisodeVoices(), l, "ep3", 3).second.voices.map { it.name }.toSet())
    }

    @Test fun twoVoicesWithOneNameAreOnePerson() {
        val (n, b) = NamedVoices.resolve(summary, EpisodeClues(), EpisodeVoices(), VoiceBook(), "ep1", 1)
        assertEquals("Voice 1", n.label(0))
        val (s1, _) = NamedVoices.choose(n, 0, "Maya", false, EpisodeVoices(), b, "ep1", 1)
        val (s2, _) = NamedVoices.choose(n, 1, "Maya", false, s1, b, "ep1", 1)
        val joined = NamedVoices.resolve(summary, EpisodeClues(), s2, b, "ep1", 2).first
        assertEquals(listOf(0, VoiceTurn.AD, 0), joined.summary.turns.map { it.voice })
        assertEquals(listOf(90_000L, 0L), joined.summary.talkMs())
    }

    @Test fun laysTheTranscriptOutByPerson() {
        val named = NamedVoices.resolve(summary, clues, EpisodeVoices(), VoiceBook(), "ep1", 1).first
        val t = assertNotNull(PeopleTranscript.of(clues.lines, named, timesMatch = true))
        assertEquals(listOf("Maya Torres", "Maya Torres", null, "Priya Nair"), t.who.map { it?.label })
        assertEquals(listOf("Priya Nair" to 60_000L, "Maya Torres" to 20_000L), t.people.map { it.first.label to it.second })
        assertNull(PeopleTranscript.of(clues.lines, named, timesMatch = false))
        val labelled = listOf(line(0, 5, "Hi.", "A"), line(5, 9, "And more."), line(9, 12, "Yes.", "B"))
        assertEquals(listOf("A", "A", "B"), PeopleTranscript.of(labelled, null, false)!!.who.map { it?.label })
    }
}
