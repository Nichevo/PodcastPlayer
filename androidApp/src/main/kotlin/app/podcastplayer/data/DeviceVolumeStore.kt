package app.podcastplayer.data

import android.content.Context
import app.podcastplayer.core.playback.DeviceVolumes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Remembered per-device media volumes, kept in a small private preferences file on the phone.
 * Device names stay on the phone (they're only shown in Settings and stats).
 */
class DeviceVolumeStore(context: Context) {
    private val prefs = context.getSharedPreferences("device_volumes", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(DeviceVolumes.decode(prefs.getString(KEY, null)))

    val flow: StateFlow<DeviceVolumes> = state.asStateFlow()

    val current: DeviceVolumes get() = state.value

    @Synchronized
    fun update(transform: (DeviceVolumes) -> DeviceVolumes) {
        val before = state.value
        val after = transform(before)
        if (after == before) return
        state.value = after
        prefs.edit().putString(KEY, after.encode()).apply()
    }

    fun forget(key: String) = update { it.forget(key) }

    fun forgetAll() = update { DeviceVolumes() }

    private companion object {
        const val KEY = "volumes_v1"
    }
}
