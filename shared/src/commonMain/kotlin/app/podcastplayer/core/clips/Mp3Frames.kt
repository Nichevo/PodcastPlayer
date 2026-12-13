package app.podcastplayer.core.clips

/** Random access to a file's bytes, so the frame scan works on JVM files without loading them whole. */
interface ByteReader {
    val size: Long
    /** Reads up to [length] bytes at [position]; returns the count read, or -1 at the end. */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

class ByteArrayReader(private val bytes: ByteArray) : ByteReader {
    override val size: Long get() = bytes.size.toLong()
    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (position >= bytes.size) return -1
        val n = minOf(length.toLong(), bytes.size - position).toInt()
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
        return n
    }
}

/**
 * Cuts MP3 audio on frame boundaries without re-encoding: an MP3 stream is a run of
 * self-describing frames, so copying the frames between two times gives a playable clip.
 */
object Mp3Frames {
    data class FrameHeader(val sizeBytes: Int, val samples: Int, val sampleRate: Int) {
        val durationUs: Double get() = samples * 1_000_000.0 / sampleRate
    }

    private val bitrates = arrayOf(
        // MPEG-1 layers I, II, III
        intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448),
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),
        intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
        // MPEG-2 and 2.5: layer I, then layers II and III
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256),
        intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
    )

    fun parseHeader(b0: Int, b1: Int, b2: Int): FrameHeader? {
        if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null
        val version = (b1 shr 3) and 3 // 0: 2.5, 1: reserved, 2: MPEG-2, 3: MPEG-1
        val layer = (b1 shr 1) and 3 // 1: III, 2: II, 3: I
        if (version == 1 || layer == 0) return null
        val brIdx = (b2 shr 4) and 0xF
        val srIdx = (b2 shr 2) and 3
        if (brIdx == 0 || brIdx == 15 || srIdx == 3) return null
        val padding = (b2 shr 1) and 1
        val mpeg1 = version == 3
        val table = when {
            mpeg1 && layer == 3 -> 0
            mpeg1 && layer == 2 -> 1
            mpeg1 -> 2
            layer == 3 -> 3
            else -> 4
        }
        val bitrate = bitrates[table][brIdx] * 1000
        val baseRate = intArrayOf(44100, 48000, 32000)[srIdx]
        val sampleRate = when (version) { 3 -> baseRate; 2 -> baseRate / 2; else -> baseRate / 4 }
        return when (layer) {
            3 -> FrameHeader((12 * bitrate / sampleRate + padding) * 4, 384, sampleRate)
            2 -> FrameHeader(144 * bitrate / sampleRate + padding, 1152, sampleRate)
            else -> {
                val samples = if (mpeg1) 1152 else 576
                FrameHeader((if (mpeg1) 144 else 72) * bitrate / sampleRate + padding, samples, sampleRate)
            }
        }
    }

    /** Size of a leading ID3v2 tag, or 0. */
    fun id3Size(reader: ByteReader): Long {
        val h = ByteArray(10)
        if (reader.read(0, h, 0, 10) < 10) return 0
        if (h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return 0
        val size = ((h[6].toInt() and 0x7F) shl 21) or ((h[7].toInt() and 0x7F) shl 14) or
            ((h[8].toInt() and 0x7F) shl 7) or (h[9].toInt() and 0x7F)
        val footer = if ((h[5].toInt() and 0x10) != 0) 10 else 0
        return 10L + size + footer
    }

    /**
     * Byte range [start, end) of the frames covering [startMs]..[endMs], or null if the
     * file doesn't look like MPEG audio or the range is past the end.
     */
    fun byteRange(reader: ByteReader, startMs: Long, endMs: Long): LongRange? {
        val buf = Cached(reader)
        val audioStart = id3Size(reader)
        var pos = audioStart
        var timeUs = 0.0
        val startUs = startMs * 1000.0
        val endUs = endMs * 1000.0
        var startPos = -1L
        var synced = false
        var frames = 0
        while (pos + 4 <= reader.size) {
            val h = parseHeader(buf[pos], buf[pos + 1], buf[pos + 2])
            // When hunting for sync, insist the next frame header is valid too.
            val valid = h != null && (synced || run {
                val n = pos + h.sizeBytes
                n + 3 > reader.size || parseHeader(buf[n], buf[n + 1], buf[n + 2]) != null
            })
            if (!valid) {
                // An ID3v1 tag ends the audio.
                if (frames > 0 && buf[pos] == 'T'.code && buf[pos + 1] == 'A'.code && buf[pos + 2] == 'G'.code) break
                synced = false
                pos++
                if (frames == 0 && pos - audioStart > 1_000_000) return null
                continue
            }
            val f = h!!
            synced = true
            frames++
            if (startPos < 0 && timeUs + f.durationUs > startUs) startPos = pos
            if (timeUs >= endUs) return if (startPos >= 0) startPos until pos else null
            timeUs += f.durationUs
            pos += f.sizeBytes
        }
        return if (startPos >= 0 && frames > 0) startPos until minOf(pos, reader.size) else null
    }

    /** Total duration in milliseconds, by walking every frame. */
    fun durationMs(reader: ByteReader): Long? {
        val buf = Cached(reader)
        var pos = id3Size(reader)
        var timeUs = 0.0
        var frames = 0
        while (pos + 4 <= reader.size) {
            val h = parseHeader(buf[pos], buf[pos + 1], buf[pos + 2])
            if (h == null) { pos++; continue }
            frames++
            timeUs += h.durationUs
            pos += h.sizeBytes
        }
        return if (frames == 0) null else (timeUs / 1000).toLong()
    }

    /** Reads in 64 KB blocks so a frame-by-frame walk doesn't hit the file for every header. */
    private class Cached(private val reader: ByteReader) {
        private val block = ByteArray(64 * 1024)
        private var blockStart = -1L
        private var blockLen = 0

        operator fun get(pos: Long): Int {
            if (pos < 0 || pos >= reader.size) return -1
            if (blockStart < 0 || pos < blockStart || pos >= blockStart + blockLen) {
                blockStart = pos
                blockLen = reader.read(pos, block, 0, block.size).coerceAtLeast(0)
                if (blockLen == 0) return -1
            }
            return block[(pos - blockStart).toInt()].toInt() and 0xFF
        }
    }
}
