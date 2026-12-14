package app.podcastplayer.transcribe

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.podcastplayer.R
import app.podcastplayer.core.transcript.WhisperModel
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Whisper model files, downloaded once into the app's private storage. */
object WhisperModelStore {
    private const val WORK = "whisper-model"
    const val KEY_MODEL = "model"
    const val KEY_PROGRESS = "progress"

    fun dir(context: Context): File = File(context.filesDir, "whisper").apply { mkdirs() }

    fun file(context: Context, model: WhisperModel): File = File(dir(context), model.fileName)

    fun isInstalled(context: Context, model: WhisperModel): Boolean =
        file(context, model).let { it.exists() && it.length() > model.approxBytes / 2 }

    fun installed(context: Context): List<WhisperModel> = WhisperModels.all.filter { isInstalled(context, it) }

    fun download(context: Context, model: WhisperModel) {
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresStorageNotLow(true).build())
            .setInputData(workDataOf(KEY_MODEL to model.id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancelDownload(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(WORK)

    fun delete(context: Context, model: WhisperModel) {
        file(context, model).delete()
    }

    /** Download state for the settings screen: model id and 0..1 progress, or null when idle. */
    fun observeDownload(context: Context): Flow<Pair<String, Float>?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK).map { infos ->
            val w = infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } ?: return@map null
            val id = w.progress.getString(KEY_MODEL) ?: ""
            id to w.progress.getFloat(KEY_PROGRESS, 0f)
        }
}

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val model = WhisperModels.byId(inputData.getString(WhisperModelStore.KEY_MODEL))
        val target = WhisperModelStore.file(applicationContext, model)
        val part = File(target.path + ".part")
        runCatching { setForeground(info(model, 0)) }
        try {
            Http.downloadClient.newCall(Request.Builder().url(model.url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val total = resp.body.contentLength().takeIf { it > 0 } ?: model.approxBytes
                var read = 0L
                var lastReport = 0L
                resp.body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (read - lastReport > 2 * 1024 * 1024) {
                                lastReport = read
                                val p = read.toFloat() / total
                                setProgress(workDataOf(WhisperModelStore.KEY_MODEL to model.id, WhisperModelStore.KEY_PROGRESS to p))
                                runCatching { setForeground(info(model, (p * 100).toInt())) }
                            }
                        }
                    }
                }
            }
            if (!part.renameTo(target)) throw IOException("Couldn't save the model")
            Transcription.schedule(applicationContext)
            Result.success()
        } catch (e: Exception) {
            part.delete()
            if (isStopped) Result.failure() else if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun info(model: WhisperModel, percent: Int): ForegroundInfo {
        Transcription.ensureChannel(applicationContext)
        val n = NotificationCompat.Builder(applicationContext, Transcription.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Downloading ${model.label} transcription model")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, percent == 0)
            .build()
        return ForegroundInfo(model.id.hashCode(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(WhisperModels.default, 0)
}
