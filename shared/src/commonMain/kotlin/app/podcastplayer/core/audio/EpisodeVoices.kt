package app.podcastplayer.core.audio

import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.core.pc.PcPerson
import app.podcastplayer.core.transcript.TranscriptSegment
import kotlinx.serialization.Serializable

/** What's saved about one episode's voices: who the PC's model says is in it, and what the listener named. */
@Serializable
data class EpisodeVoices(
    val people: List<PcPerson>? = null,
    val chosen: List<SavedVoice> = emptyList(),
) {
    fun toJson(): String = PcFiles.json.encodeToString(serializer(), this)

    companion object {
        fun parse(text: String?): EpisodeVoices? = text?.let { runCatching { PcFiles.json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** An episode's voices with their names, ready to show. */
data class NamedVoices(
    /** Voices that turned out to be one person are joined; a joined voice keeps no turns. */
    val summary: VoiceSummary,
    val names: Map<Int, VoiceName> = emptyMap(),
    /** Names to offer when the listener names a voice. */
    val suggestions: List<String> = emptyList(),
) {
    /** "Voice 2" until it has a name. */
    fun label(voice: Int): String = names[voice]?.name ?: "Voice ${voice + 1}"

    /** Naming needs voiceprints, to know the voice again. */
    fun canName(voice: Int): Boolean = voice in summary.centres.indices

    /** A good few seconds to hear who it is: the middle of the voice's longest turn. */
    fun sample(voice: Int): Long? =
        summary.turns.filter { it.voice == voice }.maxByOrNull { it.endMs - it.startMs }?.let { maxOf(it.startMs, (it.startMs + it.endMs) / 2 - SAMPLE_MS / 2) }

    companion object {
        const val SAMPLE_MS = 6_000L

        /** Names the voices, and what the show's [book] learned from it. */
        fun resolve(summary: VoiceSummary, clues: EpisodeClues, saved: EpisodeVoices, book: VoiceBook, episode: String, now: Long): Pair<NamedVoices, VoiceBook> {
            if (summary.centres.isEmpty()) return NamedVoices(summary) to book
            val names = VoiceNaming.name(summary, clues, book, saved.chosen)
            val learned = VoiceNaming.learn(book, summary, names, clues, episode, now)
            return NamedVoices(joined(summary, names), names, VoiceNaming.suggestions(clues, book)) to learned
        }

        /** Voices given the same name are one person: their turns go to whichever comes first. */
        private fun joined(s: VoiceSummary, names: Map<Int, VoiceName>): VoiceSummary {
            val first = HashMap<String, Int>()
            val to = (0 until s.voices).associateWith { v -> names[v]?.let { first.getOrPut(it.name.lowercase()) { v } } ?: v }
            if (to.all { (a, b) -> a == b }) return s
            val turns = ArrayList<VoiceTurn>()
            for (t in s.turns) {
                val v = to[t.voice] ?: t.voice
                val last = turns.lastOrNull()
                if (last != null && last.voice == v && t.startMs - last.endMs < 3_000) turns[turns.lastIndex] = last.copy(endMs = t.endMs)
                else turns += t.copy(voice = v)
            }
            return s.copy(turns = turns)
        }

        /**
         * The listener says [voice] is [name]. Returns what to save for the episode and the show:
         * the show remembers the voice when [remember] is set, and a name it had wrong is taken out,
         * also one the listener gave this voice before (a slip, or a spelling put right).
         */
        fun choose(
            now: NamedVoices, voice: Int, name: String, remember: Boolean,
            saved: EpisodeVoices, book: VoiceBook, episode: String, at: Long,
        ): Pair<EpisodeVoices, VoiceBook> {
            val print = now.summary.centres.getOrNull(voice) ?: return saved to book
            val tidy = name.trim().replace(Regex("\\s+"), " ")
            if (tidy.isEmpty()) return saved to book
            val chosen = SavedVoice(tidy, VoiceBook.pack(print), confirmed = true, updatedAt = at)
            /** Another voice here that the listener gave this name. */
            fun namesake(of: String): Int? =
                now.names.entries.firstOrNull { (v, n) -> v != voice && n.source == NameSource.LISTENER && n.name.equals(of, ignoreCase = true) }?.key
            var b = book
            val was = now.names[voice]?.name
            if (was != null && !was.equals(tidy, ignoreCase = true)) {
                // A confirmed name stays when this voice was only taken for that person's.
                b.voices.firstOrNull { it.name.equals(was, ignoreCase = true) && (!it.confirmed || VoiceBook.alike(it.voice, print) >= VoiceBook.SURELY_SAME) }?.let { wrong ->
                    b = b.without(wrong.name, at)
                    namesake(was)?.let { v -> b = b.with(wrong.name, now.summary.centres[v], episode, wrong.host, confirmed = true, now = at) }
                }
            }
            // A second voice with the same name says they're one person: the voice saved first will do.
            val known = namesake(tidy) != null && b.voices.any { it.name.equals(tidy, ignoreCase = true) }
            if (remember && !known) b = b.with(tidy, print, episode, host = now.names[voice]?.host == true, confirmed = true, now = at)
            return saved.copy(chosen = saved.chosen.filter { VoiceBook.alike(it.voice, print) < SAME_CHOICE } + chosen) to b
        }

        /** The very voice that was named before, not just one like it (two voices may share a name on purpose). */
        private const val SAME_CHOICE = 0.95f
    }
}

/** Who says a transcript line, as shown beside it. */
data class LinePerson(
    val label: String,
    /** Picks the colour; also the voice, when [fromVoice]. */
    val index: Int,
    /** Told by voice, so it can be named; otherwise it's the publisher's label. */
    val fromVoice: Boolean,
)

/** A transcript laid out by person. [who] matches [lines] one to one; null where it isn't known (or an ad). */
class PeopleTranscript(val lines: List<TranscriptSegment>, val who: List<LinePerson?>) {
    /** Everyone in it with their talking time, whoever talks most first. */
    val people: List<Pair<LinePerson, Long>> =
        lines.indices.mapNotNull { i -> who[i]?.let { it to (lines[i].endMs - lines[i].startMs).coerceAtLeast(0) } }
            .groupBy({ it.first }, { it.second }).map { (p, ms) -> p to ms.sum() }.sortedByDescending { it.second }

    companion object {
        /**
         * Null when there's nothing to tell apart. The publisher's own speaker labels are used when
         * there are any; otherwise the [voices], which need a transcript whose times match the audio.
         */
        fun of(lines: List<TranscriptSegment>, voices: NamedVoices?, timesMatch: Boolean): PeopleTranscript? {
            val labels = lines.mapNotNull { it.speaker?.trim()?.ifEmpty { null } }.distinct()
            val t = when {
                labels.size > 1 -> {
                    var current: LinePerson? = null
                    PeopleTranscript(lines, lines.map { l ->
                        l.speaker?.trim()?.ifEmpty { null }?.let { current = LinePerson(it, labels.indexOf(it), fromVoice = false) }
                        current
                    })
                }
                voices != null && timesMatch && voices.summary.centres.isNotEmpty() -> {
                    val spoken = SpokenLines.of(lines, voices.summary)
                    PeopleTranscript(spoken.map { it.segment }, spoken.map { s -> s.voice?.takeIf { it >= 0 }?.let { LinePerson(voices.label(it), it, fromVoice = true) } })
                }
                else -> return null
            }
            return t.takeIf { it.people.size > 1 || it.people.singleOrNull()?.let { (p, _) -> p.fromVoice && voices?.names?.containsKey(p.index) == true } == true }
        }
    }
}
