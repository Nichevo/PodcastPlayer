package app.podcastplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.podcastplayer.core.audio.SpeechDsp
import app.podcastplayer.core.audio.SpeechEffects
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Applies volume boost, voice clarity and mono (shared [SpeechDsp]) to 16-bit PCM before it
 * reaches the speaker. Effects can change at any moment; with none on, audio passes straight through.
 */
@OptIn(UnstableApi::class)
class SpeechAudioProcessor : BaseAudioProcessor() {
    @Volatile var effects: SpeechEffects = SpeechEffects()

    private var dsp: SpeechDsp? = null
    private var dspRate = 0
    private var dspChannels = 0
    private var floats = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val e = effects
        if (!e.active) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val rate = inputAudioFormat.sampleRate
        val channels = inputAudioFormat.channelCount
        val d = dsp?.takeIf { dspRate == rate && dspChannels == channels }
            ?: SpeechDsp(rate, channels).also { dsp = it; dspRate = rate; dspChannels = channels }
        d.effects = e

        val input = inputBuffer.slice().order(ByteOrder.nativeOrder())
        val n = bytes / 2
        if (floats.size < n) floats = FloatArray(n)
        for (i in 0 until n) floats[i] = SpeechDsp.shortToFloat(input.getShort(i * 2))
        d.process(floats, n)
        for (i in 0 until n) out.putShort(SpeechDsp.floatToShort(floats[i]))
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onReset() {
        dsp = null
        dspRate = 0
        dspChannels = 0
    }
}
