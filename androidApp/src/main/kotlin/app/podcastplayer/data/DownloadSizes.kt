package app.podcastplayer.data

import android.content.Context

/**
 * The size of each episode's last download. Ads are inserted per download, so a new download of
 * the same episode can be a different file, and then what was worked out from the old one (its
 * transcript's times, ads, sound graph) no longer fits. The size tells the two apart.
 */
class DownloadSizes(context: Context) {
    private val prefs = context.getSharedPreferences("download_sizes", Context.MODE_PRIVATE)

    /** Null when no download was recorded. */
    fun get(episodeId: Long): Long? = prefs.getLong(episodeId.toString(), 0).takeIf { it > 0 }

    fun set(episodeId: Long, bytes: Long) = prefs.edit().putLong(episodeId.toString(), bytes).apply()

    fun forget(episodeIds: Collection<Long>) = prefs.edit().apply { episodeIds.forEach { remove(it.toString()) } }.apply()
}
