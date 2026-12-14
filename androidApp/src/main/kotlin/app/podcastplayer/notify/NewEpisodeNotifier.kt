package app.podcastplayer.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.podcastplayer.MainActivity
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.Repository
import app.podcastplayer.download.Downloads
import app.podcastplayer.core.util.Durations
import kotlinx.coroutines.launch

/**
 * A notification for each new episode of a podcast with "Notify me" on, with Play next,
 * Add to end and Download buttons. Five or more at once are summed up in one notification.
 */
object NewEpisodeNotifier {
    private const val CHANNEL = "new_episodes"
    private const val GROUP = "new_episodes"
    private const val SUMMARY_ID = 41_000
    private const val MAX_SINGLE = 4

    const val ACTION_PLAY_NEXT = "app.podcastplayer.notify.PLAY_NEXT"
    const val ACTION_ADD_END = "app.podcastplayer.notify.ADD_END"
    const val ACTION_DOWNLOAD = "app.podcastplayer.notify.DOWNLOAD"
    const val EXTRA_EPISODE = "episode"

    suspend fun notify(context: Context, repo: Repository, newIds: List<Long>) {
        if (newIds.isEmpty()) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        val episodes = repo.db.episodes().getAll(newIds)
        val podcasts = repo.db.podcasts().all().associateBy { it.id }
        val wanted = episodes.filter { podcasts[it.podcastId]?.notifyNew == true }
            .sortedByDescending { it.publishedAt }
        if (wanted.isEmpty()) return
        ensureChannel(nm)
        val queued = repo.db.queue().ids().toSet()

        if (wanted.size > MAX_SINGLE) {
            val lines = wanted.take(6).map { "${podcasts[it.podcastId]?.title ?: ""}: ${it.title}" }
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("${wanted.size} new episodes")
                .setContentText(lines.first())
                .setStyle(NotificationCompat.InboxStyle().also { st -> lines.forEach { st.addLine(it) } })
                .setContentIntent(open(context, null))
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(SUMMARY_ID, n) }
            return
        }

        for (e in wanted) {
            val podcast = podcasts[e.podcastId]
            val len = e.durationSec?.let { Durations.short(it) }
            val id = notificationId(e.id)
            val b = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(e.title)
                .setContentText(listOfNotNull(podcast?.title, len).joinToString(" · "))
                .setSubText(if (e.id in queued) "Added to Up Next" else null)
                .setContentIntent(open(context, e.id))
                .setGroup(GROUP)
                .setAutoCancel(true)
            if (e.id !in queued) {
                b.addAction(0, "Play next", action(context, ACTION_PLAY_NEXT, e.id))
                b.addAction(0, "Add to end", action(context, ACTION_ADD_END, e.id))
            }
            if (e.downloadState != DownloadState.DONE && e.downloadState != DownloadState.DOWNLOADING) {
                b.addAction(0, "Download", action(context, ACTION_DOWNLOAD, e.id))
            }
            runCatching { nm.notify(id, b.build()) }
        }
    }

    fun notificationId(episodeId: Long): Int = 42_000 + (episodeId % 100_000).toInt()

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "New episodes", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun open(context: Context, episodeId: Long?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { if (episodeId != null) putExtra(MainActivity.EXTRA_OPEN, MainActivity.episodeRoute(episodeId)) }
        return PendingIntent.getActivity(
            context, (episodeId ?: 0L).toInt(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun action(context: Context, action: String, episodeId: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (action.hashCode() * 31 + episodeId).toInt(),
            Intent(context, NewEpisodeActionReceiver::class.java).setAction(action).putExtra(EXTRA_EPISODE, episodeId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

/** Handles the buttons on new-episode notifications. */
class NewEpisodeActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PodcastApp
        val id = intent.getLongExtra(NewEpisodeNotifier.EXTRA_EPISODE, 0).takeIf { it > 0 } ?: return
        val result = goAsync()
        app.appScope.launch {
            try {
                val repo = app.repository
                when (intent.action) {
                    NewEpisodeNotifier.ACTION_PLAY_NEXT -> repo.addToUpNext(listOf(id), playNext = true, currentId = repo.nowPlayingId)
                    NewEpisodeNotifier.ACTION_ADD_END -> repo.addToUpNext(listOf(id), playNext = false)
                    NewEpisodeNotifier.ACTION_DOWNLOAD -> {
                        val e = repo.db.episodes().get(id)
                        if (e != null && Downloads.enqueue(app, id, repo.settings.current(), repo.db.podcasts().get(e.podcastId), getNow = true)) {
                            repo.db.episodes().setDownload(id, DownloadState.QUEUED, 0f, null, 0, null)
                        }
                    }
                }
                context.getSystemService(android.app.NotificationManager::class.java).cancel(NewEpisodeNotifier.notificationId(id))
            } finally {
                result.finish()
            }
        }
    }
}
