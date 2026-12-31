package app.podcastplayer.pc.player

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.music.MusicCatalogue
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.MusicPc
import app.podcastplayer.core.music.MusicPhone
import app.podcastplayer.core.music.MusicSync
import app.podcastplayer.core.music.SentParts
import app.podcastplayer.core.music.SentSong
import app.podcastplayer.core.books.BookServerInfo
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import app.podcastplayer.pc.Ffmpeg
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

/**
 * The music's side of the exchange with the phone. Songs that are to go there are made ready one by
 * one (measured, and copied if they're large or of a kind the phone can't play); the phone then
 * fetches them from [BookServer] over the home network.
 */
class MusicSender(private val music: Music, private val words: SongWords, private val parts: SongParts, private val fame: SongFame, private val server: () -> BookServerInfo?, private val soon: () -> Unit) {
    private fun copy(id: String) = File(AppFiles.musicPhone, "$id.m4a")

    /** What the phone gets for a song that was sent, if it's ready. */
    fun file(id: String): File? {
        val s = music.data.value.sent[id] ?: return null
        val f = copy(id).takeIf { it.exists() } ?: music.file(id)
        return f?.takeIf { it.length() == s.bytes }
    }

    fun picture(albumId: String): File? = File(AppFiles.musicCovers, "$albumId.jpg").takeIf { it.exists() }

    /** The words of a song that's on the phone or on its way. */
    fun lyrics(id: String): File? = words.file(id).takeIf { id in music.data.value.wanted && it.exists() }

    private fun partsCopy(id: String) = File(AppFiles.musicPartsPhone, "$id.flac")

    /** The parts of a song, as the phone gets them. */
    fun parts(id: String): File? = music.data.value.sentParts[id]?.let { s -> partsCopy(id).takeIf { it.length() == s.bytes } }

    /** Songs are waiting to be fetched, or can have words the phone hasn't got yet. */
    val wanted: Boolean get() = music.data.value.let { d -> d.wanted.any { it !in d.onPhone || words.state.value.known[it]?.from != null } || d.partsWanted.any { it !in d.partsOnPhone } }

    // ---------- Making them ready ----------

    @Volatile private var busy = false
    /** Couldn't be read or copied: not tried again until the app is started anew. */
    private val bad = HashSet<String>()

    /** Starts on what isn't ready yet, in the background. */
    @Synchronized
    fun prepare() {
        if (busy) return
        val d = music.data.value
        if (AppFiles.musicPhone.list().isNullOrEmpty() && d.wanted.all { it in d.sent || it in d.away || it in bad } &&
            AppFiles.musicPartsPhone.list().isNullOrEmpty() && d.partsWanted.all { it in d.partsOnPhone || parts.file(it) == null || it in badParts }) return
        busy = true
        thread(isDaemon = true, name = "music-for-phone") {
            try { work() } catch (_: Exception) { /* Tried again with the next exchange. */ } finally { busy = false }
        }
    }

    private fun work() {
        val start = music.data.value
        // Copies that did their job.
        AppFiles.musicPhone.listFiles().orEmpty().forEach { f -> f.nameWithoutExtension.let { if (it in start.onPhone || it !in start.wanted) f.delete() } }
        AppFiles.musicPartsPhone.listFiles().orEmpty().forEach { f -> f.name.substringBefore('.').let { if (it in start.partsOnPhone || it !in start.partsWanted) f.delete() } }
        var fresh = 0
        for (id in start.wanted) {
            val d = music.data.value
            if (id !in d.wanted || id in d.onPhone && id in d.sent || id in d.away || id in bad || file(id) != null) continue
            // They take space here until the phone has them.
            if (AppFiles.musicPhone.list().orEmpty().size >= MOST) break
            // A drive that dropped out: it can be made ready when that's back.
            if (music.file(id)?.exists() != true) continue
            val made = ready(id)
            if (made == null) { bad += id; continue }
            music.sent(id, made)
            if (++fresh % 10 == 1) soon()
        }
        for (id in start.partsWanted) {
            val d = music.data.value
            if (id !in d.partsWanted || id in d.partsOnPhone || id in badParts || parts(id) != null) continue
            if (AppFiles.musicPartsPhone.list().orEmpty().size >= MOST_PARTS) break
            val made = readyParts(id, parts.file(id) ?: continue)
            if (made == null) { badParts += id; continue }
            music.sentParts(id, made)
            if (++fresh % 10 == 1) soon()
        }
        if (fresh > 0) soon()
    }

    private val badParts = HashSet<String>()

    /** One sound of 8 channels, which the phone's player can read, with nothing left out: kinds that leave something out spoil the parts. */
    private fun readyParts(id: String, from: File): SentParts? {
        val to = partsCopy(id)
        if (!convert(File(to.path + ".part"), to, "-i", from.absolutePath, "-filter_complex", SongSplitter.JOIN, "-ar", "${SongSplitter.RATE}", "-sample_fmt", "s16", "-c:a", "flac", "-compression_level", "8", "-f", "flac")) return null
        return SentParts(to.length())
    }

    private fun convert(part: File, to: File, vararg how: String): Boolean {
        val p = ProcessBuilder(listOf(Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "error", "-y") + how + part.absolutePath)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val done = p.waitFor(5, TimeUnit.MINUTES)
        if (!done) p.destroyForcibly()
        if (!done || p.exitValue() != 0 || part.length() == 0L) { part.delete(); return false }
        to.delete()
        return part.renameTo(to)
    }

    private fun ready(id: String): SentSong? {
        val song = music.data.value.byId[id] ?: return null
        val from = music.file(id)?.takeIf { it.exists() } ?: return null
        val gain = music.gain(id)
        val ext = from.extension.lowercase()
        if (MusicSync.asIs(ext, if (ext == "m4a" || ext == "ogg" || ext == "oga") codec(from) else null, from.length(), song.durationMs)) return SentSong(from.length(), ext, gain)
        val to = copy(id)
        val made = convert(
            File(to.path + ".part"), to, "-i", from.absolutePath, "-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1",
            "-ac", "2", "-af", "aformat=sample_rates=44100|48000", "-c:a", "aac", "-b:a", "256k", "-movflags", "+faststart", "-f", "mp4",
        )
        if (!made) return null
        return SentSong(to.length(), "m4a", gain)
    }

    private fun codec(f: File): String? = runCatching {
        val p = ProcessBuilder(Ffmpeg.tool("ffprobe"), "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=codec_name", "-of", "csv=p=0", f.absolutePath)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor(30, TimeUnit.SECONDS)
        text.trim().trim(',').lowercase().ifBlank { null }
    }.getOrNull()

    // ---------- The exchange ----------

    private var lastSent: MusicPc? = null

    /** Takes the phone's news about the music and gives it the PC's. */
    fun sync(dropbox: Dropbox) {
        MusicPhone.parse(dropbox.readText(MusicFiles.PHONE))?.let(music::fromPhone)
        val d = music.data.value
        if (d.songs.isEmpty() && d.phoneAt == 0L && music.catalogue.isEmpty()) return
        // Half a library mustn't replace a whole one on the phone while the folders are being read, or when one
        // isn't there and it isn't known what's in it: the phone deletes what the PC no longer has.
        if (d.scanning == null && music.looked && d.missing.none { (d.folders[it] ?: 0) == 0 }) {
            val pictures = AppFiles.musicCovers.list().orEmpty().filter { it.endsWith("-s.jpg") }.mapTo(HashSet()) { it.removeSuffix("-s.jpg") }
            val text = MusicCatalogue(songs = d.songs.sortedBy { it.id }, covers = d.songs.map { it.albumId }.filter { it in pictures }.toSortedSet()).toJson()
            val hash = ExportManifest.hash(text)
            if (hash != music.catalogue) {
                dropbox.write(MusicFiles.CATALOGUE, ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(text.toByteArray()) } }.toByteArray())
                music.catalogue = hash
            }
        }
        prepare()
        val ready = d.sent.filterKeys { it in d.wanted && (it in d.onPhone || file(it) != null) }
        val out = MusicPc(catalogue = music.catalogue, shared = d.shared, ready = ready, server = server(), plays = d.mine, days = d.days, moved = music.moved, lyrics = words.ready(d.wanted),
            parts = d.sentParts.filterKeys { it in d.partsWanted && (it in d.partsOnPhone || parts(it) != null) }, split = parts.state.value.known.keys.filterTo(HashSet()) { it in d.wanted }, news = fame.news.value.take(SongFame.SHOWN + 8))
        if (out == lastSent) return
        dropbox.write(MusicFiles.PC, out.copy(writtenAt = System.currentTimeMillis()).toJson())
        lastSent = out
    }

    private companion object { const val MOST = 100; /** They're large: some 14 MB a minute. */ const val MOST_PARTS = 20 }
}
