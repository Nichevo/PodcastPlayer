package app.podcastplayer.core.reader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One kind of word ("Noun") and what it means then. */
data class Meaning(val kind: String, val meanings: List<String>)

/** Words in Wiktionary, the free dictionary. It's sent the word, nothing else. */
object Dictionary {
    fun url(word: String): String = "https://en.wiktionary.org/api/rest_v1/page/definition/" + word.trim().replace(' ', '_').encodeToByteArray().joinToString("") { b -> (b.toInt() and 0xFF).let { c -> if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "_-")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') } }

    /** Tries the word as it stands, small, and without the ending of a plural or a past. [fetch] gives null for a word that isn't there. */
    fun look(raw: String, fetch: (String) -> String?): List<Meaning> {
        val word = raw.trim().trim('.', ',', ';', ':', '!', '?', '"', '“', '”', '(', ')').replace('’', '\'').removeSuffix("'s").ifEmpty { return emptyList() }
        for (w in listOf(word.lowercase(), word).distinct()) {
            val found = parse(fetch(url(w)) ?: continue)
            // "plural of whale": what a whale is says more.
            val base = found.takeIf { it.isNotEmpty() && it.all { m -> m.meanings.all { t -> FORM.containsMatchIn(t) } } }?.firstNotNullOfOrNull { m -> FORM.find(m.meanings.first())?.groupValues?.get(1) }
            if (base != null && base != w) parse(fetch(url(base)).orEmpty()).let { if (it.isNotEmpty()) return found.map { m -> m.copy(meanings = m.meanings.take(1)) } + it }
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    private val FORM = Regex("""(?i)^(?:simple )?(?:plural|past|past participle|present participle|past tense|third-person singular|comparative|superlative|inflection|gerund)\b.{0,60}?\bof ([\p{L}'-]+)""")

    fun parse(json: String): List<Meaning> {
        val english = (runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject)?.get("en") as? JsonArray ?: return emptyList()
        return english.filterIsInstance<JsonObject>().mapNotNull { d ->
            val list = (d["definitions"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("definition") as? JsonPrimitive)?.contentOrNull }.map { Html.parse(it).text().trim() }.filter { it.isNotEmpty() }.take(5)
            if (list.isEmpty()) null else Meaning((d["partOfSpeech"] as? JsonPrimitive)?.contentOrNull.orEmpty(), list)
        }
    }
}
