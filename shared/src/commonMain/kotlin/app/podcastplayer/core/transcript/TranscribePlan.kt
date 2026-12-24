package app.podcastplayer.core.transcript

import kotlinx.serialization.Serializable

/** Transcription done so far on one episode, kept so an interruption can resume from [doneMs]. */
@Serializable
data class PartialTranscript(
    val model: String,
    val doneMs: Long,
    val segments: List<TranscriptSegment>,
    val computeMs: Long = 0,
    /** Size of the file it was made from, so a new download (which may have other ads) starts over; 0 = not recorded. */
    val audioBytes: Long = 0,
) {
    fun fits(model: String, fileBytes: Long): Boolean = this.model == model && (audioBytes == 0L || audioBytes == fileBytes)
}

/**
 * Decides which episodes get transcribed on the phone, and in what order, so the shows
 * you actually listen to have transcripts (and found ads) before you reach them.
 *
 * Order: Up Next as queued, then unplayed episodes of your usual shows (newest first).
 * Shows you rarely play are left alone unless [order] is asked to include them: there's
 * no point spending the phone's time on episodes you're unlikely to hear.
 */
object TranscribePlan {
    enum class Tier { UP_NEXT, USUAL, OTHER }

    /** What an episode has right now. */
    enum class Have {
        NOTHING, QUEUED, WORKING, FEED, ON_DEVICE, FEED_FAILED, ON_DEVICE_FAILED,
        /** The listener deleted it: only made again when they ask for it. */
        DELETED,
    }

    enum class Need {
        NONE,
        /** Get the publisher's transcript first (instant); it may still be redone on the phone later. */
        FEED_FIRST,
        /** No usable transcript: transcribe on the phone. */
        TRANSCRIBE,
        /**
         * Has the publisher's transcript, but finding ads needs times that match the downloaded
         * file (ads are inserted per download), so redo it on the phone.
         */
        UPGRADE,
    }

    data class Candidate(val episodeId: Long, val podcastId: Long, val publishedAt: Long, val played: Boolean)
    data class Item(val episodeId: Long, val tier: Tier)

    /**
     * [usualShows] null means not known yet: only Up Next is planned. From each usual show only its
     * [perShow] newest unplayed episodes released since [sinceMs] are taken: that's what you're
     * likely to play next, not the whole back catalogue.
     */
    fun order(
        upNext: List<Long>,
        downloaded: List<Candidate>,
        usualShows: Set<Long>?,
        includeOthers: Boolean = false,
        perShow: Int = 2,
        sinceMs: Long = Long.MIN_VALUE,
    ): List<Item> {
        val seen = HashSet<Long>()
        val out = ArrayList<Item>()
        upNext.forEach { if (seen.add(it)) out += Item(it, Tier.UP_NEXT) }
        val rest = downloaded.filter { !it.played && it.episodeId !in seen }.sortedByDescending { it.publishedAt }
        val (usual, other) = rest.partition { usualShows != null && it.podcastId in usualShows }
        val likely = usual.filter { it.publishedAt >= sinceMs }.groupBy { it.podcastId }
            .flatMap { (_, eps) -> eps.take(perShow) }
            .sortedByDescending { it.publishedAt }
        likely.forEach { if (seen.add(it.episodeId)) out += Item(it.episodeId, Tier.USUAL) }
        if (includeOthers) other.forEach { if (seen.add(it.episodeId)) out += Item(it.episodeId, Tier.OTHER) }
        return out
    }

    /**
     * @param findAds ad marking is on.
     * @param autoSkip the podcast skips ads by itself: always worth exact times.
     */
    fun need(
        have: Have,
        tier: Tier,
        feedAvailable: Boolean,
        fetchFeed: Boolean,
        findAds: Boolean,
        autoSkip: Boolean,
    ): Need = when (have) {
        Have.NOTHING -> if (fetchFeed && feedAvailable) Need.FEED_FIRST else Need.TRANSCRIBE
        Have.QUEUED, Have.FEED_FAILED -> Need.TRANSCRIBE
        // Ads are only looked for ahead of time in shows you'd actually hear; others keep the publisher's text.
        Have.FEED -> if (autoSkip || (findAds && tier != Tier.OTHER)) Need.UPGRADE else Need.NONE
        Have.WORKING, Have.ON_DEVICE, Have.ON_DEVICE_FAILED, Have.DELETED -> Need.NONE
    }
}
