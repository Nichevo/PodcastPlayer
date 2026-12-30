package app.podcastplayer.pc.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Music that gives way to other programs, with a clock and ears of its own. */
class AutoPauseTest {
    private var t = 1_000_000L
    private var heard: Set<String>? = emptySet()
    private var prefs = AutoPausePrefs(on = true)
    private var music = false
    private var podcast = false
    private var song: String? = "a"
    private var video = false
    private val turn = Turn()
    private val auto = AutoPause(
        listOf(AutoPause.Plays(Turn.Who.MUSIC, { music }, { song }) { music = !music }, AutoPause.Plays(Turn.Who.PODCAST, { podcast }, { "e" }) { podcast = !podcast }),
        turn, { video }, { prefs }, { heard }, { t },
    )

    private fun pass(seconds: Double, vararg names: String) { heard = names.toSet(); repeat((seconds * 4).toInt()) { t += 250; auto.look() } }
    private fun playing() { pass(5.0); music = true; pass(5.0) }

    @Test fun aVideoPausesTheMusicAndAMinuteOfSilenceStartsItAgain() {
        playing()
        pass(1.5, "Chrome"); assertTrue(music, "not at once")
        pass(1.0, "Chrome"); assertFalse(music)
        assertEquals(Paused(Turn.Who.MUSIC, "Chrome"), auto.now.value.paused)
        pass(600.0, "Chrome"); assertFalse(music)
        pass(50.0); pass(0.5, "Chrome"); pass(59.0); assertFalse(music, "a sound starts the minute over")
        pass(2.0); assertTrue(music); assertEquals(null, auto.now.value.paused)
        // The next video pauses it again.
        pass(3.0, "Chrome"); assertFalse(music)
    }

    @Test fun aPingDoesNothing() {
        playing()
        repeat(10) { pass(1.5, "Mail"); pass(3.0) }
        // Two short ones of different programs don't add up.
        pass(1.25, "Mail"); pass(1.25, "Chat")
        assertTrue(music)
    }

    @Test fun speechWithGapsCounts() {
        playing()
        repeat(4) { pass(0.75, "Chrome"); pass(0.25) }
        assertFalse(music)
    }

    @Test fun whatWasOnBeforeDoesNotCount() {
        pass(10.0, "Game"); music = true
        pass(60.0, "Game"); assertTrue(music)
        pass(3.0, "Game", "Chrome"); assertFalse(music); assertEquals("Chrome", auto.now.value.paused?.by)
        // Pressing play while it's still on wins too.
        music = true
        pass(60.0, "Game", "Chrome"); assertTrue(music); assertEquals(null, auto.now.value.paused)
        // It ended, and then the next one started.
        pass(15.0, "Game"); pass(3.0, "Game", "Chrome"); assertFalse(music)
    }

    @Test fun whatEndedJustBeforeDoesNotCountEither() {
        // With nothing to pause it looks once a second.
        heard = setOf("Chrome"); repeat(20) { t += 1_000; auto.look() }
        heard = emptySet(); repeat(4) { t += 1_000; auto.look() }
        music = true; pass(5.0); assertTrue(music)
        pass(3.0, "Chrome"); assertFalse(music)
    }

    @Test fun switchingItOnPausesForWhatIsOnAlready() {
        prefs = AutoPausePrefs(); music = true; pass(10.0, "Chrome"); assertTrue(music)
        prefs = AutoPausePrefs(on = true); pass(3.0, "Chrome"); assertFalse(music)
    }

    @Test fun goingOnWithAVideoCounts() {
        // It's on when you press play, you pause it, and go on with it a few seconds later.
        pass(5.0, "Chrome"); music = true; pass(5.0, "Chrome"); assertTrue(music)
        pass(4.0); pass(3.0, "Chrome"); assertFalse(music)
    }

    @Test fun youHaveTheLastWord() {
        playing(); pass(3.0, "Chrome")
        auto.stayPaused(); pass(300.0); assertFalse(music)
        music = true; pass(5.0); pass(3.0, "Chrome"); assertFalse(music)
        auto.playNow(); pass(30.0, "Chrome"); assertTrue(music)
        pass(15.0); pass(3.0, "Chrome"); assertFalse(music)
        song = null; pass(300.0); assertFalse(music); assertEquals(null, auto.now.value.paused)
    }

    @Test fun nothingStartsAfterThePcSlept() {
        playing(); pass(3.0, "Chrome"); assertFalse(music)
        t += 3_600_000; pass(300.0); assertFalse(music)
    }

    @Test fun theSwitches() {
        prefs = AutoPausePrefs(on = true, again = false)
        playing(); pass(3.0, "Chrome"); assertFalse(music); pass(300.0); assertFalse(music)
        prefs = AutoPausePrefs(on = true, alongside = setOf("Chrome"))
        auto.stayPaused(); playing(); pass(10.0, "Chrome"); assertTrue(music); assertEquals(setOf("Chrome"), auto.now.value.heard)
        prefs = AutoPausePrefs()
        pass(10.0, "VLC"); assertTrue(music)
        music = false; podcast = true
        prefs = AutoPausePrefs(on = true)
        pass(5.0); pass(10.0, "VLC"); assertTrue(podcast)
        prefs = AutoPausePrefs(on = true, all = true, seconds = 10)
        pass(15.0); pass(3.0, "VLC"); assertFalse(podcast); assertFalse(music)
        pass(11.0); assertTrue(podcast); assertFalse(music)
    }

    @Test fun aVideoOfTheAppsOwnToo() {
        turn.take(Turn.Who.MUSIC); playing()
        video = true; turn.take(Turn.Who.VIDEO); music = false
        pass(100.0); assertFalse(music); assertEquals("a video", auto.now.value.paused?.by)
        video = false; pass(61.0); assertTrue(music)
    }

    @Test fun withoutEarsNothingStarts() {
        playing(); pass(3.0, "Chrome"); assertFalse(music)
        heard = null; repeat(400) { t += 250; auto.look() }
        assertFalse(music); assertTrue(auto.now.value.deaf)
    }

    @Test fun programsHaveNamesForPeople() {
        assertEquals("Chrome", OtherSounds.title("C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"))
        assertEquals("Edge", OtherSounds.title("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe"))
        assertEquals("VLC", OtherSounds.title("C:\\VLC\\vlc.exe"))
        assertEquals("Another program", OtherSounds.title(""))
    }
}
