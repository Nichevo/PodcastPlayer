package app.podcastplayer.core.pc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Another program (Forge) can ask the PC helper to keep off the graphics card by writing
 * `gpu-pause.json` next to its settings, and give the GPU back by deleting it. The helper
 * reports what it's doing in `gpu-state.json`. See docs/PC-HELPER.md for the full contract.
 */
data class GpuPause(
    val by: String = DEFAULT_BY,
    val reason: String? = null,
    /** When the pause ends by itself, epoch ms; null = until the file is deleted. */
    val untilMs: Long? = null,
    /** Stop running work straight away (true) or let the current piece finish (false). */
    val now: Boolean = true,
    /** Free graphics memory: drop the Whisper model and the Ollama models the helper loaded. */
    val unload: Boolean = true,
    /** The file's last-modified time. */
    val sinceMs: Long = 0,
) {
    fun active(nowMs: Long): Boolean = untilMs == null || nowMs < untilMs

    companion object {
        const val FILE = "gpu-pause.json"
        const val DEFAULT_BY = "another program"
        const val MAX_BY = 40
        const val MAX_REASON = 200

        /**
         * Reads the pause file. Any file counts as a pause: an empty or unreadable one uses the
         * defaults. A UTF-8 byte order mark is fine.
         */
        fun parse(text: String?, modifiedMs: Long): GpuPause {
            val body = text.orEmpty().removePrefix("\uFEFF").trim()
            val obj = (if (body.isEmpty()) null else runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }.getOrNull())
                ?: return GpuPause(sinceMs = modifiedMs)
            return GpuPause(
                by = obj.string("by")?.trim()?.take(MAX_BY)?.ifEmpty { null } ?: DEFAULT_BY,
                reason = obj.string("reason")?.trim()?.take(MAX_REASON)?.ifEmpty { null },
                untilMs = obj["until"]?.let { untilMs(it as? JsonPrimitive) },
                now = (obj["now"] as? JsonPrimitive)?.booleanOrNull ?: true,
                unload = (obj["unload"] as? JsonPrimitive)?.booleanOrNull ?: true,
                sinceMs = modifiedMs,
            )
        }

        private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** ISO 8601 text, or a number of epoch seconds or milliseconds. */
        @OptIn(ExperimentalTime::class)
        fun untilMs(p: JsonPrimitive?): Long? {
            p ?: return null
            if (p.isString) {
                val s = p.content.trim()
                s.toDoubleOrNull()?.let { return epoch(it) }
                return runCatching { Instant.parse(s).toEpochMilliseconds() }.getOrNull()
            }
            return (p.longOrNull?.toDouble() ?: p.doubleOrNull)?.let(::epoch)
        }

        /** Below 100 billion it's seconds (that's the year 5138 in seconds, 1973 in ms). */
        private fun epoch(n: Double): Long = if (n < 1e11) (n * 1000).toLong() else n.toLong()
    }
}

/** What the helper writes to `gpu-state.json` for Forge. */
@Serializable
data class GpuState(
    val v: Int = 1,
    val app: String,
    val pid: Long,
    val busy: Boolean,
    val busySince: String? = null,
    /** "whisper" or "ollama" while busy. */
    val engine: String? = null,
    val model: String? = null,
    val paused: Boolean,
    val pausedBy: String? = null,
    val pausedSince: String? = null,
    val pausedUntil: String? = null,
    val pauseFileExpired: Boolean = false,
    val ts: String,
) {
    fun toJson(): String = kotlinx.serialization.json.Json { prettyPrint = true; encodeDefaults = true }.encodeToString(serializer(), this)

    companion object {
        const val FILE = "gpu-state.json"

        @OptIn(ExperimentalTime::class)
        fun iso(ms: Long?): String? = ms?.let { Instant.fromEpochMilliseconds(it).toString() }

        /** Builds the state from what the helper knows. [pause] is the file as read, active or not. */
        fun of(
            app: String,
            pid: Long,
            busySince: Long?,
            engine: String?,
            model: String?,
            pause: GpuPause?,
            now: Long,
        ): GpuState {
            val active = pause?.active(now) == true
            return GpuState(
                app = app,
                pid = pid,
                busy = busySince != null,
                busySince = iso(busySince),
                engine = engine.takeIf { busySince != null },
                model = model.takeIf { busySince != null },
                paused = active,
                pausedBy = pause?.by.takeIf { active },
                pausedSince = iso(pause?.sinceMs).takeIf { active },
                pausedUntil = iso(pause?.untilMs).takeIf { active },
                pauseFileExpired = pause != null && !active,
                ts = iso(now)!!,
            )
        }
    }
}
