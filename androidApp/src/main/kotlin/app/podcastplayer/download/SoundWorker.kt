package app.podcastplayer.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.PodcastApp
import app.podcastplayer.diagnostics.CrashLog

/**
 * Measures the sound and voices of what's playing and the top of Up Next, so they're ready before
 * the episode is opened. A worker, because the app may be closed right after a download finishes.
 * If Android stops it, it's started again later and carries on with the episodes still missing.
 */
class SoundWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = CrashLog.during("sound") {
        val repo = (applicationContext as PodcastApp).repository
        repo.sound.measureAhead { repo.nowPlayingId }
        Result.success()
    }

    companion object {
        private const val WORK = "measure-sound"

        /** Asks for a run; cheap when everything is measured. A run already going picks up new episodes itself. */
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SoundWorker>()
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                    .build(),
            )
        }
    }
}
