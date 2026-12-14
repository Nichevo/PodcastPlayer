package app.podcastplayer.core.playback

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * The audio output that media is routed to right now: a particular Bluetooth device,
 * wired headphones, or the phone's own speaker.
 *
 * [key] identifies the device across connections (for Bluetooth, its address); [name] is
 * what the device calls itself, shown in settings and stats.
 */
@Serializable
data class OutputDevice(
    val kind: AudioOutput,
    val key: String,
    val name: String,
) {
    companion object {
        const val SPEAKER_KEY = "speaker"
        const val WIRED_KEY = "wired"
        val PHONE_SPEAKER = OutputDevice(AudioOutput.PHONE_SPEAKER, SPEAKER_KEY, "Phone speaker")
    }
}

/** A volume remembered for one output device, as a fraction of its maximum. */
@Serializable
data class RememberedVolume(
    val key: String,
    val name: String,
    val kind: AudioOutput,
    /** 0..1 of the stream's maximum, so it survives a change in the number of volume steps. */
    val fraction: Float,
    val updatedAt: Long,
)

/**
 * Media volumes remembered per output device. Immutable: every change returns a new copy,
 * most recently used device first.
 */
class DeviceVolumes(entries: List<RememberedVolume> = emptyList()) {
    val entries: List<RememberedVolume> = entries.distinctBy { it.key }.sortedByDescending { it.updatedAt }

    operator fun get(key: String): RememberedVolume? = entries.firstOrNull { it.key == key }

    /** The volume step to restore for [device], given the stream's range, or null if none is remembered. */
    fun stepFor(device: OutputDevice, minStep: Int, maxStep: Int): Int? {
        val v = get(device.key) ?: return null
        return toStep(v.fraction, minStep, maxStep)
    }

    fun remember(device: OutputDevice, step: Int, minStep: Int, maxStep: Int, now: Long): DeviceVolumes {
        val fraction = toFraction(step, minStep, maxStep)
        val existing = get(device.key)
        if (existing != null && existing.fraction == fraction && existing.name == device.name && existing.kind == device.kind) {
            return this
        }
        return DeviceVolumes(
            listOf(RememberedVolume(device.key, device.name, device.kind, fraction, now)) + entries.filter { it.key != device.key },
        )
    }

    fun forget(key: String): DeviceVolumes = DeviceVolumes(entries.filter { it.key != key })

    fun encode(): String = json.encodeToString(entries)

    override fun equals(other: Any?): Boolean = other is DeviceVolumes && other.entries == entries
    override fun hashCode(): Int = entries.hashCode()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(text: String?): DeviceVolumes =
            if (text.isNullOrBlank()) DeviceVolumes()
            else runCatching { DeviceVolumes(json.decodeFromString<List<RememberedVolume>>(text)) }.getOrDefault(DeviceVolumes())

        fun toFraction(step: Int, minStep: Int, maxStep: Int): Float {
            if (maxStep <= minStep) return 0f
            val f = (step - minStep).toFloat() / (maxStep - minStep)
            // Rounded so the same step always gives the same stored value.
            return ((f.coerceIn(0f, 1f) * 1000).roundToInt()) / 1000f
        }

        fun toStep(fraction: Float, minStep: Int, maxStep: Int): Int {
            if (maxStep <= minStep) return minStep
            return (minStep + fraction.coerceIn(0f, 1f) * (maxStep - minStep)).roundToInt().coerceIn(minStep, maxStep)
        }
    }
}
