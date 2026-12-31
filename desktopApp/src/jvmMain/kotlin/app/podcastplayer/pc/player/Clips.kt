package app.podcastplayer.pc.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.sync.Marks
import app.podcastplayer.core.sync.SharedClip
import app.podcastplayer.core.sync.Star
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** The starred episodes and the clips, the same here and on the phone ([Marks]). */
class MarkStore(private val file: File = File(AppFiles.dir, "marks.json")) {
    private val _data = MutableStateFlow(AppFiles.read(file) { Marks.parse(it)!! } ?: Marks.NONE)
    val data: StateFlow<Marks> = _data
    /** What the phone was last given; null until it's been looked up. */
    private var sent: String? = null

    @Synchronized
    private fun change(block: (Marks) -> Marks) {
        val next = block(_data.value)
        if (next == _data.value) return
        _data.value = next
        AppFiles.writeAtomic(file, next.toJson())
    }

    fun star(e: SyncEpisode, stars: Int) = change { m ->
        m.copy(stars = m.stars + (e.key to Star(
            e.key, e.feedUrl, e.guid, stars, System.currentTimeMillis(), e.title, e.podcastTitle, e.artworkUrl, e.audioUrl.ifBlank { null }, e.publishedAt, e.durationMs,
        )))
    }

    fun save(e: SyncEpisode, range: LongRange, text: String, note: String?): SharedClip {
        val clip = SharedClip.of(
            ClipRecord(0, e.podcastTitle, e.title, e.guid, e.feedUrl, null, range.first, range.last, text, note?.trim()?.ifEmpty { null }, System.currentTimeMillis()),
            e.artworkUrl,
        )
        change { it.copy(clips = it.clips + (clip.id to clip)) }
        return clip
    }

    fun note(id: String, note: String) = edit(id) { it.copy(clip = it.clip.copy(note = note.trim().ifEmpty { null })) }
    fun delete(id: String) = edit(id) { it.copy(deleted = true) }
    fun bringBack(id: String) = edit(id) { it.copy(deleted = false) }

    private fun edit(id: String, how: (SharedClip) -> SharedClip) = change { m ->
        val c = m.clips[id] ?: return@change m
        // Always later than what's known, also when the phone's clock is ahead.
        m.copy(clips = m.clips + (id to how(c).copy(at = maxOf(System.currentTimeMillis(), c.at + 1))))
    }

    /** Takes the phone's news and gives it what's here. */
    fun sync(dropbox: Dropbox) = exchange(dropbox::readText, dropbox::write)

    internal fun exchange(read: (String) -> String?, write: (String, String) -> Unit) {
        val theirs = Marks.parse(read(SyncFiles.PHONE_MARKS))
        change { it.merge(theirs).tidy(System.currentTimeMillis()) }
        val mine = _data.value
        if (mine == Marks.NONE) return
        val text = mine.toJson()
        if (sent == null) sent = read(SyncFiles.PC_MARKS).orEmpty()
        if (text != sent) { write(SyncFiles.PC_MARKS, text); sent = text }
    }
}

/** How many stars [e] has: as known here, or else as the phone said with the episode (an older phone app sends no more). */
fun Marks.of(e: SyncEpisode): Int = stars[e.key]?.stars ?: e.stars.takeIf { it > 0 } ?: if (e.favourite) 5 else 0

/** A clip being made. */
data class ClipDraft(
    val episode: SyncEpisode,
    val from: Long,
    val to: Long,
    val lines: List<TranscriptSegment>,
    val note: String = "",
    /** What the picture shows around it. */
    val shown: LongRange = around(from, to, episode.durationMs),
) {
    val seconds: Long get() = (to - from + 500) / 1000
    val text: String get() = words(lines, from, to)

    /** With its start or end moved, and at least a second long. */
    fun start(ms: Long) = copy(from = ms.coerceIn(0, to - 1000)).wide()
    fun end(ms: Long) = copy(to = ms.coerceIn(from + 1000, episode.durationMs?.takeIf { it > from + 1000 } ?: Long.MAX_VALUE)).wide()
    /** Shows more once an end comes near the edge of the picture. */
    private fun wide(): ClipDraft = if (from - shown.first >= EDGE / 3 || shown.first == 0L) { if (shown.last - to >= EDGE / 3) this else copy(shown = around(from, to, episode.durationMs)) } else copy(shown = around(from, to, episode.durationMs))

    companion object {
        /** A clip is about this long until it's changed. */
        const val LENGTH = 30_000L
        private const val EDGE = 30_000L

        private fun around(from: Long, to: Long, length: Long?): LongRange = (from - EDGE).coerceAtLeast(0)..minOf(to + EDGE, length?.takeIf { it > to } ?: Long.MAX_VALUE)

        /** What was just said at [at]: the last half minute or so, from the start of a line to the end of one. */
        fun just(e: SyncEpisode, at: Long, lines: List<TranscriptSegment>): ClipDraft {
            val timed = lines.filter { it.timed && it.endMs > it.startMs }
            // A line that has only just begun isn't what was meant.
            val last = timed.lastOrNull { it.startMs <= at - 1_000 }?.takeIf { at - it.endMs < LENGTH }
            val end = last?.endMs?.coerceAtMost(at + 15_000) ?: at.coerceAtLeast(1_000)
            val first = timed.firstOrNull { it.startMs >= end - LENGTH && it.startMs < end }
            return ClipDraft(e, first?.startMs ?: (end - LENGTH).coerceAtLeast(0), end, lines)
        }

        /** The lines that are mostly within it. */
        fun words(lines: List<TranscriptSegment>, from: Long, to: Long): String =
            lines.filter { it.timed && it.endMs > it.startMs && (it.startMs + it.endMs) / 2 in from..to }.joinToString(" ") { it.text.trim() }.trim()
    }
}

/** Stars and clips for the screens. */
class Clipper(val marks: MarkStore, val player: Player, private val changed: () -> Unit) {
    /** The clip that's being made, shown at the right. */
    var draft by mutableStateOf<ClipDraft?>(null)

    fun star(e: SyncEpisode, stars: Int) { marks.star(e, stars); changed() }

    /** A clip of what was just said. */
    fun clip() {
        val now = player.now.value
        val e = now.episode ?: return
        draft = ClipDraft.just(e, now.positionMs, Spoken.lines(e.key))
    }

    fun clip(e: SyncEpisode, from: Long, to: Long, lines: List<TranscriptSegment>) { draft = ClipDraft(e, from, to.coerceAtLeast(from + 1000), lines) }

    fun save() {
        val d = draft ?: return
        marks.save(d.episode, d.from..d.to, d.text, d.note)
        draft = null
        changed()
    }

    fun note(id: String, note: String) { marks.note(id, note); changed() }
    fun delete(id: String) { marks.delete(id); changed() }
    fun bringBack(id: String) { marks.bringBack(id); changed() }
}
