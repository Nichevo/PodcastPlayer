package app.podcastplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.podcastplayer.core.audio.SpeechDsp
import app.podcastplayer.core.music.EqDsp
import app.podcastplayer.core.music.MusicEq
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The EQ for songs (shared [EqDsp]). It can change at any moment; when it does nothing, audio passes straight through. */
@OptIn(UnstableApi::class)
class MusicEqProcessor : BaseAudioProcessor() {
    @Volatile var eq = MusicEq()

    private var dsp: EqDsp? = null
    private var format = AudioProcessor.AudioFormat.NOT_SET
    private var floats = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        // Kept from one song to the next: without a gap in the sound there's none in the filters either.
        val d = dsp?.takeIf { format == inputAudioFormat } ?: EqDsp(inputAudioFormat.sampleRate, inputAudioFormat.channelCount).also { dsp = it; format = inputAudioFormat }
        d.eq = eq
        if (!d.busy) {
            out.put(inputBuffer)
            out.flip()
            return
        }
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
        format = AudioProcessor.AudioFormat.NOT_SET
    }
}
