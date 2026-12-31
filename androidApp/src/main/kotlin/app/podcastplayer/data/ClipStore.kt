package app.podcastplayer.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import app.podcastplayer.core.clips.ByteReader
import app.podcastplayer.core.clips.ClipExport
import app.podcastplayer.core.clips.ClipRecord
import app.podcastplayer.core.clips.Mp3Frames
import app.podcastplayer.core.playback.PlaybackEventType
import app.podcastplayer.core.sync.SharedClip
import app.podcastplayer.core.transcript.Transcripts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.text.DateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Saves clips: the time range, the transcript text for it, and (when the episode is
 * downloaded) the audio cut from the file without re-encoding.
 */
class ClipStore(private val context: Context, private val db: AppDatabase, private val repo: Repository, private val transcripts: TranscriptStore) {

    fun dir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "clips").apply { mkdirs() }

    data class Saved(val clip: ClipEntity, val audioSaved: Boolean)

    suspend fun save(episodeId: Long, startMs: Long, endMs: Long, textOverride: String? = null): Saved? = withContext(Dispatchers.IO) {
        val ep = db.episodes().getWithPodcast(episodeId) ?: return@withContext null
        val podcast = db.podcasts().get(ep.episode.podcastId) ?: return@withContext null
        val start = minOf(startMs, endMs).coerceAtLeast(0)
        val end = maxOf(startMs, endMs).coerceAtLeast(start + 1000)
        val text = textOverride ?: Transcripts.textBetween(transcripts.segments(episodeId), start, end)
        var clip = ClipEntity(
            episodeId = episodeId,
            startMs = start,
            endMs = end,
            text = text,
            podcastTitle = podcast.title,
            episodeTitle = ep.episode.title,
            episodeGuid = ep.episode.guid,
            feedUrl = podcast.feedUrl,
            episodeLink = ep.episode.link,
            artworkUrl = ep.artworkUrl,
        )
        val id = db.clips().insert(clip)
        clip = clip.copy(id = id)
        val source = ep.episode.downloadPath?.let(::File)?.takeIf { ep.episode.downloadState == DownloadState.DONE && it.exists() }
        val audio = source?.let { runCatching { cutAudio(it, start, end, File(dir(), "clip-$id")) }.getOrNull() }
        if (audio != null) {
            clip = clip.copy(audioPath = audio.path)
            db.clips().update(clip)
        }
        repo.log(episodeId, PlaybackEventType.CLIP_SAVED, start, end)
        Saved(clip, audio != null)
    }

    /** A clip made on the PC. [episodeId] is null when its episode isn't on the phone: the words are kept all the same. */
    suspend fun add(c: SharedClip, episodeId: Long?) = withContext(Dispatchers.IO) {
        val r = c.clip
        val clip = ClipEntity(
            episodeId = episodeId ?: 0, startMs = r.startMs, endMs = r.endMs, text = r.text, note = r.note, createdAt = r.createdAtMillis,
            podcastTitle = r.podcastTitle, episodeTitle = r.episodeTitle, episodeGuid = r.episodeGuid, feedUrl = r.feedUrl,
            episodeLink = r.episodeUrl, artworkUrl = c.artworkUrl,
        )
        val id = db.clips().insert(clip)
        val source = episodeId?.let { db.episodes().get(it) }?.takeIf { it.downloadState == DownloadState.DONE }?.downloadPath?.let(::File)?.takeIf { it.exists() }
        source?.let { runCatching { cutAudio(it, r.startMs, r.endMs, File(dir(), "clip-$id")) }.getOrNull() }
            ?.let { db.clips().update(clip.copy(id = id, audioPath = it.path)) }
    }

    suspend fun updateNote(clip: ClipEntity, note: String) = db.clips().update(clip.copy(note = note.trim().ifEmpty { null }))

    suspend fun delete(clip: ClipEntity) = withContext(Dispatchers.IO) {
        clip.audioPath?.let { File(it).delete() }
        db.clips().delete(clip.id)
    }

    fun record(c: ClipEntity, audioFile: String? = null) = ClipRecord(
        id = c.id,
        podcastTitle = c.podcastTitle,
        episodeTitle = c.episodeTitle,
        episodeGuid = c.episodeGuid,
        feedUrl = c.feedUrl,
        episodeUrl = c.episodeLink,
        startMs = c.startMs,
        endMs = c.endMs,
        text = c.text,
        note = c.note,
        createdAtMillis = c.createdAt,
        audioFile = audioFile,
    )

    /** A zip with clips.md (readable), clips.json (open data) and every clip's audio. */
    suspend fun exportZip(uri: Uri): Int = withContext(Dispatchers.IO) {
        val clips = db.clips().all()
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val records = clips.map { c ->
            val audio = c.audioPath?.let(::File)?.takeIf { it.exists() }
            record(c, audio?.let { "audio/" + ClipExport.fileName(record(c), it.extension) })
        }
        context.contentResolver.openOutputStream(uri)?.use { os ->
            ZipOutputStream(os).use { zip ->
                zip.putNextEntry(ZipEntry("clips.md"))
                zip.write(ClipExport.markdown(records) { dateFormat.format(Date(it)) }.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("clips.json"))
                zip.write(ClipExport.json(records).toByteArray())
                zip.closeEntry()
                clips.zip(records).forEach { (c, r) ->
                    val f = c.audioPath?.let(::File)?.takeIf { it.exists() } ?: return@forEach
                    zip.putNextEntry(ZipEntry(r.audioFile!!))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Couldn't write the export")
        clips.size
    }

    // ---------- Cutting audio ----------

    /** Cuts [startMs, endMs) out of [source] into [baseName].<ext>. Returns null if the format isn't supported. */
    private fun cutAudio(source: File, startMs: Long, endMs: Long, baseName: File): File? {
        val mp3 = File(baseName.path + ".mp3")
        if (sniffMp3(source)) return cutMp3(source, startMs, endMs, mp3)
        // By what's in the file before its name: some feeds call any audio .mp3.
        return runCatching { remux(source, startMs, endMs, baseName) }.getOrNull()
            ?: if (source.extension.equals("mp3", ignoreCase = true)) cutMp3(source, startMs, endMs, mp3) else null
    }

    private fun sniffMp3(f: File): Boolean = RandomAccessFile(f, "r").use { raf ->
        val reader = RafReader(raf)
        val off = Mp3Frames.id3Size(reader)
        val b = ByteArray(3)
        reader.read(off, b, 0, 3) == 3 && Mp3Frames.parseHeader(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF) != null
    }

    private fun cutMp3(source: File, startMs: Long, endMs: Long, out: File): File? = RandomAccessFile(source, "r").use { raf ->
        val range = Mp3Frames.byteRange(RafReader(raf), startMs, endMs) ?: return null
        out.outputStream().use { os ->
            val buf = ByteArray(64 * 1024)
            var pos = range.first
            raf.seek(pos)
            while (pos <= range.last) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), range.last - pos + 1).toInt())
                if (n <= 0) break
                os.write(buf, 0, n)
                pos += n
            }
        }
        out
    }

    /** AAC (m4a), Opus and Vorbis: copy the compressed samples into a new container. */
    private fun remux(source: File, startMs: Long, endMs: Long, baseName: File): File? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            val (container, ext) = when (format.getString(MediaFormat.KEY_MIME)) {
                MediaFormat.MIMETYPE_AUDIO_AAC -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 to "m4a"
                MediaFormat.MIMETYPE_AUDIO_OPUS -> MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG to "ogg"
                MediaFormat.MIMETYPE_AUDIO_VORBIS -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM to "webm"
                else -> return null
            }
            extractor.selectTrack(track)
            val out = File(baseName.path + ".$ext")
            val muxer = MediaMuxer(out.path, container)
            try {
                val dst = muxer.addTrack(format)
                muxer.start()
                val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 1 shl 20
                val buf = ByteBuffer.allocate(size.coerceAtLeast(64 * 1024))
                val info = MediaCodec.BufferInfo()
                extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var first = -1L
                var wrote = 0
                while (true) {
                    val n = extractor.readSampleData(buf, 0)
                    if (n < 0) break
                    val t = extractor.sampleTime
                    if (t >= endMs * 1000) break
                    if (first < 0) first = t
                    info.set(0, n, t - first, if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(dst, buf, info)
                    wrote++
                    extractor.advance()
                }
                if (wrote == 0) { out.delete(); return null }
                muxer.stop()
                return out
            } finally {
                runCatching { muxer.release() }
            }
        } finally {
            extractor.release()
        }
    }

    private class RafReader(private val raf: RandomAccessFile) : ByteReader {
        override val size: Long = raf.length()
        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= size) return -1
            raf.seek(position)
            return raf.read(buffer, offset, length)
        }
    }
}
