package app.podcastplayer.core.playback

/** Folds an event log into listening sessions. Events must be for one episode or mixed; order by time. */
object SessionBuilder {
    private val stops = setOf(
        PlaybackEventType.PAUSE, PlaybackEventType.COMPLETED, PlaybackEventType.SLEEP_TIMER_STOP,
    )

    /** Playback jumped or changed speed: the session is split so each part is continuous at one speed. */
    private val jumps = setOf(
        PlaybackEventType.SPEED_CHANGE, PlaybackEventType.SEEK, PlaybackEventType.SKIP_FORWARD, PlaybackEventType.SKIP_BACK,
        PlaybackEventType.SKIP_AD, PlaybackEventType.AD_AUTO_SKIPPED, PlaybackEventType.AD_SKIP_UNDONE, PlaybackEventType.SKIP_INTRO,
    )

    /**
     * Events that come from the player itself. The rest (queued, starred, clipped, marked played,
     * expired...) can be about any episode, by hand or by a rule, while another one keeps playing.
     */
    private val fromPlayer = stops + jumps + setOf(PlaybackEventType.SKIP_OUTRO, PlaybackEventType.OUTPUT_CHANGED)

    fun build(events: List<PlaybackEvent>): List<ListeningSession> {
        val out = mutableListOf<ListeningSession>()
        var open: PlaybackEvent? = null
        for (e in events.sortedBy { it.atMillis }) {
            val start = open
            when {
                e.type == PlaybackEventType.PLAY -> {
                    if (start != null) {
                        out += close(start, e, if (e.episodeId == start.episodeId) e.positionMs else estimate(start, e))
                    }
                    open = e
                }
                start != null && e.episodeId != start.episodeId -> if (e.type in fromPlayer) {
                    // The player moved on without a stop event.
                    out += close(start, e, estimate(start, e))
                    open = null
                }
                start != null && e.type in stops -> {
                    out += close(start, e, e.positionMs)
                    open = null
                }
                start != null && e.type == PlaybackEventType.OUTPUT_CHANGED -> {
                    // Same listening, now through another device: split so each part has one output.
                    out += close(start, e, e.positionMs)
                    open = start.copy(
                        type = PlaybackEventType.PLAY,
                        atMillis = e.atMillis,
                        positionMs = e.positionMs,
                        output = e.output,
                        device = e.device,
                    )
                }
                start != null && e.type in jumps -> {
                    out += close(start, e, e.positionMs)
                    open = start.copy(
                        type = PlaybackEventType.PLAY,
                        atMillis = e.atMillis,
                        positionMs = e.toPositionMs ?: e.positionMs,
                        speed = e.speed,
                    )
                }
            }
        }
        return out.filter { it.wallClockMs > 0 }
    }

    /**
     * Where playback probably got to when the log moved on to another episode without a stop
     * event. Capped, so a log that ends abruptly (the app was killed) doesn't count days of listening.
     */
    private fun estimate(start: PlaybackEvent, next: PlaybackEvent): Long =
        start.positionMs + (minOf(next.atMillis - start.atMillis, MAX_ESTIMATE_MS) * start.speed).toLong()

    /** The longest stretch counted when the end of a session has to be guessed. */
    const val MAX_ESTIMATE_MS = 3 * 60 * 60 * 1000L

    private fun close(start: PlaybackEvent, end: PlaybackEvent, endPos: Long) = ListeningSession(
        episodeId = start.episodeId,
        startedAtMillis = start.atMillis,
        endedAtMillis = end.atMillis,
        startPositionMs = start.positionMs,
        endPositionMs = endPos,
        speed = start.speed,
        output = start.output,
        device = start.device,
    )
}
