package app.podcastplayer.core

import app.podcastplayer.core.export.BackupEntry
import app.podcastplayer.core.export.BackupEpisode
import app.podcastplayer.core.export.BackupEvent
import app.podcastplayer.core.export.BackupShow
import app.podcastplayer.core.export.Backups
import app.podcastplayer.core.export.EpisodePlace
import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.export.PhoneBackup
import app.podcastplayer.core.export.Restored
import app.podcastplayer.core.export.ShowSettings
import app.podcastplayer.core.rules.AutoAddRule
import app.podcastplayer.core.rules.EpisodeConditions
import app.podcastplayer.core.rules.RuleAction
import app.podcastplayer.core.rules.RuleTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BackupTest {
    @Test
    fun aBackupReadsBackAsItWasAndADamagedOneDoesNot() {
        val b = PhoneBackup(
            createdAt = 5, shows = listOf(BackupShow("http://a", "A", subscribedAt = 3, settings = ShowSettings(speed = 1.5f, folder = "News"))),
            episodes = listOf(BackupEpisode(0, "g", "T", "http://a/1.mp3", place = EpisodePlace(positionMs = 9))),
            upNext = listOf(BackupEntry(0, "rule:x", 7)), events = listOf(BackupEvent(0, "PLAY", 4)), settings = mapOf("default_speed" to "f:1.5"),
        )
        assertEquals(b, PhoneBackup.parse(b.toJson()))
        assertNull(PhoneBackup.parse(b.toJson().dropLast(20)))
        assertNull(PhoneBackup.parse("{}"))
        assertNull(PhoneBackup.parse("""{"format":"podcastplayer-library","createdAt":1}"""))
        assertNull(PhoneBackup.parse(b.copy(version = 2).toJson()), "one from a later version")
        assertNull(PhoneBackup.parse(b.copy(upNext = listOf(BackupEntry(3))).toJson()), "an entry for an episode that isn't in it")
        assertNotNull(PhoneBackup.parse(b.toJson().replaceFirst("{", """{"new":1,""")))
    }

    @Test
    fun theLaterPlaceWinsAndStarsStay() {
        val fresh = EpisodePlace()
        val old = EpisodePlace(positionMs = 100, lastPlayedAt = 10, favourite = true)
        val new = EpisodePlace(played = true, playedAt = 20, lastPlayedAt = 19)
        // A favourite from before there were five stars has all of them.
        assertEquals(old.copy(stars = 5), fresh.with(old))
        assertEquals(old.copy(stars = 5), old.with(fresh))
        assertEquals(new.copy(favourite = true, stars = 5), old.with(new))
        assertEquals(new.copy(favourite = true, stars = 5), new.with(old))
        // The number stays with it; the phone's own goes before the backup's.
        assertEquals(new.copy(favourite = true, stars = 3), old.copy(stars = 3).with(new))
        assertEquals(2, old.copy(stars = 2).with(old.copy(stars = 4)).stars)
        // Marked by hand in an older version, without a time.
        assertEquals(EpisodePlace(played = true), fresh.with(EpisodePlace(played = true)))
    }

    @Test
    fun onlySettingsThatWereNeverChangedAreFilledIn() {
        val here = ShowSettings(speed = 2f, folder = "")
        val there = ShowSettings(speed = 1f, folder = "News", autoDownload = false, keepLatest = 3)
        assertEquals(ShowSettings(speed = 2f, folder = "News", autoDownload = false, keepLatest = 3), here.filledFrom(there))
    }

    @Test
    fun eachPhoneKeepsAWeekAndANewPhoneIsOfferedTheOldOnes() {
        fun p(d: Int, phone: String) = Backups.path("2026-12-" + d.toString().padStart(2, '0'), phone)
        val old = (1..9).map { p(it, "aaaa") }
        assertEquals(listOf(p(2, "aaaa"), p(1, "aaaa")), Backups.old(old + p(10, "bbbb"), "aaaa"))
        assertEquals(p(9, "aaaa"), Backups.offered(old + p(10, "bbbb") + p(11, "bbbb"), "bbbb"))
        assertEquals(p(12, "bbbb"), Backups.offered(old + (10..12).map { p(it, "bbbb") }, "bbbb"))
        assertEquals(p(3, "bbbb"), Backups.offered(listOf(p(3, "bbbb"), "backups/notes.txt"), "bbbb"))
        assertNull(Backups.offered(listOf("backups/notes.txt"), "bbbb"))
        // The export deletes what it no longer makes, but not another day's backup.
        assertEquals(listOf("stats/x.csv"), ExportManifest(mapOf(p(1, "aaaa") to "h", "stats/x.csv" to "h")).gone(emptySet()))
    }

    @Test
    fun rulesAndPlaylistsAreForTheSameShowsOrNotAtAll() {
        val ids = mapOf(0L to 40L, 1L to 41L)::get
        assertEquals(listOf(41L), Backups.moved(EpisodeConditions(podcastIds = listOf(1, 5)), ids)?.podcastIds)
        assertNull(Backups.moved(EpisodeConditions(podcastIds = listOf(5)), ids), "it would be for every show")
        assertEquals(EpisodeConditions(), Backups.moved(EpisodeConditions(), ids))
        val r = AutoAddRule(name = "r", action = RuleAction(RuleTarget.PLAYLIST, playlistId = 0))
        assertEquals(7L, Backups.moved(r, ids, mapOf(0L to 7L)::get)?.action?.playlistId)
        assertNull(Backups.moved(r, ids) { null })
    }

    @Test
    fun whatIsMissingGoesToTheEnd() {
        assertEquals(listOf(1, 2, 5, 3), Backups.added(listOf(1, 2), listOf(5, 2, 3, 5)))
        assertEquals("Restored 2 podcasts, 1 playlist and 1 clip.", Restored(shows = 2, playlists = 1, clips = 1).text())
        assertEquals("Everything in the backup was here already.", Restored().text())
    }
}
