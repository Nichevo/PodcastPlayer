package app.podcastplayer.transcribe

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Decodes an audio file to 16 kHz mono float samples, the input Whisper wants,
 * handing them over in chunks so an hour-long episode never sits in memory whole.
 */
class AudioDecoder(private val file: File) {
    companion object {
        const val RATE = 16_000
    }

    /**
     * Calls [onChunk] with up to [chunkSamples] samples at a time and the chunk's start in ms.
     * [onChunk] returns false to stop. [onProgress] gets the decoded position in ms.
     * [startMs] resumes part way through; chunk times still count from the start of the file.
     */
    fun decode(
        chunkSamples: Int,
        startMs: Long = 0,
        isStopped: () -> Boolean,
        onProgress: (positionMs: Long) -> Unit,
        onChunk: (samples: FloatArray, offsetMs: Long) -> Boolean,
    ) {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { extractor.release(); throw IOException("No audio track in the file") }
        extractor.selectTrack(track)
        if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val inFormat = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(inFormat, null, null, 0)
        codec.start()

        var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var resampler = Resampler(inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        var floatPcm = false
        val out = FloatArray(chunkSamples)
        var outLen = 0
        // Count from where decoding really starts (the sync frame at or before startMs).
        var emitted = if (startMs > 0) extractor.sampleTime.coerceAtLeast(0) * RATE / 1_000_000 else 0L
        var stopped = false

        fun flush(): Boolean {
            if (outLen == 0) return true
            val ok = onChunk(out.copyOf(outLen), emitted * 1000 / RATE)
            emitted += outLen
            outLen = 0
            return ok
        }

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone && !stopped) {
                if (isStopped()) { stopped = true; break }
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        resampler = Resampler(f.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        val buf = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val frames: Int
                        val mono: FloatArray
                        if (floatPcm) {
                            val fb = buf.asFloatBuffer()
                            frames = fb.remaining() / channels
                            mono = FloatArray(frames) { i ->
                                var sum = 0f
                                for (c in 0 until channels) sum += fb.get(i * channels + c)
                                sum / channels
                            }
                        } else {
                            val sb = buf.asShortBuffer()
                            frames = sb.remaining() / channels
                            mono = FloatArray(frames) { i ->
                                var sum = 0f
                                for (c in 0 until channels) sum += sb.get(i * channels + c)
                                sum / channels / 32768f
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        resampler.process(mono) { sample ->
                            out[outLen++] = sample
                            if (outLen == out.size && !flush()) stopped = true
                        }
                        if (info.presentationTimeUs > 0) onProgress(info.presentationTimeUs / 1000)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!stopped) flush()
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
        }
    }

    /**
     * Streaming resampler to 16 kHz: a short moving average against aliasing,
     * then linear interpolation. Plenty for speech recognition.
     */
    private class Resampler(private val inRate: Int) {
        private val step = inRate.toDouble() / RATE
        private val window = floor(step).toInt().coerceAtLeast(1)
        private val history = FloatArray(window)
        private var historyPos = 0
        private var historySum = 0f
        /** Position of the next output sample, in input samples since the start. */
        private var pos = 0.0
        /** Input samples consumed so far, and the last filtered one (for interpolation across buffers). */
        private var consumed = 0L
        private var last = 0f

        fun process(input: FloatArray, emit: (Float) -> Unit) {
            if (input.isEmpty()) return
            val filtered = FloatArray(input.size)
            for (i in input.indices) {
                historySum += input[i] - history[historyPos]
                history[historyPos] = input[i]
                historyPos = (historyPos + 1) % window
                filtered[i] = historySum / window
            }
            val base = consumed
            fun at(k: Long): Float = if (k < base) last else filtered[(k - base).toInt()]
            val end = base + filtered.size
            while (true) {
                val i = floor(pos).toLong()
                if (i + 1 >= end) break
                val f = (pos - i).toFloat()
                val a = at(i)
                val b = at(i + 1)
                emit(a + (b - a) * f)
                pos += step
            }
            consumed = end
            last = filtered.last()
        }
    }
}
