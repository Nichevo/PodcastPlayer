package app.podcastplayer.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import app.podcastplayer.core.playback.OutputDevice
import app.podcastplayer.data.DeviceVolumeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Remembers the media volume for each output device (each Bluetooth device, wired headphones,
 * the phone speaker) and puts it back when audio moves to that device or playback starts on it.
 *
 * Runs while the playback service is alive. Volume changes the user makes are saved against
 * the device that is playing; the change Android makes itself when the route switches is not.
 */
class VolumeKeeper(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: DeviceVolumeStore,
    private val routes: AudioRoutes,
    private val enabled: () -> Boolean,
    private val carConnected: () -> Boolean,
    /** Audio moved from one device to another (not called for the first device seen). */
    private val onOutputChanged: (from: OutputDevice, to: OutputDevice) -> Unit,
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** The device the volume was last settled for. */
    var active: OutputDevice? = null
        private set

    /** Volume changes before this time come from switching devices, not from the user. */
    private var ignoreChangesUntil = 0L
    private var settleJob: Job? = null
    private var started = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = settleSoon()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = settleSoon()
    }

    private val volumeObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = onVolumeChanged()
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.getIntExtra(EXTRA_STREAM, AudioManager.STREAM_MUSIC) == AudioManager.STREAM_MUSIC) onVolumeChanged()
        }
    }

    fun start() {
        if (started) return
        started = true
        am.registerAudioDeviceCallback(deviceCallback, main)
        runCatching { context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver) }
        runCatching { context.registerReceiver(volumeReceiver, IntentFilter(VOLUME_CHANGED), Context.RECEIVER_EXPORTED) }
        settle()
    }

    fun stop() {
        if (!started) return
        started = false
        settleJob?.cancel()
        am.unregisterAudioDeviceCallback(deviceCallback)
        runCatching { context.contentResolver.unregisterContentObserver(volumeObserver) }
        runCatching { context.unregisterReceiver(volumeReceiver) }
    }

    /** Playback is starting: make sure the volume suits the device it will play on. */
    fun onPlay() = settle()

    /** Android needs a moment after a device connects before media is routed to it. */
    private fun settleSoon() {
        settleJob?.cancel()
        settleJob = scope.launch {
            delay(SETTLE_DELAY_MS)
            settle()
        }
    }

    private fun settle() {
        val device = routes.current(carConnected())
        val previous = active
        if (previous != null && device.key == previous.key) {
            if (device != previous) active = device
            return
        }
        active = device
        if (previous != null) onOutputChanged(previous, device)
        restore(device)
    }

    private fun restore(device: OutputDevice) {
        if (!enabled() || am.isVolumeFixed) return
        val (min, max) = range()
        val target = store.current.stepFor(device, min, max)
        if (target == null) {
            // First time on this device: start remembering from what it's at now.
            record(device)
            return
        }
        ignoreChangesUntil = System.currentTimeMillis() + IGNORE_AFTER_SWITCH_MS
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
        }
    }

    private fun onVolumeChanged() {
        if (!started || !enabled()) return
        val device = routes.current(carConnected())
        if (device.key != active?.key) {
            // The route changed under us; the new device's volume gets restored instead.
            settleSoon()
            return
        }
        if (System.currentTimeMillis() < ignoreChangesUntil) return
        record(device)
    }

    private fun record(device: OutputDevice) {
        val (min, max) = range()
        val step = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        store.update { it.remember(device, step, min, max, System.currentTimeMillis()) }
    }

    private fun range(): Pair<Int, Int> =
        am.getStreamMinVolume(AudioManager.STREAM_MUSIC) to am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    private companion object {
        const val SETTLE_DELAY_MS = 800L
        const val IGNORE_AFTER_SWITCH_MS = 2_000L
        /** Sent by Android when a stream's volume changes (not in the public SDK, but long-standing). */
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}
