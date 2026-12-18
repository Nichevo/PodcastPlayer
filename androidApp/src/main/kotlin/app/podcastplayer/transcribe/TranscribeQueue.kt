package app.podcastplayer.transcribe

import android.content.Context
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.discovery.ShowFacts
import app.podcastplayer.core.discovery.ShowInterests
import app.podcastplayer.core.discovery.Release
import app.podcastplayer.core.transcript.TranscribePlan
import app.podcastplayer.core.transcript.TranscribePlan.Have
import app.podcastplayer.core.transcript.TranscribePlan.Need
import app.podcastplayer.core.transcript.TranscribePlan.Tier
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.data.AppSettings
import app.podcastplayer.data.DownloadState
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The phone's transcription queue: what's next, why, and what each episode still needs. */
object TranscribeQueue {
    data class Entry(
        val episode: EpisodeEntity,
        val tier: Tier,
        val have: Have,
        val need: Need,
        val transcript: TranscriptEntity?,
        val downloaded: Boolean,
    ) {
        /** Something the worker can start on now. */
        val workable: Boolean get() = downloaded && need != Need.NONE
    }

    fun have(t: TranscriptEntity?): Have = when {
        t == null -> Have.NOTHING
        t.status == TranscriptStatus.QUEUED -> Have.QUEUED
        t.status == TranscriptStatus.WORKING -> Have.WORKING
        t.status == TranscriptStatus.DONE -> if (t.source == TranscriptSource.ON_DEVICE) Have.ON_DEVICE else Have.FEED
        t.source == TranscriptSource.FEED -> Have.FEED_FAILED
        else -> Have.ON_DEVICE_FAILED
    }

    /**
     * Shows you usually play (see ShowInterests), or null while that can't be worked out
     * (then every show counts as usual).
     */
    suspend fun usualShows(context: Context): Set<Long>? = runCatching {
        val repo = (context.applicationContext as PodcastApp).repository
        val now = System.currentTimeMillis()
        val shows = repo.db.podcasts().subscribed()
        val releases = repo.db.episodes().releasesSince(now - 365 * LocalDates.DAY_MS).map { Release(it.podcastId, it.publishedAt) }
        ShowInterests.compute(
            shows = shows.map { ShowFacts(it.id, it.title, it.subscribedAt) },
            releases = releases,
            histories = repo.stats.stats().histories.values,
            logStartedAt = repo.db.events().firstAt(),
            kept = emptyMap(),
            now = now,
        ).values.filter { it.usual }.map { it.podcastId }.toSet()
    }.getOrNull()

    suspend fun build(context: Context, settings: AppSettings, usual: Set<Long>?): List<Entry> {
        val repo = (context.applicationContext as PodcastApp).repository
        val db = repo.db
        val statuses = db.transcripts().all().associateBy { it.episodeId }
        val podcasts = db.podcasts().all().associateBy { it.id }
        val queue = db.queue().ids()
        val downloaded = db.episodes().downloaded().map { it.episode }
        val byId = (db.episodes().getAll(queue) + downloaded).associateBy { it.id }
        val plan = TranscribePlan.order(
            upNext = queue,
            downloaded = downloaded.map { TranscribePlan.Candidate(it.id, it.podcastId, it.publishedAt, it.played) },
            usualShows = usual,
        )
        return plan.mapNotNull { item ->
            val e = byId[item.episodeId] ?: return@mapNotNull null
            val t = statuses[e.id]
            val have = have(t)
            val need = TranscribePlan.need(
                have = have,
                tier = item.tier,
                feedAvailable = repo.transcripts.hasFeedTranscript(e),
                fetchFeed = settings.fetchFeedTranscripts,
                findAds = settings.detectAds,
                autoSkip = settings.skipAdsEverywhere || podcasts[e.podcastId]?.autoSkipAds == true,
            )
            val onDisk = e.downloadState == DownloadState.DONE && e.downloadPath?.let { File(it).exists() } == true
            Entry(e, item.tier, have, need, t, onDisk)
        }
    }
}

/**
 * Work done so far on an episode, saved after every chunk so unplugging the charger (or the
 * system stopping the job) doesn't throw away an hour of transcription.
 */
object PartialTranscripts {
    @Serializable
    data class Partial(val model: String, val doneMs: Long, val segments: List<TranscriptSegment>, val computeMs: Long = 0)

    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(context: Context) = File(context.filesDir, "transcribe-partial").apply { mkdirs() }
    private fun file(context: Context, id: Long) = File(dir(context), "$id.json")

    fun load(context: Context, id: Long, model: String): Partial? = runCatching {
        json.decodeFromString(Partial.serializer(), file(context, id).readText())
    }.getOrNull()?.takeIf { it.model == model }

    /** How far each episode got, in ms, for the status list. */
    fun progressMs(context: Context): Map<Long, Long> =
        dir(context).listFiles().orEmpty().mapNotNull { f ->
            val id = f.nameWithoutExtension.toLongOrNull() ?: return@mapNotNull null
            val done = runCatching { json.decodeFromString(Partial.serializer(), f.readText()).doneMs }.getOrNull() ?: return@mapNotNull null
            id to done
        }.toMap()

    fun save(context: Context, id: Long, partial: Partial) {
        val tmp = File(dir(context), "$id.json.tmp")
        tmp.writeText(json.encodeToString(Partial.serializer(), partial))
        tmp.renameTo(file(context, id))
    }

    fun delete(context: Context, id: Long) { file(context, id).delete() }
}

/** How fast this phone transcribes, measured on real episodes. */
object TranscribeSpeed {
    private const val PREFS = "transcribe_speed"

    fun record(context: Context, audioMs: Long, computeMs: Long) {
        if (audioMs <= 0 || computeMs <= 0) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Keep roughly the last few hours of audio so a model change shows up soon.
        val keep = 0.7
        p.edit()
            .putLong("audio", (p.getLong("audio", 0) * keep).toLong() + audioMs)
            .putLong("compute", (p.getLong("compute", 0) * keep).toLong() + computeMs)
            .putLong("total_audio", p.getLong("total_audio", 0) + audioMs)
            .apply()
    }

    /** Audio minutes per minute of work, or null before anything has been measured. */
    fun timesRealTime(context: Context): Float? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val a = p.getLong("audio", 0)
        val c = p.getLong("compute", 0)
        return if (a > 0 && c > 0) a.toFloat() / c else null
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
