package app.podcastplayer.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeWithPodcast
import java.io.File

object MediaItems {
    const val ROOT = "root"
    const val UP_NEXT = "up_next"
    const val LATEST = "latest"
    const val DOWNLOADED = "downloaded"
    const val PLAYLISTS = "playlists"
    const val BOOKS = "books"
    const val PODCASTS = "podcasts"
    const val MUSIC = "music"
    const val ALBUMS = "albums"
    const val ALL_SONGS = "songs"
    const val SHUFFLE = "shuffle"
    private const val PLAYLIST_PREFIX = "playlist:"
    private const val SONG_LIST = "songlist:"
    private const val ALBUM = "album:"
    /** A song picked from a list in the car: "pick:<list>|<song>". The whole list is queued with it. */
    const val PICK = "pick:"

    fun songListId(id: String) = SONG_LIST + id
    fun albumId(id: String) = ALBUM + id
    fun parseSongList(id: String): String? = if (id.startsWith(SONG_LIST)) id.removePrefix(SONG_LIST) else null
    fun parseAlbum(id: String): String? = if (id.startsWith(ALBUM)) id.removePrefix(ALBUM) else null
    fun pickId(list: String, song: String?) = "$PICK$list|${song.orEmpty()}"
    fun parsePick(id: String): Pair<String, String?>? =
        if (id.startsWith(PICK)) id.removePrefix(PICK).let { it.substringBeforeLast('|') to it.substringAfterLast('|').ifEmpty { null } } else null

    fun pick(list: String, song: String?, title: String): MediaItem = MediaItem.Builder().setMediaId(pickId(list, song))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build())
        .build()

    fun playlistId(id: Long) = PLAYLIST_PREFIX + id
    fun parsePlaylistId(mediaId: String): Long? = mediaId.removePrefix(PLAYLIST_PREFIX).takeIf { mediaId.startsWith(PLAYLIST_PREFIX) }?.toLongOrNull()

    fun playable(e: EpisodeWithPodcast): MediaItem {
        val ep = e.episode
        val local = ep.downloadPath?.takeIf { ep.downloadState == DownloadState.DONE && File(it).exists() }
        val uri: Uri = local?.let { Uri.fromFile(File(it)) } ?: ep.audioUrl.toUri()
        return MediaItem.Builder()
            .setMediaId(ep.id.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ep.title)
                    .setArtist(e.podcastTitle)
                    .setAlbumTitle(e.podcastTitle)
                    .setArtworkUri(e.artworkUrl?.toUri())
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                    .setDurationMs(ep.durationSec?.times(1000))
                    .build()
            )
            .build()
    }

    fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS)
                .build()
        )
        .build()
}
