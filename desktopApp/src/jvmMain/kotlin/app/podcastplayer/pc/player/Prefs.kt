package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookFilter
import app.podcastplayer.core.books.BookSort
import app.podcastplayer.core.books.LibraryView
import app.podcastplayer.core.books.NextView
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** Pausing when another program on the PC plays something. */
@Serializable
data class AutoPausePrefs(
    val on: Boolean = false,
    /** Podcasts and audiobooks too, not just music. */
    val all: Boolean = false,
    /** Start again by itself after this many seconds without sound. */
    val again: Boolean = true,
    val seconds: Int = 60,
    /** Programs that may play at the same time, by the name they're shown with. */
    val alongside: Set<String> = emptySet(),
)

/** The PC player's own settings (the Settings page). */
@Serializable
data class PlayerPrefs(
    val skipBackSec: Int = 15,
    val skipForwardSec: Int = 30,
    /** The old setting, still read for people who chose fewer than its default of 5. */
    val offlineKeep: Int = 5,
    /** Episodes at the top of Up Next kept on this PC; null until chosen in Settings. */
    val keepUpNext: Int? = null,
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
    /** Copied transcripts have each paragraph's start time in front of it. */
    val copyTimes: Boolean = false,
    /** Window Dock views switched off in Settings, by id (WindowDock.VIEWS). */
    val dockViewsOff: Set<String> = emptySet(),
    /** Folders with audiobooks; null until chosen, when Libation's own folder is used if it's there. */
    val bookFolders: List<String>? = null,
    val bookSort: BookSort = BookSort.TITLE,
    /** The Audiobooks page as it was left. */
    val bookFilter: BookFilter = BookFilter.ALL,
    val booksBySeries: Boolean = false,
    /** Ask Audible's public catalogue which series the books belong to, and what's new in them. */
    val bookSeries: Boolean = true,
    /** Ask Open Library, Audible's catalogue and Amazon's pictures for the authors, series, page counts, covers and genres your books don't give. */
    val bookDetails: Boolean = true,
    /** Look up what the books you don't have cost, and which come without copy protection, at Apple's shop and Smashwords. */
    val bookPrices: Boolean = true,
    /** Whose voice reads the audiobooks that are made here. */
    val bookReader: Reader = Reader.EMMA,
    /** The Library and Ebooks pages as they were left. */
    val libraryView: LibraryView = LibraryView(),
    val ebooksView: LibraryView = LibraryView(picked = emptyMap()),
    val libraryTable: Boolean = true,
    /** Without the table: four or five big covers to a row, with more under each. */
    val libraryBig: Boolean = false,
    val libraryFilters: Boolean = true,
    val nextView: NextView = NextView(),
    val podcastsView: PodcastsView = PodcastsView(),
    /** Folders with music: what's in them isn't taken for audiobooks. */
    val musicFolders: List<String> = emptyList(),
    /** The Music page as it was left. */
    val musicTab: MusicTab = MusicTab.PLAYLISTS,
    /** "For you" was open. Apart from [musicTab]: an older version can't read a page it doesn't know, and then none of the settings. */
    val musicForYou: Boolean = false,
    val musicView: SongRule = SongRule(),
    /** Songs play at about the loudness of podcasts, whatever they were made at. */
    val musicLevel: Boolean = true,
    /** The sound of all music on this PC, and what's between two songs. */
    val musicEq: MusicEq = MusicEq(),
    val musicJoin: Join = Join.NONE,
    /** Split songs into vocals, drums, bass and the rest without being asked. */
    val songParts: Boolean = true,
    /** All songs, not only the ones that are played, have stars or are in a playlist. */
    val songPartsAll: Boolean = false,
    /** Ask LRCLIB for lyrics that aren't in the files. */
    val lyrics: Boolean = true,
    /** Ask MusicBrainz, ListenBrainz and Apple how well known songs are, and for songs you don't have. */
    val songFame: Boolean = true,
    /** The code of your ListenBrainz account: it only answers those. */
    val listenBrainz: String = "",
    /** Under each episode in New and Up Next: a line or two on what it's about. */
    val showAbout: Boolean = true,
    /** The keyboard's play, next and previous keys work while another program is in front. */
    val mediaKeys: Boolean = true,
    /** How loud this app is, 0 to 1. */
    val volume: Float = 1f,
    val muted: Boolean = false,
    /** The small player that stays on top, and where on the screen it was put. */
    val miniPlayer: Boolean = false,
    val miniX: Int? = null,
    val miniY: Int? = null,
    val autoPause: AutoPausePrefs = AutoPausePrefs(),
    /** HomePods that were found at home, by name. */
    val homePods: List<String> = emptyList(),
    /** How much later this PC plays than the HomePods when both do, to make up for what the way to the speakers takes. */
    val pcLaterMs: Int = 0,
) {
    /** How many Up Next episodes get an offline copy (and so their sound and voices measured). */
    val upNextKept: Int get() = keepUpNext ?: if (offlineKeep < 5) offlineKeep else ALL

    companion object {
        /** "All of Up Next". */
        const val ALL = 1000
    }
}

object Prefs {
    private val file: File get() = File(AppFiles.dir, "player-settings.json")
    private val _value = MutableStateFlow(
        AppFiles.read(file) { SyncFiles.json.decodeFromString(PlayerPrefs.serializer(), it) } ?: PlayerPrefs()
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
