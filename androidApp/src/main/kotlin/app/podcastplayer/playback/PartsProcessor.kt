package app.podcastplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.podcastplayer.core.audio.SpeechDsp
import app.podcastplayer.core.music.PartsDsp
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.SongPart
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Puts a song's parts together (shared [PartsDsp]): 8 channels come in, the usual 2 go out. All other sound passes by it. */
@OptIn(UnstableApi::class)
class PartsProcessor : BaseAudioProcessor() {
    @Volatile var mix = PartsMix.AS_MADE

    private var dsp: PartsDsp? = null
    private var input = FloatArray(0)
    private var output = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.channelCount != SongPart.CHANNELS || inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) AudioProcessor.AudioFormat.NOT_SET
        else AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
        if (frames == 0) return
        val d = dsp ?: PartsDsp(inputAudioFormat.sampleRate).also { dsp = it }
        d.mix = mix
        val n = frames * SongPart.CHANNELS
        if (input.size < n) { input = FloatArray(n); output = FloatArray(frames * 2) }
        val from = inputBuffer.slice().order(ByteOrder.nativeOrder())
        for (i in 0 until n) input[i] = SpeechDsp.shortToFloat(from.getShort(i * 2))
        d.process(input, output, frames)
        val out = replaceOutputBuffer(frames * 4)
        for (i in 0 until frames * 2) out.putShort(SpeechDsp.floatToShort(output[i]))
        inputBuffer.position(inputBuffer.position() + n * 2)
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) { dsp = null }
    override fun onReset() { dsp = null }
}
