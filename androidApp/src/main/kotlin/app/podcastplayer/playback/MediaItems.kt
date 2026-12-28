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
    private const val PLAYLIST_PREFIX = "playlist:"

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
