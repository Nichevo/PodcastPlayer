package app.podcastplayer.ai

import android.content.Context
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.insights.AutoChapter
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.transcript.TranscriptSegment
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.Summarizer
import com.google.mlkit.genai.summarization.SummarizerOptions
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Whether the phone's built-in model (Gemini Nano, through ML Kit) can make chapters. */
enum class AiAvailability { CHECKING, READY, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/**
 * Chapters and a short summary made on the phone by Gemini Nano (Android AICore).
 * Free and private: nothing leaves the phone. Android only lets apps use it while
 * they are on screen, so this runs while the app is open.
 */
class OnDeviceInsights(context: Context) {
    private val app = context.applicationContext

    private fun options(output: Int) = SummarizerOptions.builder(app)
        .setInputType(SummarizerOptions.InputType.ARTICLE)
        .setOutputType(output)
        .setLanguage(SummarizerOptions.Language.ENGLISH)
        .setLongInputAutoTruncationEnabled(true)
        .build()

    suspend fun availability(): AiAvailability = runCatching {
        val s = Summarization.getClient(options(SummarizerOptions.OutputType.ONE_BULLET))
        try {
            when (s.checkFeatureStatus().await()) {
                FeatureStatus.AVAILABLE -> AiAvailability.READY
                FeatureStatus.DOWNLOADABLE -> AiAvailability.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> AiAvailability.DOWNLOADING
                else -> AiAvailability.UNAVAILABLE
            }
        } finally { s.close() }
    }.getOrDefault(AiAvailability.UNAVAILABLE)

    /** Fetches the model (a one-off download by Android, shared with other apps). */
    suspend fun download() {
        val s = Summarization.getClient(options(SummarizerOptions.OutputType.ONE_BULLET))
        try {
            suspendCancellableCoroutine { cont ->
                s.downloadFeature(object : DownloadCallback {
                    override fun onDownloadStarted(bytesToDownload: Long) {}
                    override fun onDownloadProgress(totalBytesDownloaded: Long) {}
                    override fun onDownloadCompleted() { if (cont.isActive) cont.resume(Unit) }
                    override fun onDownloadFailed(e: GenAiException) { if (cont.isActive) cont.resumeWithException(e) }
                })
            }
        } finally { s.close() }
    }

    private suspend fun summarise(s: Summarizer, text: String): String =
        s.runInference(SummarizationRequest.builder(text).build()).await().summary

    /**
     * Summarises each stretch of the transcript into a one-line chapter title, then the
     * titles into a three-point episode summary. [onProgress] gets (done, total) chapters.
     */
    suspend fun make(
        lines: List<TranscriptSegment>,
        ads: List<AdSegment>,
        durationMs: Long,
        onProgress: (Int, Int) -> Unit,
    ): Pair<List<AutoChapter>, String?> {
        val chunks = AutoChapters.chunks(lines, ads, durationMs)
        require(chunks.isNotEmpty()) { "The transcript has no timings to make chapters from." }
        val chapters = mutableListOf<AutoChapter>()
        val chapterModel = Summarization.getClient(options(SummarizerOptions.OutputType.ONE_BULLET))
        try {
            onProgress(0, chunks.size)
            chunks.forEachIndexed { i, c ->
                chapters += when {
                    c.ad -> AutoChapter(c.startMs, "Ad break", ad = true)
                    c.text.length < AutoChapters.MIN_CHARS -> AutoChapter(c.startMs, AutoChapters.title(c.text, 60))
                    else -> AutoChapter(c.startMs, AutoChapters.title(summarise(chapterModel, c.text)))
                }
                onProgress(i + 1, chunks.size)
            }
        } finally { chapterModel.close() }

        // The summary needs 400+ characters of input; pad short episodes with their opening.
        var input = AutoChapters.summaryInput(chapters)
        if (input.length < AutoChapters.MIN_CHARS) {
            input += "\n" + chunks.filter { !it.ad }.joinToString(" ") { it.text }.take(8000)
        }
        val summary = if (input.length < AutoChapters.MIN_CHARS) null else runCatching {
            val s = Summarization.getClient(options(SummarizerOptions.OutputType.THREE_BULLETS))
            try { summarise(s, input).trim() } finally { s.close() }
        }.getOrNull()
        return chapters to summary
    }
}
