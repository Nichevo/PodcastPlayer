package app.podcastplayer.core.playback

/** Folds an event log into listening sessions. Events must be for one episode or mixed; order by time. */
object SessionBuilder {
    private val stops = setOf(
        PlaybackEventType.PAUSE, PlaybackEventType.COMPLETED, PlaybackEventType.SLEEP_TIMER_STOP,
    )

    fun build(events: List<PlaybackEvent>): List<ListeningSession> {
        val out = mutableListOf<ListeningSession>()
        var open: PlaybackEvent? = null
        for (e in events.sortedBy { it.atMillis }) {
            val start = open
            when {
                e.type == PlaybackEventType.PLAY -> {
                    if (start != null) out += close(start, e, e.positionMs)
                    open = e
                }
                start != null && e.episodeId != start.episodeId -> {
                    out += close(start, e, start.positionMs + ((e.atMillis - start.atMillis) * start.speed).toLong())
                    open = null
                }
                start != null && e.type in stops -> {
                    out += close(start, e, e.positionMs)
                    open = null
                }
                start != null && (e.type == PlaybackEventType.SPEED_CHANGE || e.type == PlaybackEventType.SEEK ||
                    e.type == PlaybackEventType.SKIP_FORWARD || e.type == PlaybackEventType.SKIP_BACK ||
                    e.type == PlaybackEventType.SKIP_AD) -> {
                    // Split the session so each part has one speed and a continuous position.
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

    private fun close(start: PlaybackEvent, end: PlaybackEvent, endPos: Long) = ListeningSession(
        episodeId = start.episodeId,
        startedAtMillis = start.atMillis,
        endedAtMillis = end.atMillis,
        startPositionMs = start.positionMs,
        endPositionMs = endPos,
        speed = start.speed,
        output = start.output,
    )
}
