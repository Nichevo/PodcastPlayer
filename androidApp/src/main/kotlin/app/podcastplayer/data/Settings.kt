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
import app.podcastplayer.core.audio.SpeechEffects
import app.podcastplayer.core.audio.VolumeBoost
import app.podcastplayer.core.download.DownloadSettings
import app.podcastplayer.core.download.NetworkPolicy
import app.podcastplayer.core.library.PodcastSort
import app.podcastplayer.core.playback.PlayerShelf
import app.podcastplayer.core.playback.ShelfButton
import app.podcastplayer.core.library.RecentOptions
import app.podcastplayer.core.library.RecentSort
import app.podcastplayer.core.library.RecentWindow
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
    /** Skip found ads without a tap in every podcast (each podcast can also turn it on by itself). */
    val skipAdsEverywhere: Boolean = false,
    val export: ExportSettings = ExportSettings(),
    /** Sort and filters on the New tab. */
    val recent: RecentOptions = RecentOptions(),
    /** What swiping an episode right / left does in episode lists. */
    val swipeRight: SwipeAction = SwipeAction.PLAY_NEXT,
    val swipeLeft: SwipeAction = SwipeAction.PLAY_LAST,
    /** Playlist that the "Add to playlist" swipe uses; 0 = ask each time. */
    val swipePlaylistId: Long = 0,
    /** Set the media volume back to what it last was on each output device (car, earbuds, speaker). */
    val rememberDeviceVolume: Boolean = true,
    /** Volume boost, voice clarity and mono, for every podcast. */
    val effects: SpeechEffects = SpeechEffects(),
    /** Order of the Podcasts tab. */
    val podcastSort: PodcastSort = PodcastSort.LATEST,
    /** Buttons on the player's shelf, in order. */
    val playerShelf: List<ShelfButton> = PlayerShelf.defaults,
    /** Under each episode in New and Up Next: a line or two on what it's about. */
    val showAbout: Boolean = true,
)

/** A swipe on an episode row. The Up Next actions remove an episode that's already queued. */
enum class SwipeAction(val label: String, val verb: String, val upNext: Boolean) {
    PLAY_NEXT("Play next", "play next", true),
    PLAY_LAST("End of Up Next", "add to the end of Up Next", true),
    PLAYLIST("Add to playlist", "add to a playlist", false),
    NONE("Nothing", "do nothing", false),
}

object ExportTargetKind {
    const val OFF = "off"
    const val FOLDER = "folder"
    const val DROPBOX = "dropbox"
}

/** The nightly export of pages, stats and data to a folder or Dropbox. */
data class ExportSettings(
    val target: String = ExportTargetKind.OFF,
    /** A folder picked with the system picker (content:// tree URI). */
    val folderUri: String = "",
    val folderName: String = "",
    /** From the user's own Dropbox app (App folder access). */
    val dropboxAppKey: String = "",
    val dropboxRefreshToken: String = "",
    /** PKCE verifier between opening the Dropbox page and pasting the code. */
    val dropboxVerifier: String = "",
    val wifiOnly: Boolean = true,
    val includeTranscripts: Boolean = true,
    val lastExportAt: Long = 0,
    val lastExportMessage: String = "",
    /** AudioBackupMode name: which episodes' audio is copied too. */
    val audio: String = "OFF",
    val lastAudioAt: Long = 0,
    val lastAudioMessage: String = "",
    /** Leave transcription of Up Next and usual shows to the PC helper while it's running. */
    val pcHelper: Boolean = false,
    /** Share Up Next, positions and played state with the PC player. */
    val pcSync: Boolean = false,
) {
    val dropboxConnected: Boolean get() = dropboxAppKey.isNotBlank() && dropboxRefreshToken.isNotBlank()
    val ready: Boolean get() = when (target) {
        ExportTargetKind.FOLDER -> folderUri.isNotBlank()
        ExportTargetKind.DROPBOX -> dropboxConnected
        else -> false
    }
}

class SettingsStore(private val context: Context) {
    private object K {
        val network = stringPreferencesKey("download_network")
        val charging = booleanPreferencesKey("download_charging")
        val keepLatest = intPreferencesKey("keep_latest")
        val capBytes = longPreferencesKey("storage_cap_bytes")
        val minFree = longPreferencesKey("min_free_bytes")
        val deleteAfterPlayed = booleanPreferencesKey("delete_after_played")
        val keepFavourites = booleanPreferencesKey("keep_favourites")
        val autoPausedUntil = longPreferencesKey("auto_downloads_paused_until")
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
        val skipAdsEverywhere = booleanPreferencesKey("skip_ads_everywhere")
        val exportTarget = stringPreferencesKey("export_target")
        val exportFolderUri = stringPreferencesKey("export_folder_uri")
        val exportFolderName = stringPreferencesKey("export_folder_name")
        val dropboxAppKey = stringPreferencesKey("dropbox_app_key")
        val dropboxRefresh = stringPreferencesKey("dropbox_refresh_token")
        val dropboxVerifier = stringPreferencesKey("dropbox_verifier")
        val exportWifiOnly = booleanPreferencesKey("export_wifi_only")
        val exportTranscripts = booleanPreferencesKey("export_transcripts")
        val exportAudio = stringPreferencesKey("export_audio")
        val pcHelper = booleanPreferencesKey("pc_helper")
        val pcSync = booleanPreferencesKey("pc_sync")
        val lastAudioAt = longPreferencesKey("export_audio_last_at")
        val lastAudioMessage = stringPreferencesKey("export_audio_last_message")
        val lastExportAt = longPreferencesKey("last_export_at")
        val lastExportMessage = stringPreferencesKey("last_export_message")
        val recentSort = stringPreferencesKey("recent_sort")
        val recentWindow = stringPreferencesKey("recent_window")
        val recentUnplayed = booleanPreferencesKey("recent_unplayed_only")
        val recentHideQueued = booleanPreferencesKey("recent_hide_queued")
        val recentUsualOnly = booleanPreferencesKey("recent_usual_only")
        val swipePlaylist = longPreferencesKey("swipe_playlist_id")
        val swipeRight = stringPreferencesKey("swipe_right")
        val swipeLeft = stringPreferencesKey("swipe_left")
        val deviceVolume = booleanPreferencesKey("remember_device_volume")
        val showAbout = booleanPreferencesKey("show_about")
        val boost = stringPreferencesKey("volume_boost")
        val clarity = booleanPreferencesKey("voice_clarity")
        val mono = booleanPreferencesKey("mono_audio")
        val podcastSort = stringPreferencesKey("podcast_sort")
        val playerShelf = stringPreferencesKey("player_shelf")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    /** Every setting by its stored name, with its type in front. Without keys, sign-ins and what's only true for this phone. */
    suspend fun backup(): Map<String, String> = context.dataStore.data.first().asMap().entries.filter { it.key.name !in NOT_IN_BACKUP }.mapNotNull { (k, v) ->
        when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> null }?.let { k.name to "$it:$v" }
    }.toMap()

    /** Takes over the settings of a [backup]; one that can't be read is left as it is here. */
    suspend fun restore(backup: Map<String, String>) {
        context.dataStore.edit { p ->
            for ((name, typed) in backup) {
                if (name in NOT_IN_BACKUP) continue
                val v = typed.substringAfter(':')
                when (typed.substringBefore(':')) {
                    "b" -> v.toBooleanStrictOrNull()?.let { p[booleanPreferencesKey(name)] = it }
                    "i" -> v.toIntOrNull()?.let { p[intPreferencesKey(name)] = it }
                    "l" -> v.toLongOrNull()?.let { p[longPreferencesKey(name)] = it }
                    "f" -> v.toFloatOrNull()?.let { p[floatPreferencesKey(name)] = it }
                    "s" -> p[stringPreferencesKey(name)] = v
                }
            }
            // Fails here, and changes nothing, if one isn't of the kind this version expects.
            p.toSettings()
        }
    }

    private companion object {
        val NOT_IN_BACKUP = setOf(
            K.piKey, K.piSecret, K.dropboxAppKey, K.dropboxRefresh, K.dropboxVerifier, K.exportTarget, K.exportFolderUri, K.exportFolderName,
            K.lastExportAt, K.lastExportMessage, K.lastAudioAt, K.lastAudioMessage, K.autoPausedUntil, K.swipePlaylist,
        ).map { it.name }.toSet()
    }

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
                autoPausedUntil = this[K.autoPausedUntil] ?: 0,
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
            skipAdsEverywhere = this[K.skipAdsEverywhere] ?: false,
            export = ExportSettings(
                target = this[K.exportTarget] ?: ExportTargetKind.OFF,
                folderUri = this[K.exportFolderUri] ?: "",
                folderName = this[K.exportFolderName] ?: "",
                dropboxAppKey = this[K.dropboxAppKey] ?: "",
                dropboxRefreshToken = this[K.dropboxRefresh] ?: "",
                dropboxVerifier = this[K.dropboxVerifier] ?: "",
                wifiOnly = this[K.exportWifiOnly] ?: true,
                includeTranscripts = this[K.exportTranscripts] ?: true,
                lastExportAt = this[K.lastExportAt] ?: 0,
                lastExportMessage = this[K.lastExportMessage] ?: "",
                audio = this[K.exportAudio] ?: "OFF",
                pcHelper = this[K.pcHelper] ?: false,
                pcSync = this[K.pcSync] ?: false,
                lastAudioAt = this[K.lastAudioAt] ?: 0,
                lastAudioMessage = this[K.lastAudioMessage] ?: "",
            ),
            recent = RecentOptions(
                sort = this[K.recentSort]?.let { runCatching { RecentSort.valueOf(it) }.getOrNull() } ?: RecentSort.NEWEST,
                window = this[K.recentWindow]?.let { runCatching { RecentWindow.valueOf(it) }.getOrNull() } ?: RecentWindow.WEEK,
                unplayedOnly = this[K.recentUnplayed] ?: true,
                hideQueued = this[K.recentHideQueued] ?: false,
                usualOnly = this[K.recentUsualOnly] ?: false,
            ),
            swipeRight = this[K.swipeRight]?.let { runCatching { SwipeAction.valueOf(it) }.getOrNull() } ?: SwipeAction.PLAY_NEXT,
            swipeLeft = this[K.swipeLeft]?.let { runCatching { SwipeAction.valueOf(it) }.getOrNull() } ?: SwipeAction.PLAY_LAST,
            swipePlaylistId = this[K.swipePlaylist] ?: 0L,
            rememberDeviceVolume = this[K.deviceVolume] ?: true,
            showAbout = this[K.showAbout] ?: true,
            effects = SpeechEffects(
                boost = this[K.boost]?.let { runCatching { VolumeBoost.valueOf(it) }.getOrNull() } ?: VolumeBoost.OFF,
                voiceClarity = this[K.clarity] ?: false,
                mono = this[K.mono] ?: false,
            ),
            podcastSort = this[K.podcastSort]?.let { runCatching { PodcastSort.valueOf(it) }.getOrNull() } ?: PodcastSort.LATEST,
            playerShelf = PlayerShelf.parse(this[K.playerShelf]),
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
            p[K.autoPausedUntil] = s.download.autoPausedUntil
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
            p[K.skipAdsEverywhere] = s.skipAdsEverywhere
            p[K.exportTarget] = s.export.target
            p[K.exportFolderUri] = s.export.folderUri
            p[K.exportFolderName] = s.export.folderName
            p[K.dropboxAppKey] = s.export.dropboxAppKey.trim()
            p[K.dropboxRefresh] = s.export.dropboxRefreshToken
            p[K.dropboxVerifier] = s.export.dropboxVerifier
            p[K.exportWifiOnly] = s.export.wifiOnly
            p[K.exportTranscripts] = s.export.includeTranscripts
            p[K.lastExportAt] = s.export.lastExportAt
            p[K.lastExportMessage] = s.export.lastExportMessage
            p[K.exportAudio] = s.export.audio
            p[K.pcHelper] = s.export.pcHelper
            p[K.pcSync] = s.export.pcSync
            p[K.lastAudioAt] = s.export.lastAudioAt
            p[K.lastAudioMessage] = s.export.lastAudioMessage
            p[K.recentSort] = s.recent.sort.name
            p[K.recentWindow] = s.recent.window.name
            p[K.recentUnplayed] = s.recent.unplayedOnly
            p[K.recentHideQueued] = s.recent.hideQueued
            p[K.recentUsualOnly] = s.recent.usualOnly
            p[K.swipePlaylist] = s.swipePlaylistId
            p[K.swipeRight] = s.swipeRight.name
            p[K.swipeLeft] = s.swipeLeft.name
            p[K.deviceVolume] = s.rememberDeviceVolume
            p[K.showAbout] = s.showAbout
            p[K.boost] = s.effects.boost.name
            p[K.clarity] = s.effects.voiceClarity
            p[K.mono] = s.effects.mono
            p[K.podcastSort] = s.podcastSort.name
            p[K.playerShelf] = PlayerShelf.format(s.playerShelf)
        }
    }
}
