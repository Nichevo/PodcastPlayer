package app.podcastplayer.data

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import app.podcastplayer.core.audio.OnnxVoiceEmbedder
import app.podcastplayer.core.audio.SoundAnalyzer
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.audio.VoiceModel
import app.podcastplayer.core.audio.VoiceModelFile
import app.podcastplayer.core.audio.VoicePrintMaker
import app.podcastplayer.core.audio.VoicePrints
import app.podcastplayer.transcribe.AudioDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Where a sound measurement is up to: [fraction] 0..1 of the episode read so far. */
data class SoundWork(val episodeId: Long, val fraction: Float)

/**
 * Each downloaded episode's [SoundProfile] (loudness, tone and voices per second), measured from
 * the file on the phone and kept in the app's files (about 100 KB an hour), and its [VoicePrints]
 * for telling the speakers apart (about 1 MB an hour). Nothing is sent anywhere. The voice model is
 * downloaded once, by itself on Wi-Fi only; until then voices are a rough guess from the profile.
 */
class SoundStore(private val db: AppDatabase, private val context: Context) {
    private val filesDir: File = context.filesDir
    private val modelDir = File(filesDir, "voice-model")
    /** Voiceprints of the episode on screen; other episodes' stay on disk. */
    private val prints = MutableStateFlow<Pair<Long, VoicePrints>?>(null)
    @Volatile private var watching = -1L
    private val loaded = MutableStateFlow<Map<Long, SoundProfile>>(emptyMap())
    private val _work = MutableStateFlow<SoundWork?>(null)
    val work: StateFlow<SoundWork?> = _work.asStateFlow()
    private val lock = Mutex()
    /** Measurements started in the background outlive the screen or worker that asked for them. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = mutableSetOf<Long>()
    /** When an episode was last tried and still isn't complete (no voice model yet, unreadable file). */
    private val triedAt = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    private fun file(id: Long) = File(File(filesDir, "sound").apply { mkdirs() }, "$id.bin")

    private fun printsFile(id: Long) = File(File(filesDir, "sound").apply { mkdirs() }, "$id.voices")

    /** Everything about the episode's sound is measured. */
    private fun complete(id: Long): Boolean = file(id).exists() && printsFile(id).exists()

    /** The episode's voiceprints once measured (null until then). */
    fun observePrints(id: Long): Flow<VoicePrints?> = prints.map { p -> p?.takeIf { it.first == id }?.second }

    /** Loads saved voiceprints for the episode on screen. */
    suspend fun loadPrints(id: Long) = withContext(Dispatchers.IO) {
        watching = id
        if (prints.value?.first == id) return@withContext
        printsFile(id).takeIf { it.exists() }
            ?.let { runCatching { VoicePrints.decode(it.readBytes()) }.getOrNull() }
            ?.let { if (watching == id) prints.value = id to it }
    }

    /** The episode's profile once measured (null until then). */
    fun observe(id: Long): Flow<SoundProfile?> = loaded.map { it[id] }

    /** Loads a saved profile, if there is one. */
    suspend fun load(id: Long): SoundProfile? = withContext(Dispatchers.IO) {
        loaded.value[id] ?: file(id).takeIf { it.exists() }
            ?.let { runCatching { SoundProfile.decode(it.readBytes()) }.getOrNull() }
            ?.also { p -> loaded.value = loaded.value + (id to p) }
    }

    /**
     * Measures the episode from its downloaded file, unless that's already done. Returns the
     * profile, or null if the episode isn't downloaded. One episode at a time.
     */
    suspend fun measure(id: Long, anyNetwork: Boolean = false): SoundProfile? {
        if (complete(id)) load(id)?.let { return it }
        return lock.withLock {
            val before = load(id)
            if (before != null && complete(id)) return@withLock before
            val e = db.episodes().get(id) ?: return@withLock null
            val audio = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() } ?: return@withLock before
            val bytes = audio.length()
            withContext(Dispatchers.Default) {
                val embedder = voiceEmbedder(anyNetwork)
                // Measured before, and still no voice model: nothing more to do for now.
                if (before != null && embedder == null) return@withContext before
                var voices = embedder?.let { VoicePrintMaker(it) }
                val durationMs = (e.durationSec ?: 0) * 1000L
                val analyzer = SoundAnalyzer(AudioDecoder.RATE)
                _work.value = SoundWork(id, 0f)
                var last = 0L
                try {
                    AudioDecoder(audio).decode(
                        chunkSamples = AudioDecoder.RATE * 10,
                        isStopped = { !isActive },
                        onProgress = { pos ->
                            if (durationMs > 0 && pos - last > 30_000) {
                                last = pos
                                _work.value = SoundWork(id, (pos.toFloat() / durationMs).coerceIn(0f, 0.99f))
                            }
                        },
                        onChunk = { samples, offsetMs ->
                            analyzer.add(samples, offsetMs)
                            // Trouble with the voices mustn't cost the rest of the measurement.
                            try {
                                voices?.add(samples, offsetMs)
                            } catch (e: Exception) {
                                Log.w("SoundStore", "Couldn't tell voices apart", e)
                                voices = null
                            }
                            true
                        },
                    )
                    // Stopped part way: half a measurement would look like a whole one.
                    ensureActive()
                    // Downloaded again (or deleted) meanwhile: this measured the old file.
                    if (audio.length() != bytes) return@withContext null
                    val profile = analyzer.result()
                    if (profile.seconds > 0) {
                        withContext(Dispatchers.IO) {
                            save(file(id), profile.encode())
                            voices?.result()?.let {
                                save(printsFile(id), it.encode())
                                if (watching == id) prints.value = id to it
                            }
                        }
                        loaded.value = loaded.value + (id to profile)
                        profile
                    } else null
                } finally {
                    _work.value = null
                    embedder?.close()
                }
            }
        }
    }

    /**
     * Measures what's in the player and the first few downloaded episodes of Up Next, one after
     * another, including ones measured before there were voiceprints. An episode that can't be
     * finished is left alone for an hour.
     */
    suspend fun measureAhead(playing: () -> Long?) {
        while (true) {
            val now = System.currentTimeMillis()
            val next = (listOfNotNull(playing()) + db.queue().ids().take(AHEAD)).firstOrNull { id ->
                !complete(id) && (triedAt[id]?.let { now - it > RETRY_MS } ?: true) &&
                    db.episodes().get(id)?.let { e -> e.downloadState == DownloadState.DONE && e.downloadPath?.let { File(it).exists() } == true } == true
            } ?: return
            try {
                measure(next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SoundStore", "Couldn't measure an episode", e)
            }
            if (complete(next)) triedAt.remove(next) else triedAt[next] = System.currentTimeMillis()
        }
    }

    private companion object {
        /** Up Next episodes (from the top) measured before they're opened. */
        const val AHEAD = 5
        const val RETRY_MS = 60 * 60_000L
    }

    private fun save(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(f)
    }

    /** The voice model ready to use, downloading it first if need be. Null when it can't be had right now. */
    private suspend fun voiceEmbedder(anyNetwork: Boolean): OnnxVoiceEmbedder? = withContext(Dispatchers.IO) {
        try {
            var model = VoiceModelFile.of(modelDir)
            if (!model.exists()) {
                val metered = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                if (metered && !anyNetwork) return@withContext null
                model = Http.downloadClient.newCall(Request.Builder().url(VoiceModel.URL).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    VoiceModelFile.save(resp.body.byteStream(), modelDir)
                }
            }
            OnnxVoiceEmbedder(model, threads = 2)
        } catch (e: Throwable) { // Exception, or the runtime's native library not loading
            Log.w("SoundStore", "No voice model", e)
            null
        }
    }

    /**
     * Measures the episode in the background if it's downloaded and not measured yet. Safe to call
     * often: an episode already waiting or being measured isn't started twice. [anyNetwork]: the
     * voice model may be downloaded on mobile data too.
     */
    fun measureLater(id: Long, anyNetwork: Boolean = false) {
        synchronized(asked) { if (!asked.add(id)) return }
        scope.launch {
            try {
                runCatching { measure(id, anyNetwork) }
            } finally {
                synchronized(asked) { asked.remove(id) }
            }
        }
    }

    /** Forgets an episode's measurement (its file was deleted). */
    fun delete(id: Long) {
        file(id).delete()
        printsFile(id).delete()
        if (prints.value?.first == id) prints.value = null
        loaded.value = loaded.value - id
    }
}
