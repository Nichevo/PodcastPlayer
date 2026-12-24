package app.podcastplayer.core.audio

import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.pc.PcPerson
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs
import kotlin.math.roundToInt

/** How a voice got its name. */
enum class NameSource {
    /** The listener said so. */
    LISTENER,
    /** It sounds like a voice saved for this show. */
    SHOW,
    /** The publisher's transcript or the PC's language model says who speaks when. */
    TRANSCRIPT,
    /** They say their own name. */
    INTRODUCED,
    /** The only name left for the only voice left. */
    LEFT_OVER,
}

data class VoiceName(
    val name: String,
    val source: NameSource,
    val host: Boolean = false,
    /** How many of the show's episodes this voice was heard in, for [NameSource.SHOW]. */
    val episodes: Int = 0,
) {
    /** Worked out rather than heard or told: shown as "likely". */
    val likely: Boolean get() = source == NameSource.LEFT_OVER
}

/** A voice saved for a show (or for one episode, when the listener named it there). */
@Serializable
data class SavedVoice(
    val name: String,
    /** The voice itself: a voiceprint, one byte per number, in base 64. */
    val print: String,
    val host: Boolean = false,
    /** Named by the listener, so never renamed or replaced by a guess. */
    val confirmed: Boolean = false,
    /** Keys of the episodes it was heard in (the latest [VoiceBook.MAX_EPISODES]). */
    val episodes: List<String> = emptyList(),
    val updatedAt: Long = 0,
) {
    val voice: FloatArray get() = VoiceBook.unpack(print)
}

/**
 * The voices a show is known by. Once a host has been named in one episode, later episodes
 * recognise them by voice, whatever is or isn't said. Kept on the listener's own devices.
 */
@Serializable
data class VoiceBook(
    val voices: List<SavedVoice> = emptyList(),
    /** Names taken out (renamed or wrong) and when, so another device doesn't bring them back. */
    val removed: Map<String, Long> = emptyMap(),
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    /**
     * The voices to go by: hosts, and whoever the listener named. Earlier versions also saved
     * anyone who said their name, such as a listener with a recorded question.
     */
    val sure: List<SavedVoice> get() = voices.filter { it.confirmed || it.host }

    /** Saves [voice] as [name], or adds this episode's hearing of it to what's known. */
    fun with(name: String, voice: FloatArray, episode: String, host: Boolean, confirmed: Boolean, now: Long): VoiceBook {
        val old = voices.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val alike = old?.let { alike(it.voice, voice) } ?: 1f
        val unlike = alike < SAME_VOICE
        if (old != null && episode in old.episodes && (old.confirmed || !confirmed) && !(confirmed && unlike)) return this
        val print = when {
            old == null -> voice
            // The listener named a voice unlike the one saved: theirs is right.
            unlike -> if (confirmed) voice else return this
            episode in old.episodes -> old.voice
            // Close, but perhaps someone who only sounds like them: the saved voice doesn't drift that way.
            alike < SURELY_SAME && !confirmed -> old.voice
            else -> {
                val n = old.episodes.size.coerceIn(1, 20)
                val was = old.voice
                VoicePrints.unit(FloatArray(was.size) { was[it] * n + voice[it] })
            }
        }
        val saved = SavedVoice(
            name = old?.name ?: name,
            print = pack(print),
            host = host || old?.host == true,
            confirmed = confirmed || old?.confirmed == true,
            // What was heard before was someone else, when the voice is a different one.
            episodes = (if (unlike) listOf(episode) else old?.episodes.orEmpty() - episode + episode).takeLast(MAX_EPISODES),
            updatedAt = now,
        )
        return copy(
            voices = (voices.filter { it !== old } + saved).sortedByDescending { it.updatedAt }.take(MAX_VOICES),
            removed = removed.filterKeys { !it.equals(name, ignoreCase = true) },
        )
    }

    fun without(name: String, now: Long): VoiceBook =
        if (voices.none { it.name.equals(name, ignoreCase = true) }) this
        else VoiceBook(voices.filterNot { it.name.equals(name, ignoreCase = true) }, removed + (name to now))

    /** Both devices' knowledge: the newer of each voice, less what either has taken out since. */
    fun mergedWith(other: VoiceBook): VoiceBook {
        val gone = (removed.keys + other.removed.keys).associateWith { maxOf(removed[it] ?: 0, other.removed[it] ?: 0) }
        val kept = (voices + other.voices).groupBy { it.name.lowercase() }
            // The listener's word outranks a newer guess.
            .map { (_, same) ->
                val best = same.maxWith(compareBy({ it.confirmed }, { it.updatedAt }))
                val heard = same.flatMap { it.episodes }.distinct().takeLast(MAX_EPISODES)
                if (heard.size == best.episodes.size) best else best.copy(episodes = heard)
            }
            .filter { v -> gone.none { (n, at) -> n.equals(v.name, ignoreCase = true) && at >= v.updatedAt } }
            .sortedWith(compareByDescending<SavedVoice> { it.updatedAt }.thenBy { it.name })
        return VoiceBook(kept.take(MAX_VOICES), gone.filterKeys { n -> kept.none { it.name.equals(n, ignoreCase = true) } })
    }

    companion object {
        /**
         * How alike two whole-episode voices are when they're one person. Measured on labelled
         * recordings (VoxConverse): the same person is above 0.8, also across recordings, and
         * different people are nearly always below 0.5.
         */
        const val SAME_VOICE = 0.65f
        /** One person for certain: two people who sound alike don't get this close. */
        const val SURELY_SAME = 0.8f
        const val MAX_EPISODES = 50
        private const val MAX_VOICES = 60
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        private val books = MapSerializer(String.serializer(), serializer())

        fun parse(text: String?): VoiceBook? = text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }

        /** Books by feed address, as shared between the phone and the PC. */
        fun allToJson(all: Map<String, VoiceBook>): String = json.encodeToString(books, all)
        fun parseAll(text: String?): Map<String, VoiceBook>? = text?.let { runCatching { json.decodeFromString(books, it) }.getOrNull() }

        fun alike(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            var s = 0f
            for (d in a.indices) s += a[d] * b[d]
            return s
        }

        @OptIn(ExperimentalEncodingApi::class)
        fun pack(v: FloatArray): String {
            val top = v.maxOfOrNull { abs(it) }?.coerceAtLeast(1e-9f) ?: 1f
            return Base64.encode(ByteArray(v.size) { (v[it] / top * 127).roundToInt().toByte() })
        }

        @OptIn(ExperimentalEncodingApi::class)
        fun unpack(s: String): FloatArray {
            val b = runCatching { Base64.decode(s) }.getOrDefault(ByteArray(0))
            return VoicePrints.unit(FloatArray(b.size) { b[it].toFloat() })
        }
    }
}

/** What's known about an episode that can say who is in it. */
data class EpisodeClues(
    val podcastTitle: String = "",
    val author: String = "",
    val title: String = "",
    /** The show notes as plain text. */
    val notes: String = "",
    /** The transcript, when its times match the audio. */
    val lines: List<TranscriptSegment> = emptyList(),
    val ads: List<AdSegment> = emptyList(),
    /** From the PC's language model or the feed's person tags. */
    val people: List<PcPerson> = emptyList(),
)

/** Puts names to an episode's voices. */
object VoiceNaming {
    /** Names for [summary]'s voices, by voice. Voices nobody can name are left out. */
    fun name(summary: VoiceSummary, clues: EpisodeClues, book: VoiceBook, chosen: List<SavedVoice> = emptyList()): Map<Int, VoiceName> {
        val out = HashMap<Int, VoiceName>()
        fun free(name: String) = out.values.none { samePerson(it.name, name) }

        // 1. What the listener said, then the show's known voices: best match first, one voice per name.
        fun recognise(saved: List<SavedVoice>, source: NameSource) {
            val prints = saved.map { it to it.voice }
            val pairs = summary.centres.flatMapIndexed { v, c -> prints.map { (s, p) -> Triple(v, s, VoiceBook.alike(c, p)) } }
            for ((v, s, _) in pairs.filter { it.third >= VoiceBook.SAME_VOICE }.sortedByDescending { it.third }) {
                // The listener may give two voices one name: they were one person all along.
                if (v !in out && (source == NameSource.LISTENER || free(s.name))) out[v] = VoiceName(s.name, source, s.host, s.episodes.size)
            }
        }
        recognise(chosen, NameSource.LISTENER)
        recognise(book.sure, NameSource.SHOW)

        // 2. Who is heard at the moments a name is tied to. The publisher's labels say it outright.
        val intros = introductions(clues.lines, clues.ads, clues.podcastTitle)
        val openers = intros.filter { it.opensShow }.map { it.name }
        val hosts = clues.people.filter { it.host }.map { it.name } + openers
        fun isHost(name: String) = hosts.any { samePerson(it, name) } || mentions(clues.podcastTitle, name) || mentions(clues.author, name)
        class Vote(val voice: Int, val name: String, val weight: Int, val source: NameSource)
        fun place(votes: List<Vote>) {
            for (v in votes.sortedWith(compareByDescending<Vote> { isHost(it.name) }.thenByDescending { it.weight })) {
                if (v.voice !in out && free(v.name)) out[v.voice] = VoiceName(v.name, v.source, isHost(v.name))
            }
        }
        /** The voice with more than half of the weight of what was heard, if there is one. */
        fun clear(heard: List<Pair<Int, Int>>): Pair<Int, Int>? {
            val sums = heard.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
            return sums.entries.firstOrNull { it.value * 2 > sums.values.sum() }?.toPair()
        }
        val labelled = clues.lines.filter { it.speaker?.let(::isName) == true }.groupBy({ it.speaker!!.trim() }, { (it.startMs + it.endMs) / 2 })
        place(labelled.mapNotNull { (name, times) ->
            clear(times.mapNotNull { t -> summary.voiceAt(t)?.let { it to 1 } })?.let { (v, w) -> Vote(v, name, w, NameSource.TRANSCRIPT) }
        })

        // Then "I'm …" and the model's lines, weighed together: one short introduction alone can fall in
        // the wrong voice, and a listener's recorded question goes to whichever voice is nearest. So
        // where the people are known, someone else saying their name isn't one of them.
        val said = intros.filter { i -> clues.people.isEmpty() || isHost(i.name) || clues.people.any { samePerson(it.name, i.name) } }
        val names = (clues.people.map { it.name } + said.map { it.name })
            .fold(emptyList<String>()) { l, n -> if (l.any { samePerson(it, n) }) l else l + n }
        place(names.mapNotNull { name ->
            val own = said.filter { samePerson(it.name, name) }.mapNotNull { summary.voiceAt(it.atMs) }
            val told = clues.people.filter { samePerson(it.name, name) }.flatMap { it.spoken }.mapNotNull { summary.voiceAt(it) }
            clear(own.map { it to 2 } + told.map { it to 1 })?.let { (v, w) -> Vote(v, name, w, if (v in own) NameSource.INTRODUCED else NameSource.TRANSCRIPT) }
        })

        // 3. One voice and one name left over: they probably belong together.
        val unnamed = (0 until summary.voices).filter { it !in out }
        val known = clues.people.map { it.name } + guests(clues)
        val left = known.filter { free(it) }.fold(emptyList<String>()) { l, n -> if (l.any { samePerson(it, n) }) l else l + n }
        if (unnamed.size == 1 && left.size == 1) out[unnamed[0]] = VoiceName(left[0], NameSource.LEFT_OVER, isHost(left[0]))
        return out
    }

    /** Names worth offering when the listener names a voice, most likely first. */
    fun suggestions(clues: EpisodeClues, book: VoiceBook): List<String> =
        (clues.people.map { it.name } + introductions(clues.lines, clues.ads, clues.podcastTitle).map { it.name } + guests(clues) +
            book.sure.sortedByDescending { it.episodes.size }.map { it.name })
            .fold(emptyList<String>()) { l, n -> if (l.any { samePerson(it, n) }) l else l + n }
            .take(8)

    /**
     * What this episode teaches the show's [book]: hosts who were named with some certainty, and
     * another hearing of voices it already knows. Guests are only saved when the listener asks.
     */
    fun learn(book: VoiceBook, summary: VoiceSummary, names: Map<Int, VoiceName>, clues: EpisodeClues, episode: String, now: Long): VoiceBook {
        var b = book
        for ((v, n) in names) {
            val voice = summary.centres.getOrNull(v) ?: continue
            val heard = n.source == NameSource.SHOW || n.source == NameSource.TRANSCRIPT || n.source == NameSource.INTRODUCED
            if (heard && (n.host || n.source == NameSource.SHOW)) b = b.with(n.name, voice, episode, n.host, confirmed = false, now)
        }
        return b
    }

    /** A word of a name. A full stop only belongs to it after an initial or a title: "I'm Ann Lee. And" ends at Lee. */
    private const val WORD = """(?:\p{Lu}\.|(?:Dr|Mr|Mrs|Ms|St)\.|\p{Lu}[\p{L}'’-]*)"""
    private val intro = Regex("""\b(?:I'm|I’m|I am|[Mm]y name is|[Mm]y name's)\s+($WORD(?:\s+$WORD){1,2})""")
    private val pair = Regex("""(?=(?<![\p{L}'’-])($WORD\s+$WORD))""")
    private val guestCue = Regex(
        """(?i)\b(guests?|join(s|ed|ing)?|welcome|with (me|us)|(talk|speak|chat|sit)(s|ing)? (down )?(to|with)|conversation with|interview(s|ed|ing)?|thank(s| you)[^.?!]{0,30}for)\b""",
    )
    private val notNames = setOf(
        "the", "a", "an", "of", "in", "on", "and", "or", "for", "to", "is", "are", "was", "why", "how", "what", "who", "when", "where", "with", "new", "united",
        "white", "house", "street", "court", "party", "state", "states", "city", "bank", "university", "episode", "part", "podcast", "show", "news", "times",
        "president", "senator", "professor", "doctor", "dr", "mr", "mrs", "ms", "ceo", "today", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    )

    /** Someone saying their own name. [opensShow]: while opening the show, as its host does. */
    internal data class Introduction(val name: String, val atMs: Long, val opensShow: Boolean)

    /** Before a recorded question: "let's listen", "a question from a listener". */
    private val callerCue = Regex("""(?i)\b(let's (listen|hear|take a listen)|let’s (listen|hear|take a listen)|(question|voicemail|voice memo|message|call) (from|comes)|callers?|next question|listener (mail|question)s?)\b""")
    private val openCue = Regex("""(?i)\b(your hosts?|welcome (back )?to)\b""")
    private const val OPENING_MS = 10 * 60_000L

    /**
     * Who says their own full name, and when. Ads are left out (their voices aren't in the show),
     * and so are listeners whose recorded questions are played.
     */
    internal fun introductions(lines: List<TranscriptSegment>, ads: List<AdSegment>, podcast: String = ""): List<Introduction> {
        val out = ArrayList<Introduction>()
        lines.forEachIndexed { i, l ->
            if (!l.timed || l.text.isEmpty()) return@forEachIndexed
            for (m in intro.findAll(l.text)) {
                // The middle of the words: the start may still be the last speaker.
                val at = l.startMs + (l.endMs - l.startMs) * (m.range.first + m.range.last) / 2 / l.text.length
                val name = tidy(m.groupValues[1])
                if (!isName(name) || name.split(' ').any { it.lowercase() in notNames } || ads.any { at in it }) continue
                val before = lines.getOrNull(i - 1)?.text.orEmpty() + " " + l.text.take(m.range.first)
                val opens = at < OPENING_MS && (openCue.containsMatchIn(l.text) || podcast.isNotBlank() && mentions(before, podcast))
                if (!opens && callerCue.containsMatchIn(before)) continue
                out += Introduction(out.firstOrNull { samePerson(it.name, name) }?.name ?: name, at, opens)
            }
        }
        // Two hosts opening the show together: "I'm Ann Lee. And I'm Bo Diaz."
        return out.map { a -> if (a.opensShow || out.none { it.opensShow && a.atMs - it.atMs in 0..8_000 }) a else a.copy(opensShow = true) }
    }

    /** People in the episode's title who are welcomed or introduced as a guest near the start of the transcript. */
    internal fun guests(clues: EpisodeClues): List<String> {
        val early = clues.lines.take(clues.lines.size / 4 + 10)
        return pair.findAll(clues.title).map { tidy(it.groupValues[1]) }
            .filter { n -> isName(n) && n.split(' ').none { it.lowercase() in notNames } && !mentions(clues.podcastTitle, n) }
            .filter { n -> early.any { l -> mentions(l.text, n) && guestCue.containsMatchIn(l.text) } }
            .distinct().toList()
    }

    /** A person's name rather than "Speaker 2" or "Host". */
    fun isName(s: String): Boolean {
        val w = s.trim().split(Regex("\\s+"))
        return w.size in 1..5 && s.trim().length in 2..60 && s.trim().first().isUpperCase() && s.none { it.isDigit() } &&
            w.none { it.lowercase().trimEnd(':') in setOf("speaker", "host", "guest", "narrator", "announcer", "interviewer", "voice", "unknown", "cohost", "co-host", "audience", "caller") }
    }

    private fun tidy(s: String) = s.trim().trimEnd('.', ',', '-', '\'', '’').removeSuffix("'s").removeSuffix("’s").replace(Regex("\\s+"), " ")

    /** "Maya" and "Maya Torres", or the same name written differently. */
    internal fun samePerson(a: String, b: String): Boolean {
        val x = a.lowercase().split(' ', '-').filter { it.isNotEmpty() }
        val y = b.lowercase().split(' ', '-').filter { it.isNotEmpty() }
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.size == 1 || y.size == 1) return x.first() == y.first()
        return x.first() == y.first() && x.last() == y.last()
    }

    private fun mentions(text: String, name: String) = Regex("(?i)(?<!\\p{L})" + Regex.escape(name) + "(?!\\p{L})").containsMatchIn(text)
}

/** A piece of the transcript said by one voice; long lines with two people in them are split. */
data class SpokenLine(
    val segment: TranscriptSegment,
    /** The voice, [VoiceTurn.AD], or null when it isn't known. */
    val voice: Int?,
)

object SpokenLines {
    private val sentence = Regex("""[^.!?…]+(?:[.!?…]+["'”’)\]]*|$)\s*""")
    /** Shorter pieces are too quick to place by themselves (a print covers two seconds). */
    private const val MIN_MS = 1_500L

    /** Who says each line. A line the voices split in two is cut between sentences. */
    fun of(lines: List<TranscriptSegment>, summary: VoiceSummary): List<SpokenLine> {
        val out = ArrayList<SpokenLine>()
        for (l in lines) {
            if (!l.timed) { out += SpokenLine(l, null); continue }
            val end = maxOf(l.endMs, l.startMs + 1)
            val whole = summary.mostlyAt(l.startMs, end)
            val parts = sentence.findAll(l.text).toList()
            if (l.speaker != null || parts.size < 2 || whole == null) { out += SpokenLine(l, whole); continue }
            fun time(char: Int) = l.startMs + (end - l.startMs) * char / l.text.length
            val pieces = ArrayList<SpokenLine>()
            for (p in parts) {
                val from = time(p.range.first)
                val to = time(p.range.last + 1)
                val v = (if (to - from >= MIN_MS) summary.mostlyAt(from, to) else null) ?: pieces.lastOrNull()?.voice ?: whole
                val last = pieces.lastOrNull()
                if (last != null && last.voice == v) {
                    pieces[pieces.lastIndex] = last.copy(segment = last.segment.copy(endMs = to, text = last.segment.text + p.value))
                } else pieces += SpokenLine(TranscriptSegment(from, to, p.value), v)
            }
            pieces.mapTo(out) { it.copy(segment = it.segment.copy(text = it.segment.text.trim())) }
        }
        return out
    }
}
