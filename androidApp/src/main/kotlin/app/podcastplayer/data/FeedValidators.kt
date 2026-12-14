package app.podcastplayer.data

import android.content.Context

/**
 * Remembers, per podcast, which version of its feed is stored (the server's ETag and
 * Last-Modified), so a refresh can ask for "anything newer?" instead of downloading and
 * re-reading a feed that hasn't changed. Saved only after the feed's episodes are stored.
 */
class FeedValidators(context: Context) {
    private val prefs = context.getSharedPreferences("feed_versions", Context.MODE_PRIVATE)

    fun get(podcastId: Long): Http.FeedValidator? {
        val parts = prefs.getString(podcastId.toString(), null)?.split('\n') ?: return null
        val etag = parts.getOrNull(0)?.ifEmpty { null }
        val modified = parts.getOrNull(1)?.ifEmpty { null }
        return if (etag == null && modified == null) null else Http.FeedValidator(etag, modified)
    }

    fun set(podcastId: Long, v: Http.FeedValidator?) {
        prefs.edit().apply {
            if (v == null) remove(podcastId.toString())
            else putString(podcastId.toString(), (v.etag ?: "") + "\n" + (v.lastModified ?: ""))
        }.apply()
    }
}
