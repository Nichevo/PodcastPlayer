package app.podcastplayer.core.reader

import kotlinx.serialization.Serializable
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.core.sync.SyncFiles

/** A bookmark or a highlight. [id] stays the same on both devices. */
@Serializable
data class Mark(
    val id: String, val part: Int, val from: Int, /** The same as [from] for a bookmark. */ val to: Int = from, val kind: Kind = Kind.BOOKMARK,
    /** The highlighted words, or how the page of a bookmark starts. */ val text: String = "", val note: String = "",
    /** How far in the book, 0 to 1. */ val far: Double = 0.0, val made: Long = 0, /** When it was last changed; the later change counts. */ val at: Long = made,
    /** On a page of a PDF: where the words are, since each device counts its letters another way. */ val boxes: List<MarkBox> = emptyList(),
    /** Taken off. It stays in the list, so that the other device takes it off too. */ val off: Boolean = false,
) {
    enum class Kind { BOOKMARK, YELLOW, GREEN, BLUE, PINK }
    val place: Place get() = Place(part, from)
}

/** A part of a page, each side from 0 to 1. */
@Serializable
data class MarkBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** A line of a PDF's contents. */
@Serializable
data class PdfLine(val title: String, val page: Int, val depth: Int = 0)

/** What was read on one day: [day] as 2026-12-29. */
@Serializable
data class ReadDay(val day: String, val seconds: Long = 0, val letters: Long = 0)

/** Where you are in a book, and what you marked in it. */
@Serializable
data class BookReading(
    val title: String = "", val author: String = "", val place: Place = Place(), val far: Double = 0.0, /** When this place was reached. */ val at: Long = 0,
    /** On which device: "PC" or "phone". */ val on: String = "", val marks: List<Mark> = emptyList(), /** Reading on this device only. */ val days: List<ReadDay> = emptyList(), /** When the last page was reached. */ val finishedAt: Long? = null,
) {
    val shown: List<Mark> get() = marks.filter { !it.off }.sortedWith(compareBy({ it.place }, { it.kind }))

    fun with(m: Mark): BookReading = copy(marks = marks.filter { it.id != m.id } + m)

    /** Adds what [other], the same book on the other device, has that's newer. The days stay apart. */
    fun plus(other: BookReading): BookReading {
        val later = if (other.at > at) other else this
        val all = (marks + other.marks).groupBy { it.id }.map { (_, l) -> l.maxWith(compareBy({ it.at }, { it.off })) }.sortedBy { it.made }
        return copy(title = title.ifEmpty { other.title }, author = author.ifEmpty { other.author }, place = later.place, far = later.far, at = later.at, on = later.on, marks = all, finishedAt = listOfNotNull(finishedAt, other.finishedAt).minOrNull())
    }

    /** Adds time to a day. */
    fun read(day: String, seconds: Long, letters: Long): BookReading = copy(days = days.filter { it.day != day } + (days.firstOrNull { it.day == day } ?: ReadDay(day)).let { it.copy(seconds = it.seconds + seconds, letters = it.letters + letters) })
}

/** `sync/reading-pc.json` and `sync/reading-phone.json`: each device writes its own and reads the other's. By the id of the book file. */
@Serializable
data class ReadingFile(
    val v: Int = 1, val books: Map<String, BookReading> = emptyMap(),
    /** The PC: how the phone reaches it at home, and the books it should fetch, with when each was sent. */ val server: BookServerInfo? = null, val send: Map<String, Long> = emptyMap(),
    /** The PC: the books the phone should take off, with when that was asked. */ val take: Map<String, Long> = emptyMap(),
    /** The PC: the contents of the PDFs that go to the phone, which can't read them itself. */ val contents: Map<String, List<PdfLine>> = emptyMap(),
    /** The phone: the books it asks for, those it has, and what was sent that it's done with. */ val want: Set<String> = emptySet(), val have: Set<String> = emptySet(), val done: Map<String, Long> = emptyMap(),
) {
    fun toJson(): String = SyncFiles.json.encodeToString(serializer(), this)

    /** With what the other device knows; its days are left out, as they're in its own file. */
    fun plus(other: ReadingFile): ReadingFile = copy(books = books + other.books.mapValues { (id, b) -> books[id]?.plus(b) ?: b.copy(days = emptyList()) })

    companion object {
        const val PC = "sync/reading-pc.json"
        const val PHONE = "sync/reading-phone.json"
        fun parse(text: String?): ReadingFile? = text?.let { runCatching { SyncFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** How the pages look. Kept on each device, since their screens differ. */
@Serializable
data class ReaderLook(
    val font: Font = Font.LITERATA, /** In sp. */ val size: Int = 19, /** Line spacing against the normal one. */ val lines: Float = 1.45f, /** Room beside the text, 0 to 4. */ val margin: Int = 2,
    val justify: Boolean = true, val hyphens: Boolean = true, val bold: Boolean = false, val paper: Paper = Paper.WHITE, /** The pages when the system is dark. */ val night: Paper = Paper.DARK,
    /** 0 to 1, or null for that of the system. */ val brightness: Float? = null, val scroll: Boolean = false, /** Two pages side by side when there's room. */ val twoPages: Boolean = true,
    /** Turn pages with the volume keys. */ val volumeKeys: Boolean = true, val lockRotation: Boolean = false, val animate: Boolean = true, val footer: Footer = Footer.PAGES,
    /** What a tap at the sides does. */ val taps: Taps = Taps.SIDES, /** A finger sliding along the left edge sets the brightness. */ val edgeLight: Boolean = true, /** The time above the page; null for where the system's own is hidden. */ val clock: Boolean? = null,
    /** The pages of a PDF without their white edges. */ val trim: Boolean = true,
    /** The slider through the book, below the page while the menu is open. */ val slider: Boolean = true,
    /** The guide to the controls was seen. */ val guided: Boolean = false,
) {
    enum class Font(val label: String) { LITERATA("Literata"), ATKINSON("Atkinson"), SERIF("Serif"), SANS("Sans") }
    enum class Paper(val label: String) { WHITE("White"), CREAM("Cream"), SEPIA("Sepia"), GREY("Grey"), DARK("Dark"), BLACK("Black") }
    enum class Footer(val label: String) { PAGES("Pages left in chapter"), TIME("Time left in chapter"), BOOK("Time left in book"), PLACE("Page in book"), NONE("Nothing") }
    enum class Taps(val label: String) {
        SIDES("Left back, right on"), ONWARD("Both sides on"), SWAPPED("Left on, right back");
        /** Which way a tap at one side turns: -1 or 1. */
        fun way(left: Boolean): Int = when (this) { SIDES -> if (left) -1 else 1; ONWARD -> 1; SWAPPED -> if (left) 1 else -1 }
    }

    companion object {
        val SIZES = listOf(12, 13, 14, 15, 16, 17, 18, 19, 20, 22, 24, 26, 28, 31, 34, 38, 42, 48)
        /** Letters on a page of a paper book, for page numbers that stay the same whatever the size of the text. */
        const val PAGE = 1_600
        val LINES = listOf(1.2f, 1.3f, 1.45f, 1.6f, 1.8f)
    }
}

/** How fast you read, from the pages turned: letters per minute. */
@Serializable
data class ReadingPace(val perMinute: Double = 1_300.0, val pages: Int = 0) {
    /** A page of [letters] took [ms]. Glances and pages left open don't count. */
    fun page(letters: Int, ms: Long): ReadingPace {
        if (letters < 200 || ms < 4_000 || ms > 10 * 60_000L) return this
        val now = letters * 60_000.0 / ms
        if (now < 150 || now > 6_000) return this
        val weight = if (pages < 20) 1.0 / (pages + 2) else .05
        return ReadingPace(perMinute * (1 - weight) + now * weight, pages + 1)
    }
    fun minutes(letters: Long): Int = kotlin.math.ceil(letters / perMinute).toInt()

    companion object {
        fun words(minutes: Int): String = when { minutes < 1 -> "less than a minute"; minutes < 60 -> "$minutes min"; else -> "${minutes / 60} h" + (minutes % 60).let { if (it == 0) "" else " $it min" } }
    }
}

/** Width and height of a picture, from its first bytes. */
object PictureSize {
    fun of(b: ByteArray): Pair<Int, Int>? {
        fun u(i: Int) = b[i].toInt() and 0xFF
        fun be(i: Int) = u(i) shl 8 or u(i + 1)
        fun le(i: Int) = u(i + 1) shl 8 or u(i)
        fun word(i: Int, s: String) = b.size >= i + s.length && s.indices.all { u(i + it) == s[it].code }
        return runCatching {
            when {
                word(1, "PNG") -> (be(16) shl 16 or be(18)) to (be(20) shl 16 or be(22))
                word(0, "GIF8") -> le(6) to le(8)
                word(0, "BM") -> le(18) to le(22)
                word(0, "RIFF") && word(8, "WEBPVP8X") -> (le(24) or (u(26) shl 16)) + 1 to (le(27) or (u(29) shl 16)) + 1
                word(0, "RIFF") && word(8, "WEBPVP8L") -> (le(21) and 0x3FFF) + 1 to ((le(22) shr 6 or (u(24) and 0xF shl 10)) and 0x3FFF) + 1
                word(0, "RIFF") && word(8, "WEBPVP8 ") -> (le(26) and 0x3FFF) to (le(28) and 0x3FFF)
                u(0) == 0xFF && u(1) == 0xD8 -> {
                    var i = 2
                    var found: Pair<Int, Int>? = null
                    while (found == null && i + 9 < b.size) {
                        if (u(i) != 0xFF) { i++; continue }
                        val m = u(i + 1)
                        when { m == 0xFF -> i++; m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC -> found = be(i + 7) to be(i + 5); m in 0xD0..0xD9 || m == 1 -> i += 2; else -> i += 2 + be(i + 2) }
                    }
                    found
                }
                else -> null
            }
        }.getOrNull()?.takeIf { it.first in 1..30_000 && it.second in 1..30_000 }
    }
}
