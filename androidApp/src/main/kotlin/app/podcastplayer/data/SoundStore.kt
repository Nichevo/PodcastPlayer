package app.podcastplayer.data

import app.podcastplayer.core.audio.SoundAnalyzer
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.transcribe.AudioDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Where a sound measurement is up to: [fraction] 0..1 of the episode read so far. */
data class SoundWork(val episodeId: Long, val fraction: Float)

/**
 * Each downloaded episode's [SoundProfile] (loudness, tone and voices per second), measured from
 * the file on the phone and kept in the app's files (about 100 KB an hour). Nothing is sent anywhere.
 */
class SoundStore(private val db: AppDatabase, private val filesDir: File) {
    private val loaded = MutableStateFlow<Map<Long, SoundProfile>>(emptyMap())
    private val _work = MutableStateFlow<SoundWork?>(null)
    val work: StateFlow<SoundWork?> = _work.asStateFlow()
    private val lock = Mutex()
    /** Measurements started in the background outlive the screen or worker that asked for them. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = mutableSetOf<Long>()

    private fun file(id: Long) = File(File(filesDir, "sound").apply { mkdirs() }, "$id.bin")

    fun has(id: Long): Boolean = id in loaded.value || file(id).exists()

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
    suspend fun measure(id: Long): SoundProfile? {
        load(id)?.let { return it }
        return lock.withLock {
            load(id)?.let { return@withLock it }
            val e = db.episodes().get(id) ?: return@withLock null
            val audio = e.downloadPath?.let(::File)?.takeIf { e.downloadState == DownloadState.DONE && it.exists() } ?: return@withLock null
            withContext(Dispatchers.Default) {
                val durationMs = (e.durationSec ?: 0) * 1000L
                val analyzer = SoundAnalyzer(AudioDecoder.RATE)
                _work.value = SoundWork(id, 0f)
                var last = 0L
                try {
                    AudioDecoder(audio).decode(
                        chunkSamples = AudioDecoder.RATE * 10,
                        isStopped = { false },
                        onProgress = { pos ->
                            if (durationMs > 0 && pos - last > 30_000) {
                                last = pos
                                _work.value = SoundWork(id, (pos.toFloat() / durationMs).coerceIn(0f, 0.99f))
                            }
                        },
                        onChunk = { samples, offsetMs -> analyzer.add(samples, offsetMs); true },
                    )
                    val profile = analyzer.result()
                    if (profile.seconds > 0) {
                        withContext(Dispatchers.IO) {
                            val f = file(id)
                            val tmp = File(f.parentFile, f.name + ".tmp")
                            tmp.writeBytes(profile.encode())
                            tmp.renameTo(f)
                        }
                        loaded.value = loaded.value + (id to profile)
                        profile
                    } else null
                } finally {
                    _work.value = null
                }
            }
        }
    }

    /**
     * Measures the episode in the background if it's downloaded and not measured yet. Safe to call
     * often: an episode already waiting or being measured isn't started twice.
     */
    fun measureLater(id: Long) {
        if (id in loaded.value) return
        synchronized(asked) { if (!asked.add(id)) return }
        scope.launch {
            try {
                runCatching { measure(id) }
            } finally {
                synchronized(asked) { asked.remove(id) }
            }
        }
    }

    /** Forgets an episode's measurement (its file was deleted). */
    fun delete(id: Long) {
        file(id).delete()
        loaded.value = loaded.value - id
    }
}
