package app.podcastplayer.core.stats

import app.podcastplayer.core.playback.PlaybackEvent
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.core.util.ZoneOffsets

/**
 * Spreadsheet-friendly exports of the listening history. Times are local ("2026-03-07 08:15"),
 * durations are minutes with one decimal, so the files open cleanly in any spreadsheet.
 */
object StatsCsv {
    fun sessions(stats: ListeningStats): String = table(
        listOf("date", "start", "podcast", "episode", "from", "to", "minutes listened", "minutes of audio", "speed", "output", "device", "episode guid", "feed url"),
        stats.listens.map { l ->
            val h = stats.histories[l.episodeId]
            listOf(
                l.start.date.toString(), l.start.toString().substringAfter(' '),
                h?.podcastTitle.orEmpty(), h?.title.orEmpty(),
                clock(l.fromMs), clock(l.toMs),
                minutes(l.listenedMs), minutes(l.audioMs),
                l.speed.toString(), l.output.name.lowercase(), l.device.orEmpty(),
                h?.info?.guid.orEmpty(), h?.info?.feedUrl.orEmpty(),
            )
        },
    )

    fun episodes(stats: ListeningStats, zone: ZoneOffsets): String = table(
        listOf(
            "podcast", "episode", "published", "outcome", "minutes listened", "minutes of audio", "furthest", "length",
            "first listened", "last listened", "finished", "favourite", "clips", "rewinds", "ads skipped", "episode guid", "feed url",
        ),
        stats.histories.values.sortedWith(compareBy({ it.podcastTitle.lowercase() }, { -(it.info?.publishedAt ?: 0) })).map { h ->
            listOf(
                h.podcastTitle, h.title,
                h.info?.publishedAt?.takeIf { it > 0 }?.let { LocalDates.stamp(it, zone).date.toString() }.orEmpty(),
                h.outcome.name.lowercase().replace('_', ' '),
                minutes(h.listenedMs), minutes(h.audioMs), clock(h.furthestMs),
                h.info?.durationMs?.let { clock(it) }.orEmpty(),
                h.firstListenedAt?.let { LocalDates.stamp(it, zone).toString() }.orEmpty(),
                h.lastListenedAt?.let { LocalDates.stamp(it, zone).toString() }.orEmpty(),
                h.finishedAt?.let { LocalDates.stamp(it, zone).toString() }.orEmpty(),
                if (h.info?.favourite == true) "yes" else "",
                h.clips.toString(), h.skipBacks.toString(), h.adsSkipped.toString(),
                h.info?.guid.orEmpty(), h.info?.feedUrl.orEmpty(),
            )
        },
    )

    fun days(report: StatsReport): String = table(
        listOf("date", "weekday", "minutes listened", "minutes of audio"),
        report.days.map { d ->
            listOf(LocalDates.civil(d.epochDay).toString(), LocalDates.dayNames[LocalDates.dayOfWeek(d.epochDay) - 1], minutes(d.listenedMs), minutes(d.audioMs))
        },
    )

    fun podcasts(report: StatsReport): String = table(
        listOf("podcast", "minutes listened", "minutes of audio", "average speed", "episodes heard", "finished", "dropped", "passed over", "ads skipped"),
        report.podcasts.map { p ->
            listOf(
                p.title, minutes(p.listenedMs), minutes(p.audioMs), fmt2(p.averageSpeed),
                p.episodesHeard.toString(), p.finished.toString(), p.abandoned.toString(), p.dismissed.toString(), p.adsSkipped.toString(),
            )
        },
    )

    /** The raw event log, with episode guid and feed url so it stays meaningful outside the app. */
    fun events(events: List<PlaybackEvent>, infos: Map<Long, EpisodeInfo>, zone: ZoneOffsets): String = table(
        listOf("time", "utc millis", "event", "position", "to position", "speed", "output", "device", "podcast", "episode", "episode guid", "feed url"),
        events.sortedBy { it.atMillis }.map { e ->
            val i = infos[e.episodeId]
            listOf(
                LocalDates.stamp(e.atMillis, zone).toString(), e.atMillis.toString(), e.type.name.lowercase(),
                clock(e.positionMs), e.toPositionMs?.let { clock(it) }.orEmpty(), e.speed.toString(), e.output.name.lowercase(), e.device.orEmpty(),
                i?.podcastTitle.orEmpty(), i?.title.orEmpty(), i?.guid.orEmpty(), i?.feedUrl.orEmpty(),
            )
        },
    )

    fun table(header: List<String>, rows: List<List<String>>): String = buildString {
        appendLine(header.joinToString(",") { quote(it) })
        rows.forEach { r -> appendLine(r.joinToString(",") { quote(it) }) }
    }

    fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun minutes(ms: Long): String {
        val tenths = (ms + 3_000) / 6_000
        return "${tenths / 10}.${tenths % 10}"
    }

    private fun fmt2(f: Float): String {
        val h = kotlin.math.round(f * 100).toInt()
        return "${h / 100}.${(h % 100).toString().padStart(2, '0')}"
    }

    /** "1:02:03" */
    fun clock(ms: Long): String = app.podcastplayer.core.util.Durations.clock(ms / 1000)
}
