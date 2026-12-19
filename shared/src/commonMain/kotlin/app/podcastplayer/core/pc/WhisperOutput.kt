package app.podcastplayer.core.pc

import app.podcastplayer.core.transcript.WhisperModels
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Reads what whisper.cpp returns for one piece of audio: the server's "verbose_json"
 * (segments with start and end in seconds) or the command line's JSON output (offsets in ms).
 * Times are moved by [offsetMs], where the piece starts in the episode.
 */
object WhisperOutput {
    fun parse(text: String, offsetMs: Long): List<PcSegment> {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val out = ArrayList<PcSegment>()
        (root["segments"] as? JsonArray)?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val start = o.num("start") ?: return@forEach
            val end = o.num("end") ?: start
            add(out, offsetMs + (start * 1000).toLong(), offsetMs + (end * 1000).toLong(), o.str("text"))
        }
        if (out.isEmpty()) (root["transcription"] as? JsonArray)?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val offsets = o["offsets"] as? JsonObject ?: return@forEach
            val from = (offsets["from"] as? JsonPrimitive)?.longOrNull ?: return@forEach
            val to = (offsets["to"] as? JsonPrimitive)?.longOrNull ?: from
            add(out, offsetMs + from, offsetMs + to, o.str("text"))
        }
        return out
    }

    private fun add(out: MutableList<PcSegment>, start: Long, end: Long, text: String?) {
        // Whisper marks silence and music with tags like [MUSIC]; they aren't words.
        val t = WhisperModels.cleanText(text.orEmpty())
        if (t.isEmpty()) return
        out += PcSegment(start, maxOf(start, end), t)
    }

    private fun JsonObject.num(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.content
}
