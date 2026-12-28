package app.podcastplayer.books

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/** Opens a book that is several files as one long recording, so its place is the place in the whole book. */
@OptIn(UnstableApi::class)
class BookSources(private val usual: MediaSource.Factory, private val books: BookStore) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply { usual.setDrmSessionManagerProvider(provider) }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply { usual.setLoadErrorHandlingPolicy(policy) }
    override fun getSupportedTypes(): IntArray = usual.supportedTypes

    override fun createMediaSource(item: MediaItem): MediaSource {
        val b = item.bookId?.let { books.data.value.book(it) }
        if (b == null || b.parts.size < 2) return usual.createMediaSource(item)
        val whole = ConcatenatingMediaSource2.Builder().setMediaSourceFactory(usual).setMediaItem(item)
        b.parts.forEachIndexed { i, p -> whole.add(MediaItem.fromUri(books.file(b, i).toUri()), p.durationMs) }
        return whole.build()
    }
}
