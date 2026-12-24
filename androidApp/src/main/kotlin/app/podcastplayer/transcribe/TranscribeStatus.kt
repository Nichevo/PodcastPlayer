package app.podcastplayer.transcribe

import android.content.Context
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.transcript.TranscribePlan.Have
import app.podcastplayer.core.transcript.TranscribePlan.Need
import app.podcastplayer.core.transcript.TranscribePlan.Tier
import app.podcastplayer.core.transcript.WhisperModels
import app.podcastplayer.data.AppSettings

/**
 * "Is it working?": the episodes you'll hear next and where each one stands, for the
 * Settings > Transcripts & ads status card.
 */
object TranscribeStatus {
    enum class RowState { READY, PUBLISHER, WORKING, WAITING, NOT_DOWNLOADED, FAILED, DELETED }

    data class Row(
        val episodeId: Long,
        val title: String,
        val podcastTitle: String,
        val tier: Tier,
        val state: RowState,
        val detail: String,
    )

    data class Ahead(
        /** e.g. "Up Next: 5 of 7 ready · Your usual shows: 9 of 14". */
        val summary: String,
        /** Why nothing is happening, if something is in the way. */
        val blocker: String?,
        /** True when the blocker is that on-phone transcription is switched off. */
        val off: Boolean,
        val speed: TranscribeSpeed.Info?,
        /**
         * Android stopped the last run from showing its notification, which happens when the app is
         * in the background and battery use is optimised: the work is then cut off after ~10 minutes
         * and squeezed onto fewer cores. Setting battery use to Unrestricted fixes it.
         */
        val limitedInBackground: Boolean,
        /** Name of a faster model worth suggesting, when this one can't keep up. */
        val fasterModel: String?,
        val rows: List<Row>,
    )

    private const val MAX_ROWS = 15

    suspend fun load(context: Context, settings: AppSettings, usual: Set<Long>?): Ahead {
        val repo = (context.applicationContext as PodcastApp).repository
        val entries = TranscribeQueue.build(context, settings, usual).filter { it.tier != Tier.OTHER }
        val podcasts = repo.db.podcasts().all().associateBy { it.id }
        val live = Transcription.live.value
        val partial = PartialTranscripts.progressMs(context)
        val model = WhisperModels.byId(settings.whisperModel)
        val modelReady = WhisperModelStore.isInstalled(context, model)
        val onPhone = settings.onDeviceTranscription && modelReady

        val rows = entries.take(MAX_ROWS).map { en ->
            val e = en.episode
            val ads = if (settings.detectAds) repo.db.ads().forEpisode(e.id) else emptyList()
            val adText = when {
                !settings.detectAds -> null
                en.have == Have.ON_DEVICE -> if (ads.isEmpty()) "no ads found" else plural(ads.size, "ad break") + " found"
                ads.isNotEmpty() -> plural(ads.size, "ad chapter") + " marked by the publisher"
                else -> null
            }
            val durationMs = (e.durationSec ?: 0) * 1000L
            val partPct = partial[e.id]?.takeIf { durationMs > 0 }?.let { (it * 100 / durationMs).toInt().coerceIn(1, 99) }
            val (state, detail) = when {
                live?.episodeId == e.id ->
                    RowState.WORKING to (if (live.redoingForAds) "Transcribing on the phone to find ads" else "Transcribing") +
                        " · ${(live.progress * 100).toInt()}%"
                en.have == Have.ON_DEVICE -> RowState.READY to listOfNotNull("Transcript ready", adText).joinToString(" · ")
                en.have == Have.DELETED -> RowState.DELETED to "You deleted the transcript"
                !en.downloaded && en.have != Have.FEED -> RowState.NOT_DOWNLOADED to "Not downloaded yet, so it can't be transcribed"
                en.have == Have.FEED && en.need == Need.UPGRADE -> RowState.PUBLISHER to listOfNotNull(
                    "Publisher transcript",
                    when {
                        !onPhone -> "ads need on-phone transcription"
                        !en.downloaded -> "download it to look for ads"
                        partPct != null -> "checking for ads, $partPct% done"
                        else -> "will be checked for ads"
                    },
                ).joinToString(" · ")
                en.have == Have.FEED -> RowState.PUBLISHER to listOfNotNull("Publisher transcript", adText).joinToString(" · ")
                en.have == Have.ON_DEVICE_FAILED -> RowState.FAILED to "Failed: ${en.transcript?.error ?: "unknown error"}"
                en.need == Need.FEED_FIRST -> RowState.WAITING to "Publisher transcript on its way"
                else -> RowState.WAITING to when {
                    !onPhone -> "No transcript (on-phone transcription is off)"
                    partPct != null -> "Waiting · $partPct% done"
                    else -> "Waiting"
                }
            }
            Row(e.id, e.title, podcasts[e.podcastId]?.title.orEmpty(), en.tier, state, detail)
        }

        fun ready(t: Tier): Pair<Int, Int> {
            // One you deleted isn't waited for.
            val list = entries.filter { it.tier == t && it.have != Have.DELETED }
            // "Ready" means: readable now, and checked for ads where that was wanted.
            return list.count { it.have == Have.ON_DEVICE || (it.have == Have.FEED && it.need == Need.NONE) } to list.size
        }
        val (upReady, upTotal) = ready(Tier.UP_NEXT)
        val (usualReady, usualTotal) = ready(Tier.USUAL)
        val summary = listOfNotNull(
            "Up Next: $upReady of $upTotal ready".takeIf { upTotal > 0 },
            "Your usual shows: $usualReady of $usualTotal".takeIf { usualTotal > 0 },
        ).joinToString(" · ").ifEmpty { "Nothing downloaded to transcribe" }

        val waiting = entries.any { it.workable && it.need != Need.FEED_FIRST }
        val blocker = when {
            !settings.onDeviceTranscription ->
                "Transcribing on the phone is off. Only publisher transcripts are used, and ads can only be found in chapters the publisher labels."
            !modelReady -> "Download the ${model.label.substringBefore(" (")} model below to start."
            live != null -> null
            !waiting -> null
            settings.transcribeOnlyWhileCharging && !Transcription.isCharging(context) -> "Waiting for the charger."
            else -> "Waiting for Android to start the job (battery not low, storage free)."
        }
        val speed = TranscribeSpeed.info(context)
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val limited = settings.onDeviceTranscription && !unrestricted && TranscribeSpeed.lastRunForeground(context) == false
        val faster = WhisperModels.all.firstOrNull { it.id == "tiny.en" }
            ?.takeIf { speed != null && speed.timesRealTime < 4f && settings.whisperModel != it.id && model.englishOnly }
            ?.label
        return Ahead(summary, blocker, !settings.onDeviceTranscription, speed, limited, faster, rows)
    }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
}
