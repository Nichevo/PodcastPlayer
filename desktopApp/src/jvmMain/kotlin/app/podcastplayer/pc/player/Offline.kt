package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Offline copies of the top of Up Next, so the PC plays from disk: no buffering, and seeking is
 * instant. Episodes the helper has just transcribed keep that very file (the ad times were found
 * in it); the rest are downloaded. Copies that drop out of the top of Up Next are deleted.
 */
object Offline {
    /** How many episodes at the top of Up Next get a copy (Settings). */
    val KEEP: Int get() = Prefs.value.upNextKept
    /** Copies are only deleted once an episode is further down than this (a little slack for reordering). */
    private val PRUNE_BELOW: Int get() = KEEP + 3

    private val _downloading = MutableStateFlow<String?>(null)
    /** Key of the episode being downloaded, if any. */
    val downloading: StateFlow<String?> = _downloading
    private val _have = MutableStateFlow(scan())
    /** Keys with an offline copy. */
    val have: StateFlow<Set<String>> = _have
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Episodes asked for by hand (the Sound tab), downloaded first and kept while the app runs. */
    private val _asked = MutableStateFlow<Map<String, SyncEpisode>>(emptyMap())
    val asked: StateFlow<Map<String, SyncEpisode>> = _asked
    /** Why the last download of an episode failed. */
    private val _failed = MutableStateFlow<Map<String, String>>(emptyMap())
    val failed: StateFlow<Map<String, String>> = _failed

    /** Gets an offline copy of any episode, in Up Next or not. */
    fun ask(e: SyncEpisode) {
        failedAt.remove(e.key)
        _failed.update { it - e.key }
        _asked.update { it + (e.key to e) }
        soon()
    }

    private fun scan(): Set<String> =
        AppFiles.offline.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }.map { it.nameWithoutExtension }.toSet()

    /** The offline copy of an episode, if there is one. */
    fun file(key: String): File? =
        AppFiles.offline.listFiles { f -> f.isFile && f.nameWithoutExtension == key && !f.name.endsWith(".part") }?.firstOrNull()

    /** What the player should open: the offline copy, else the link. */
    fun source(key: String, audioUrl: String): String = file(key)?.absolutePath ?: audioUrl

    /** Takes over a file the helper finished with. False if it couldn't be moved. */
    fun adopt(key: String, audio: File): Boolean = runCatching {
        // Not while its sound is being measured: Windows won't replace a file that's being read.
        synchronized(Sound) {
            val old = file(key)
            val sameFile = old?.length() == audio.length()
            old?.delete()
            Files.move(audio.toPath(), File(AppFiles.offline, "$key.${audio.extension.ifBlank { "mp3" }}").toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (old != null && !sameFile) Sound.forget(key)
        }
        _have.value = scan()
        true
    }.getOrDefault(false)

    /** True for episodes high enough in Up Next to keep their audio. */
    fun wanted(lib: Library, key: String): Boolean = key in lib.data.value.upNext.take(KEEP)

    fun soon() { wake.trySend(Unit) }

    /** Keeps copies of the top of Up Next, checking every 10 minutes and soon after a change. */
    fun start(lib: Library, scope: CoroutineScope, playing: () -> String?) = scope.launch(Dispatchers.IO) {
        launch { lib.data.map { it.upNext.take(KEEP) }.distinctUntilChanged().collect { soon() } }
        launch { Prefs.flow.map { it.upNextKept }.distinctUntilChanged().collect { soon() } }
        while (isActive) {
            runCatching { prune(lib, playing()) }
            val next = (_asked.value.values + lib.data.value.queue().take(KEEP)).firstOrNull { e ->
                e.audioUrl.isNotBlank() && file(e.key) == null &&
                    (failedAt[e.key]?.let { System.currentTimeMillis() - it > 60 * 60_000 } ?: true)
            }
            if (next != null) {
                _downloading.value = next.key
                try {
                    val ext = next.audioUrl.substringBefore('?').substringAfterLast('.', "mp3").lowercase()
                        .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "mp3"
                    Net.download(next.audioUrl, File(AppFiles.offline, "${next.key}.$ext"))
                } catch (e: Exception) {
                    failedAt[next.key] = System.currentTimeMillis()
                    _failed.update { it + (next.key to (e.message ?: "The download failed")) }
                } finally {
                    _downloading.value = null
                    _have.value = scan()
                }
                continue
            }
            withTimeoutOrNull(10 * 60_000L) { wake.receive() }
        }
    }

    private fun prune(lib: Library, playing: String?) {
        val keep = lib.data.value.upNext.take(PRUNE_BELOW).toSet() + listOfNotNull(playing, lib.data.value.nowPlaying) + _asked.value.keys
        AppFiles.offline.listFiles().orEmpty().forEach { f ->
            val key = f.name.substringBefore('.')
            // A leftover .part from a run that was cut off is deleted too.
            if (key !in keep || (f.name.endsWith(".part") && key != _downloading.value)) f.delete()
        }
        _have.value = scan()
    }
}
