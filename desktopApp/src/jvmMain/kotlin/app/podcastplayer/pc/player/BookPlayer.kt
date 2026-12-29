package app.podcastplayer.pc.player

import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookMeter
import app.podcastplayer.core.books.BookState
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.BookSync
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What the player bar shows for a book. The place is in the whole book, whatever files it's in. */
data class BookNow(
    val book: Book? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val speed: Float = 1f,
    val error: String? = null,
) {
    val chapter: Int get() = book?.chapterAt(positionMs) ?: -1
}

/** Plays audiobooks, apart from the podcasts: they have no queue, and don't count in the podcast stats. */
class BookPlayer(
    private val books: Books,
    private val scope: CoroutineScope,
    private val turn: Turn = Turn(),
    /** For books without a speed of their own. */
    private val usualSpeed: () -> Float = { 1f },
    /** Asked to sync when you stop, so the phone knows soon. */
    private val onPause: () -> Unit = {},
) {
    private val audio = AudioEngine()
    private val _now = MutableStateFlow(BookNow())
    val now: StateFlow<BookNow> = _now
    private var part = 0
    private var lastSaved = 0L
    private var wasPlaying = false
    /** The state this player last saved: a newer one came from the phone, or was set by hand. */
    private var savedAt = 0L
    private val meter = BookMeter()
    /** Listening that isn't written down yet: by the clock, and of the book. */
    private var listenedMs = 0L
    private var audioMs = 0L

    init {
        turn.onChange { giveWay() }
        scope.launch {
            while (scope.isActive) {
                delay(500)
                tick()
            }
        }
    }

    @Synchronized
    private fun giveWay() {
        if (turn.holder != Turn.Who.BOOK && audio.state.value.playing) pause()
    }

    private fun position(): Long = _now.value.book?.let { it.partStart(part) + audio.position() } ?: 0

    /** Plays the book from where you left it (a finished one from its start), or pauses it if it's playing. */
    @Synchronized
    fun play(id: String) {
        if (_now.value.book?.id == id) { toggle(); return }
        val b = books.book(id) ?: return
        if (_now.value.book != null) leave()
        _now.value = BookNow(b)
        val s = books.data.value.state(id)
        turn.take(Turn.Who.BOOK)
        open(b, if (s.status == BookStatus.FINISHED) 0 else s.positionMs, s.speed ?: usualSpeed(), play = true)
        keep()
    }

    /** Loads the file that [at] falls in. */
    private fun open(b: Book, at: Long, speed: Float, play: Boolean) {
        val (p, ms) = b.partAt(at)
        val file = books.files(b.id).getOrNull(p)
        part = p
        if (file == null || !file.exists()) {
            audio.close()
            _now.value = BookNow(b, false, at, speed, "Its file isn't there. Is the drive it's on connected?")
            return
        }
        audio.load(file.path, ms, speed, play)
        publish()
    }

    @Synchronized
    fun toggle() {
        val b = _now.value.book ?: return
        if (audio.state.value.playing) { pause(); return }
        turn.take(Turn.Who.BOOK)
        val s = books.data.value.state(b.id)
        val at = if (s.status == BookStatus.FINISHED) 0 else if (audio.state.value.source == null) s.positionMs else position()
        open(b, at, _now.value.speed, play = true)
        if (_now.value.playing) keep()
    }

    @Synchronized
    private fun pause() {
        val b = _now.value.book ?: return
        val was = audio.state.value.playing
        count(false)
        audio.pause()
        if (was) {
            wasPlaying = false
            keep()
            onPause()
        }
        publish()
    }

    @Synchronized
    fun seekTo(ms: Long) {
        val b = _now.value.book ?: return
        val to = ms.coerceIn(0, (b.durationMs - 1000).coerceAtLeast(0))
        val (p, inPart) = b.partAt(to)
        if (p == part && audio.state.value.source != null) audio.seek(inPart) else open(b, to, _now.value.speed, audio.state.value.playing)
        keep()
        publish()
    }

    @Synchronized
    fun skip(deltaMs: Long) = seekTo(position() + deltaMs)

    /** To the next chapter, or back to this one's start (the one before it within its first seconds). */
    @Synchronized
    fun chapter(step: Int) {
        val b = _now.value.book ?: return
        val i = b.chapterAt(position())
        if (i < 0) return
        val to = if (step > 0) i + 1 else if (position() - b.chapters[i].startMs > 4_000) i else i - 1
        if (to <= b.chapters.lastIndex) seekTo(b.chapters[to.coerceAtLeast(0)].startMs)
    }

    @Synchronized
    fun setSpeed(speed: Float) {
        val b = _now.value.book ?: return
        val s = speed.coerceIn(0.5f, 4f)
        audio.setSpeed(s)
        books.change(b.id) { it.copy(speed = s, speedAt = System.currentTimeMillis()) }
        _now.value = _now.value.copy(speed = s)
    }

    fun nudgeSpeed(up: Boolean) {
        val cur = _now.value.speed
        (if (up) SPEEDS.firstOrNull { it > cur + 0.01f } else SPEEDS.lastOrNull { it < cur - 0.01f })?.let { setSpeed(it) }
    }

    @Synchronized
    fun bookmark() {
        val b = _now.value.book ?: return
        val at = position()
        books.change(b.id) { it.withMark(at, System.currentTimeMillis()) }
    }

    /** Puts the book away: the podcasts have the player bar again. */
    @Synchronized
    fun close() {
        leave()
        audio.close()
        _now.value = BookNow()
    }

    /** Stopped in the closing credits, and not coming back to them: that's finished. */
    private fun leave() {
        val b = _now.value.book ?: return
        pause()
        if (audio.state.value.source != null && BookSync.nearEnd(position(), b.durationMs)) books.change(b.id) { it.finished(System.currentTimeMillis()) }
    }

    private fun count(playing: Boolean) {
        val took = meter.beat(playing, System.nanoTime() / 1_000_000)
        listenedMs += took
        audioMs += (took * _now.value.speed).toLong()
    }

    private fun writeDown(b: Book) {
        if (listenedMs > 0) books.listened(b.id, listenedMs, audioMs)
        listenedMs = 0
        audioMs = 0
    }

    private fun keep() {
        val b = _now.value.book ?: return
        writeDown(b)
        lastSaved = System.currentTimeMillis()
        savedAt = lastSaved
        val at = position()
        books.change(b.id) { it.heard(at, b.durationMs, SyncFiles.DEVICE_PC, savedAt) }
    }

    private fun publish() {
        val s = audio.state.value
        _now.value = _now.value.copy(playing = s.playing, positionMs = if (s.source == null) _now.value.positionMs else position(), error = s.error ?: _now.value.error?.takeIf { s.source == null })
    }

    @Synchronized
    private fun tick() {
        val b = _now.value.book ?: return
        val s = audio.state.value
        count(s.playing)
        if (s.ended && wasPlaying) {
            if (part < b.parts.lastIndex) {
                open(b, b.partStart(part + 1), s.speed, play = true)
            } else {
                wasPlaying = false
                writeDown(b)
                books.change(b.id) { it.finished(System.currentTimeMillis()) }
                audio.close()
                _now.value = BookNow()
                onPause()
            }
            return
        }
        if (wasPlaying && !s.playing) { keep(); onPause() } // It broke off.
        wasPlaying = s.playing
        val mine = books.data.value.state(b.id)
        if (s.playing) {
            if (System.currentTimeMillis() - lastSaved > 10_000) keep()
        } else if (mine.updatedAt > savedAt) follow(b, mine)
        publish()
    }

    /** The phone went on in the book that sits paused here, or its status was changed: move with it. */
    private fun follow(b: Book, mine: BookState) {
        savedAt = mine.updatedAt
        mine.speed?.let { if (abs(it - _now.value.speed) > 0.001f) _now.value = _now.value.copy(speed = it) }
        if (mine.status == BookStatus.FINISHED) { audio.close(); _now.value = BookNow(); return }
        if (abs(mine.positionMs - position()) > 1_000) open(b, mine.positionMs, _now.value.speed, play = false)
    }
}
