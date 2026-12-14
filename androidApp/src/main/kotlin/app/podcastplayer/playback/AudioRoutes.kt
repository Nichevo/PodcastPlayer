package app.podcastplayer.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.playback.OutputDevice

/** Works out which output device podcast audio is going to right now. */
class AudioRoutes(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)

    private val mediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** [carConnected]: Android Auto is attached, so the audio is in the car whatever the transport. */
    fun current(carConnected: Boolean = false): OutputDevice {
        val routed = runCatching { am.getAudioDevicesForAttributes(mediaAttributes) }.getOrNull()
            ?.firstOrNull { it.isSink }
            ?: fallback()
        val device = describe(routed)
        if (!carConnected) return device
        return when (device.kind) {
            AudioOutput.BLUETOOTH -> device.copy(kind = AudioOutput.CAR)
            AudioOutput.PHONE_SPEAKER, AudioOutput.UNKNOWN -> OutputDevice(AudioOutput.CAR, CAR_KEY, "Android Auto")
            else -> device.copy(kind = AudioOutput.CAR)
        }
    }

    /** Older-style guess from what is connected, if the routing query gives nothing. */
    private fun fallback(): AudioDeviceInfo? {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.firstOrNull { it.type in bluetoothTypes }
            ?: outputs.firstOrNull { it.type in wiredTypes || it.type in usbTypes }
            ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }

    private fun describe(info: AudioDeviceInfo?): OutputDevice {
        if (info == null) return OutputDevice.PHONE_SPEAKER
        val product = info.productName?.toString()?.trim().orEmpty()
        val address = runCatching { info.address }.getOrNull().orEmpty().trim()
        return when (info.type) {
            in bluetoothTypes -> OutputDevice(
                AudioOutput.BLUETOOTH,
                "bt:" + address.ifEmpty { product.ifEmpty { "unknown" } },
                product.ifEmpty { "Bluetooth device" },
            )
            in wiredTypes -> OutputDevice(AudioOutput.WIRED, OutputDevice.WIRED_KEY, "Wired headphones")
            in usbTypes -> OutputDevice(AudioOutput.WIRED, "usb:" + product.ifEmpty { "headset" }, product.ifEmpty { "USB headphones" })
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> OutputDevice.PHONE_SPEAKER
            else -> OutputDevice(AudioOutput.UNKNOWN, "other:${info.type}:$product", product.ifEmpty { "Other output" })
        }
    }

    companion object {
        const val CAR_KEY = "car"

        private val bluetoothTypes = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
        private val wiredTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE,
        )
        private val usbTypes = setOf(
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        )
    }
}
