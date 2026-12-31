package app.podcastplayer.core.sync

import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.pc.PcFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MarksTest {
    private fun star(guid: String, at: Long = 0, on: Boolean = true, stars: Int = 5) = Star(PcFiles.key("feed", guid), "feed", guid, if (on) stars else 0, at, title = guid)
    private fun clip(guid: String, made: Long, note: String? = null, id: Long = 7) =
        SharedClip.of(ClipRecord(id, "Show", guid, guid, "feed", null, 1_000, 25_000, "words", note, made, "clip-7.mp3"), null)
    private fun List<Star>.guids() = map { it.guid }.toSet()

    @Test fun theSameClipHasTheSameIdOnBothSides() {
        assertEquals(clip("a", 100, id = 7), clip("a", 100, id = 31))
        assertEquals(0, clip("a", 100).clip.id)
    }

    @Test fun aStarFromThePcReachesThePhoneAndBackOffAgain() {
        // The phone's first look: its own stars, from before.
        var phone = Marks.NONE.observe(listOf(star("old")), emptyList(), now = 500) { true }
        val pc = Marks(stars = listOf(star("new", at = 400)).associateBy { it.key })
        phone = phone.merge(pc)
        assertEquals(setOf("old", "new"), phone.starred.guids())
        // Taken off on the phone.
        phone = phone.observe(listOf(star("old")), emptyList(), now = 900) { true }
        assertEquals(setOf("old"), phone.starred.guids())
        assertEquals(setOf("old"), pc.merge(phone).starred.guids())
    }

    @Test fun nothingChangedMeansNoNewTimes() {
        val first = Marks.NONE.observe(listOf(star("a")), listOf(clip("a", 100)), 500) { true }
        assertEquals(first, first.observe(listOf(star("a")), listOf(clip("a", 100)), 900) { true })
    }

    @Test fun aStarStaysWhenItsShowIsUnsubscribed() {
        val known = Marks.NONE.observe(listOf(star("a")), emptyList(), 500) { true }
        assertEquals(setOf("a"), known.observe(emptyList(), emptyList(), 900) { false }.starred.guids())
        assertEquals(emptySet(), known.observe(emptyList(), emptyList(), 900) { true }.starred.guids())
    }

    @Test fun aPhoneSetUpAgainDoesNotUndoWhatThePcKnows() {
        val pc = Marks(stars = listOf(star("off", at = 400, on = false), star("on", at = 400)).associateBy { it.key }, clips = mapOf(clip("a", 300).let { it.id to it }))
        val phone = Marks.NONE.observe(listOf(star("off")), emptyList(), 900) { true }.merge(pc)
        assertEquals(setOf("on"), phone.starred.guids())
        assertEquals(1, phone.kept.size)
    }

    @Test fun clipsAreAddedNotedAndDeletedOnEitherSide() {
        val made = clip("a", 100)
        var phone = Marks.NONE.observe(emptyList(), listOf(made), 500) { true }
        var pc = Marks.NONE.merge(phone)
        assertEquals(listOf(made), pc.kept)
        // A note on the phone.
        phone = phone.observe(emptyList(), listOf(clip("a", 100, note = "good")), 600) { true }
        pc = pc.merge(phone)
        assertEquals("good", pc.kept.single().clip.note)
        // Deleted on the PC, and the phone still has it when it looks.
        pc = Marks(pc.stars, pc.clips.mapValues { it.value.copy(deleted = true, at = 700) })
        phone = phone.observe(emptyList(), listOf(clip("a", 100, note = "good")), 800) { true }.merge(pc)
        assertTrue(phone.kept.isEmpty())
        // And gone there: that's no news.
        assertEquals(phone, phone.observe(emptyList(), emptyList(), 900) { true })
    }

    @Test fun bothSidesEndUpTheSameWhateverTheOrder() {
        val a = Marks(stars = listOf(star("x", 5), star("y", 9, on = false)).associateBy { it.key })
        val b = Marks(stars = listOf(star("x", 5, on = false), star("y", 3)).associateBy { it.key })
        assertEquals(a.merge(b).stars, b.merge(a).stars)
    }

    @Test fun oldOffsAreForgottenAndItReadsBack() {
        val m = Marks(stars = listOf(star("x", 5, on = false), star("y", 5)).associateBy { it.key })
        assertEquals(setOf("y"), m.tidy(400L * 24 * 60 * 60_000).stars.values.map { it.guid }.toSet())
        assertEquals(m, Marks.parse(m.toJson()))
        assertFalse(runCatching { Marks.parse("{broken") }.isSuccess)
    }

    @Test fun anotherNumberOfStarsIsAChange() {
        val before = Marks(stars = listOf(star("x", 5, stars = 3), star("y", 5, stars = 2)).associateBy { it.key })
        val now = before.observe(listOf(star("x", stars = 4), star("y", stars = 2)), emptyList(), 50) { true }
        assertEquals(mapOf("x" to (4 to 50L), "y" to (2 to 5L)), now.stars.values.associate { it.guid to (it.stars to it.at) })
        assertEquals(now, before.merge(now))
        assertEquals(now, now.merge(before))
    }
}
