package app.podcastplayer.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.podcastplayer.core.download.DownloadSettings
import app.podcastplayer.core.download.NetworkPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val download: DownloadSettings = DownloadSettings(),
    val defaultSpeed: Float = 1.0f,
    val skipSilence: Boolean = false,
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    val adSkipSeconds: Int = 60,
    /** Rewind a little when resuming after a long pause. */
    val rewindOnResume: Boolean = true,
    val podcastIndexKey: String = "",
    val podcastIndexSecret: String = "",
    /** Fetch the publisher's transcript when an episode downloads. */
    val fetchFeedTranscripts: Boolean = true,
    /** Transcribe downloaded episodes on the phone with Whisper (free, private). */
    val onDeviceTranscription: Boolean = false,
    val whisperModel: String = "base.en",
    val transcribeOnlyWhileCharging: Boolean = true,
    /** Mark ad breaks found in transcripts and chapters. */
    val detectAds: Boolean = true,
)

class SettingsStore(private val context: Context) {
    private object K {
        val network = stringPreferencesKey("download_network")
        val charging = booleanPreferencesKey("download_charging")
        val keepLatest = intPreferencesKey("keep_latest")
        val capBytes = longPreferencesKey("storage_cap_bytes")
        val minFree = longPreferencesKey("min_free_bytes")
        val deleteAfterPlayed = booleanPreferencesKey("delete_after_played")
        val keepFavourites = booleanPreferencesKey("keep_favourites")
        val speed = floatPreferencesKey("default_speed")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val skipBack = intPreferencesKey("skip_back")
        val skipForward = intPreferencesKey("skip_forward")
        val adSkip = intPreferencesKey("ad_skip")
        val rewindOnResume = booleanPreferencesKey("rewind_on_resume")
        val piKey = stringPreferencesKey("podcast_index_key")
        val piSecret = stringPreferencesKey("podcast_index_secret")
        val feedTranscripts = booleanPreferencesKey("feed_transcripts")
        val onDevice = booleanPreferencesKey("on_device_transcription")
        val whisperModel = stringPreferencesKey("whisper_model")
        val transcribeCharging = booleanPreferencesKey("transcribe_only_charging")
        val detectAds = booleanPreferencesKey("detect_ads")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    private fun Preferences.toSettings(): AppSettings {
        val d = DownloadSettings()
        return AppSettings(
            download = DownloadSettings(
                network = this[K.network]?.let { runCatching { NetworkPolicy.valueOf(it) }.getOrNull() } ?: d.network,
                requireCharging = this[K.charging] ?: d.requireCharging,
                keepLatestPerPodcast = this[K.keepLatest] ?: d.keepLatestPerPodcast,
                storageCapBytes = this[K.capBytes] ?: d.storageCapBytes,
                minFreeBytes = this[K.minFree] ?: d.minFreeBytes,
                deleteAfterPlayed = this[K.deleteAfterPlayed] ?: d.deleteAfterPlayed,
                keepFavourites = this[K.keepFavourites] ?: d.keepFavourites,
            ),
            defaultSpeed = this[K.speed] ?: 1.0f,
            skipSilence = this[K.skipSilence] ?: false,
            skipBackSeconds = this[K.skipBack] ?: 10,
            skipForwardSeconds = this[K.skipForward] ?: 30,
            adSkipSeconds = this[K.adSkip] ?: 60,
            rewindOnResume = this[K.rewindOnResume] ?: true,
            podcastIndexKey = this[K.piKey] ?: "",
            podcastIndexSecret = this[K.piSecret] ?: "",
            fetchFeedTranscripts = this[K.feedTranscripts] ?: true,
            onDeviceTranscription = this[K.onDevice] ?: false,
            whisperModel = this[K.whisperModel] ?: "base.en",
            transcribeOnlyWhileCharging = this[K.transcribeCharging] ?: true,
            detectAds = this[K.detectAds] ?: true,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val s = transform(p.toSettings())
            p[K.network] = s.download.network.name
            p[K.charging] = s.download.requireCharging
            p[K.keepLatest] = s.download.keepLatestPerPodcast
            p[K.capBytes] = s.download.storageCapBytes
            p[K.minFree] = s.download.minFreeBytes
            p[K.deleteAfterPlayed] = s.download.deleteAfterPlayed
            p[K.keepFavourites] = s.download.keepFavourites
            p[K.speed] = s.defaultSpeed
            p[K.skipSilence] = s.skipSilence
            p[K.skipBack] = s.skipBackSeconds
            p[K.skipForward] = s.skipForwardSeconds
            p[K.adSkip] = s.adSkipSeconds
            p[K.rewindOnResume] = s.rewindOnResume
            p[K.piKey] = s.podcastIndexKey.trim()
            p[K.piSecret] = s.podcastIndexSecret.trim()
            p[K.feedTranscripts] = s.fetchFeedTranscripts
            p[K.onDevice] = s.onDeviceTranscription
            p[K.whisperModel] = s.whisperModel
            p[K.transcribeCharging] = s.transcribeOnlyWhileCharging
            p[K.detectAds] = s.detectAds
        }
    }
}
