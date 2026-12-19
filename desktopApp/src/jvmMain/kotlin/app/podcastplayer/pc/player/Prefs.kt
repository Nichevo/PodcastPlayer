package app.podcastplayer.pc.player

import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** The PC player's own settings (the Settings page). */
@Serializable
data class PlayerPrefs(
    val skipBackSec: Int = 15,
    val skipForwardSec: Int = 30,
    /** Episodes at the top of Up Next kept on this PC. */
    val offlineKeep: Int = 5,
    /** Videos at the top of Up Next saved ahead. */
    val videoSaveAhead: Int = 3,
    /** Highest video resolution saved. */
    val videoMaxHeight: Int = 1080,
    /** How far back the New page looks, in days. */
    val newDays: Int = 14,
    /** Shows in the New page's "My usual shows" filter: heard within this many days. */
    val usualDays: Int = 30,
    /** Saved videos are transcribed too (each video can still be set either way). */
    val videoTranscribe: Boolean = true,
    /** Delete a saved video's file once it's been watched (the transcript stays), unless it's kept. */
    val videoDeleteWatched: Boolean = true,
    /** The episode pane on the right is hidden. */
    val paneHidden: Boolean = false,
    /** Videos page: a grid of thumbnails (else a list), and how wide each thumbnail is. */
    val videoGrid: Boolean = true,
    val videoThumbWidth: Int = 280,
    /** The video window: transcript shown, its width, text size, compact (no title or bar), window size. */
    val videoTranscript: Boolean = true,
    val videoTranscriptWidth: Int = 340,
    val videoTextSize: Int = 13,
    val videoCompact: Boolean = false,
    val videoWindowWidth: Int = 1280,
    val videoWindowHeight: Int = 780,
    /** Use the YouTube account signed in to in the video window (Watch Later, subscriptions). */
    val youtubeAccount: Boolean = true,
    /** Skip ad breaks by themselves (only in offline copies: the ads were found in that very file). */
    val autoSkipAds: Boolean = true,
)

object Prefs {
    private val file: File get() = File(AppFiles.dir, "player-settings.json")
    private val _value = MutableStateFlow(
        runCatching { SyncFiles.json.decodeFromString(PlayerPrefs.serializer(), file.readText()) }.getOrDefault(PlayerPrefs())
    )
    val flow: StateFlow<PlayerPrefs> = _value
    val value: PlayerPrefs get() = _value.value

    @Synchronized
    fun change(block: (PlayerPrefs) -> PlayerPrefs) {
        val next = block(_value.value)
        if (next == _value.value) return
        _value.value = next
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(PlayerPrefs.serializer(), next)) }
    }
}
