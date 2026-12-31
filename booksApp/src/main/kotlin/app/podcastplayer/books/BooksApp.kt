package app.podcastplayer.books

import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.podcastplayer.books.data.LibraryStore
import app.podcastplayer.update.AppUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.TimeUnit

class BooksApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var store: LibraryStore
        private set

    lateinit var updates: AppUpdates
        private set

    /** Something changed: the open app sends it at once. */
    val changed = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate() {
        super.onCreate()
        updates = AppUpdates(this, scope, Regex("""books-(\d+)\.apk"""), possible = !BuildConfig.DEBUG)
        store = LibraryStore(filesDir, scope) { changed.trySend(Unit); SendWorker.schedule(this) }
    }
}

/** Sends what you changed when the app is closed again, or when there's a connection again. */
class SendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if ((applicationContext as BooksApp).store.sync(applicationContext)) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<SendWorker>().setInitialDelay(20, TimeUnit.SECONDS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("send", ExistingWorkPolicy.REPLACE, work)
        }
    }
}
