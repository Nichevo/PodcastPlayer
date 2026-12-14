package app.podcastplayer.core.discovery

import app.podcastplayer.core.feed.Person
import app.podcastplayer.core.util.Rfc822Date
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where a guest-search result came from. */
enum class GuestSource { LIBRARY, PODCAST_INDEX, APPLE }

/**
 * How sure we are that the person is on the episode, strongest first. A podcast:person tag is the
 * publisher saying so; a name in the title usually means a guest; a name only in the description or
 * transcript may just be a mention.
 */
enum class GuestMatch(val label: String) {
    TAGGED("Listed as a guest"),
    TITLE("Named in the title"),
    DESCRIPTION("Named in the show notes"),
    TRANSCRIPT("Mentioned in the transcript"),
}

/** One episode that may feature the person searched for, from the library or a directory. */
@Serializable
data class GuestEpisode(
    val title: String,
    val podcastTitle: String,
    val feedUrl: String,
    val audioUrl: String,
    val guid: String? = null,
    val publishedAtMillis: Long? = null,
    val durationSeconds: Long? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val source: GuestSource,
    val match: GuestMatch,
    /** The person's role when tagged (host, guest…). */
    val role: String? = null,
    /** Set when the episode is already in the library. */
    val episodeId: Long? = null,
)

/** Matching names in text, decoding directory responses and merging results. */
object GuestSearch {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val tag = Regex("""<[^>]+>""")

    /** Lowercase words with accents and punctuation stripped: "José O'Brien" -> "jose o brien". */
    fun normalize(text: String): String =
        nonWord.replace(foldAccents(tag.replace(text, " ").lowercase()), " ").trim()

    private fun foldAccents(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(ACCENTS[c] ?: c)
        return sb.toString()
    }

    private val ACCENTS: Map<Char, Char> = buildMap {
        "àáâãäåā" .forEach { put(it, 'a') }
        "çćč".forEach { put(it, 'c') }
        "èéêëēė".forEach { put(it, 'e') }
        "ìíîïī".forEach { put(it, 'i') }
        "ñń".forEach { put(it, 'n') }
        "òóôõöøō".forEach { put(it, 'o') }
        "ùúûüū".forEach { put(it, 'u') }
        "ýÿ".forEach { put(it, 'y') }
        "šś".forEach { put(it, 's') }
        "žźż".forEach { put(it, 'z') }
        put('ł', 'l')
    }

    /** True when the whole name appears in [text] as words ("Ann Lee" doesn't match "Joanne Leeds"). */
    fun mentions(text: String?, name: String): Boolean {
        if (text.isNullOrBlank()) return false
        val n = normalize(name)
        if (n.isEmpty()) return false
        return " ${normalize(text)} ".contains(" $n ")
    }

    /** True when a tagged person is this name (ignoring case, accents and punctuation). */
    fun samePerson(person: String, name: String): Boolean {
        val a = normalize(person)
        return a.isNotEmpty() && a == normalize(name)
    }

    /** The strongest reason to show an episode for [name], or null if nothing ties it to the name. */
    fun match(name: String, persons: List<Person>, title: String?, description: String?): GuestMatch? = when {
        persons.any { samePerson(it.name, name) } -> GuestMatch.TAGGED
        mentions(title, name) -> GuestMatch.TITLE
        mentions(description, name) -> GuestMatch.DESCRIPTION
        else -> null
    }

    // ---------- Directory responses ----------

    @Serializable private data class PiPersonResponse(val items: List<PiItem> = emptyList())
    @Serializable private data class PiItem(
        val title: String? = null,
        val description: String? = null,
        val guid: String? = null,
        val datePublished: Long? = null,
        val enclosureUrl: String? = null,
        val duration: Long? = null,
        val image: String? = null,
        val feedImage: String? = null,
        val feedUrl: String? = null,
        val feedTitle: String? = null,
        val persons: List<PiPerson> = emptyList(),
    )
    @Serializable private data class PiPerson(val name: String? = null, val role: String? = null)

    /**
     * Podcast Index search/byperson: episodes whose person tags, title or description name the
     * person. Each is checked again here so the label says why it matched.
     */
    fun podcastIndexPerson(body: String, name: String): List<GuestEpisode> =
        json.decodeFromString<PiPersonResponse>(body).items.mapNotNull { i ->
            val audio = i.enclosureUrl?.ifBlank { null } ?: return@mapNotNull null
            val feed = i.feedUrl?.ifBlank { null } ?: return@mapNotNull null
            val title = i.title ?: return@mapNotNull null
            val tagged = i.persons.firstOrNull { it.name != null && samePerson(it.name, name) }
            val match = when {
                tagged != null -> GuestMatch.TAGGED
                mentions(title, name) -> GuestMatch.TITLE
                mentions(i.description, name) -> GuestMatch.DESCRIPTION
                // Podcast Index matched it on its person index, which we can't see: trust it as a tag.
                else -> GuestMatch.TAGGED
            }
            GuestEpisode(
                title = title,
                podcastTitle = i.feedTitle ?: feed,
                feedUrl = feed,
                audioUrl = audio,
                guid = i.guid,
                publishedAtMillis = i.datePublished?.takeIf { it > 0 }?.times(1000),
                durationSeconds = i.duration?.takeIf { it > 0 },
                description = i.description,
                imageUrl = i.image?.ifBlank { null } ?: i.feedImage?.ifBlank { null },
                source = GuestSource.PODCAST_INDEX,
                match = match,
                role = tagged?.role,
            )
        }

    @Serializable private data class AppleResponse(val results: List<AppleEpisode> = emptyList())
    @Serializable private data class AppleEpisode(
        val trackName: String? = null,
        val collectionName: String? = null,
        val feedUrl: String? = null,
        val episodeUrl: String? = null,
        val episodeGuid: String? = null,
        val releaseDate: String? = null,
        val trackTimeMillis: Long? = null,
        val description: String? = null,
        val shortDescription: String? = null,
        val artworkUrl600: String? = null,
        val artworkUrl160: String? = null,
    )

    /**
     * Apple's episode search (entity=podcastEpisode) is a loose keyword search, so only episodes that
     * really name the person in the title or description are kept.
     */
    fun appleEpisodes(body: String, name: String): List<GuestEpisode> =
        json.decodeFromString<AppleResponse>(body).results.mapNotNull { a ->
            val audio = a.episodeUrl?.ifBlank { null } ?: return@mapNotNull null
            val feed = a.feedUrl?.ifBlank { null } ?: return@mapNotNull null
            val title = a.trackName ?: return@mapNotNull null
            val description = a.description ?: a.shortDescription
            val match = when {
                mentions(title, name) -> GuestMatch.TITLE
                mentions(description, name) -> GuestMatch.DESCRIPTION
                else -> return@mapNotNull null
            }
            GuestEpisode(
                title = title,
                podcastTitle = a.collectionName ?: feed,
                feedUrl = feed,
                audioUrl = audio,
                guid = a.episodeGuid,
                publishedAtMillis = a.releaseDate?.let { Rfc822Date.parseMillis(it) },
                durationSeconds = a.trackTimeMillis?.takeIf { it > 0 }?.div(1000),
                description = description,
                imageUrl = a.artworkUrl600 ?: a.artworkUrl160,
                source = GuestSource.APPLE,
                match = match,
            )
        }

    // ---------- Merging ----------

    private fun audioKey(url: String) = url.substringBefore('?').substringAfter("://").lowercase().trimEnd('/')
    private fun titleKey(e: GuestEpisode) = normalize(e.podcastTitle) + "|" + normalize(e.title)

    /**
     * Merges results from every source: one row per episode (same audio file, or same podcast and
     * episode title), keeping library copies first and the strongest match. Sorted by match
     * strength, then newest first.
     */
    fun merge(vararg lists: List<GuestEpisode>): List<GuestEpisode> {
        val all = lists.flatMap { it }.sortedWith(
            compareBy<GuestEpisode> { if (it.episodeId != null) 0 else 1 }.thenBy { it.source.ordinal }
        )
        val out = ArrayList<GuestEpisode>()
        val byAudio = HashMap<String, Int>()
        val byTitle = HashMap<String, Int>()
        for (e in all) {
            val ak = audioKey(e.audioUrl)
            val tk = titleKey(e)
            val at = byAudio[ak] ?: byTitle[tk]
            if (at != null) {
                val kept = out[at]
                // Keep the first copy (library before directory) but its strongest reason and role.
                if (e.match.ordinal < kept.match.ordinal || (kept.role == null && e.role != null)) {
                    out[at] = kept.copy(
                        match = if (e.match.ordinal < kept.match.ordinal) e.match else kept.match,
                        role = kept.role ?: e.role,
                    )
                }
                byAudio.getOrPut(ak) { at }
                byTitle.getOrPut(tk) { at }
                continue
            }
            out += e
            byAudio[ak] = out.lastIndex
            byTitle[tk] = out.lastIndex
        }
        return out.sortedWith(
            compareBy<GuestEpisode> { it.match.ordinal }.thenByDescending { it.publishedAtMillis ?: 0 }
        )
    }

    // ---------- Guessing names from titles ----------

    private val namePart = """\p{Lu}[\p{L}'’.-]*"""
    private val fullName = """$namePart(?:\s+(?:de|da|van|von|der|del|la|le|bin|al)?\s*$namePart){1,3}"""
    private val cues = listOf(
        // "with Jane Doe", "feat. Jane Doe", "Guest: Jane Doe"
        Regex("""(?:\b[Ww]ith|\b[Ff]eat\.?|\b[Ff]t\.?|\b[Ff]eaturing|\b[Gg]uests?:?|\b[Ii]nterview(?:ing|s)?)\s+($fullName)"""),
        // "Episode 4 - Jane Doe" at the end
        Regex("""[|:–—-]\s*($fullName)\s*$"""),
        // "Jane Doe: on sleep", "#12: Jane Doe — why we sleep"
        Regex("""(?:^|[|:–—]\s*)($fullName)\s*(?:[|:–—]|\s-\s)"""),
    )

    /** Words that end a name: "with Jane Doe On Sleep" suggests "Jane Doe". */
    private val stopWords = setOf(
        "part", "episode", "ep", "the", "a", "an", "live", "bonus", "q", "ask", "special", "season",
        "re", "best", "classic", "replay", "encore", "rebroadcast", "update", "news", "trailer",
        "why", "how", "what", "when", "where", "who", "we", "i", "you", "your", "our", "my", "his", "her",
        "their", "it", "its", "is", "are", "was", "be", "of", "and", "or", "to", "in", "on", "at", "for",
        "from", "by", "about", "this", "that", "these", "not", "no", "do", "does", "can", "will", "all",
        "new", "more", "vs", "and", "with", "after", "before", "into", "over", "under", "again",
        "show", "podcast", "interview", "conversation", "talk", "talks", "returns", "pt",
    )

    /**
     * Names a title seems to credit, such as "with Jane Doe", "feat. Jane Doe" or "Jane Doe: on
     * habits", for episodes whose feed doesn't tag people. Suggestions only: two to four
     * capitalised words, cut at the first common word.
     */
    fun guessNames(title: String): List<String> {
        val found = LinkedHashSet<String>()
        for (cue in cues) {
            for (m in cue.findAll(title)) {
                val words = m.groupValues[1].trim().split(Regex("""\s+"""))
                    .map { it.trimEnd('.', ',', ':', '’', '\'').removeSuffix("’s").removeSuffix("'s") }
                    .takeWhile { it.isNotEmpty() && it.lowercase().trimEnd('.') !in stopWords }
                if (words.size < 2 || words.size > 4) continue
                // Shouted words (NASA, LIVE) are rarely part of a person's name.
                if (words.any { w -> w.count { it.isLetter() } >= 3 && w.none { it.isLowerCase() } }) continue
                found += words.joinToString(" ")
            }
        }
        return found.toList()
    }
}
