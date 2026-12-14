package app.podcastplayer.core.stats

import app.podcastplayer.core.playback.AudioOutput
import app.podcastplayer.core.util.CivilDate
import app.podcastplayer.core.util.LocalDates

/** A year in listening: the headline numbers and favourites, for a recap screen or page. */
data class YearRecap(
    val year: Int,
    val report: StatsReport,
    /** Time spent per month, January first. */
    val months: List<Long>,
    val topPodcasts: List<PodcastStats>,
    val topEpisodes: List<EpisodeInRange>,
    val busiestDay: DayTotal?,
    val longestStreakInYear: Int,
    val favouriteHour: Int?,
    val favouriteWeekday: Int?,
    val favouriteSpeed: Float?,
    val mainOutput: AudioOutput?,
    val podcastsHeard: Int,
) {
    val totals: Totals get() = report.totals
    val busiestMonth: Int? get() = months.withIndex().filter { it.value > 0 }.maxByOrNull { it.value }?.index?.plus(1)
}

object Recaps {
    fun of(stats: ListeningStats, year: Int): YearRecap {
        val r = stats.year(year)
        val months = MutableList(12) { 0L }
        r.days.forEach { months[LocalDates.civil(it.epochDay).month - 1] += it.listenedMs }
        var longest = 0
        var run = 0
        r.days.forEach { d -> run = if (d.listenedMs >= ListeningStats.MIN_DAY_MS) run + 1 else 0; longest = maxOf(longest, run) }
        return YearRecap(
            year = year,
            report = r,
            months = months,
            topPodcasts = r.podcasts.filter { it.listenedMs > 0 }.take(10),
            topEpisodes = r.episodes.take(10),
            busiestDay = r.days.maxByOrNull { it.listenedMs }?.takeIf { it.listenedMs > 0 },
            longestStreakInYear = longest,
            favouriteHour = r.byHour.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.index,
            favouriteWeekday = r.byWeekday.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.index?.plus(1),
            favouriteSpeed = r.bySpeed.maxByOrNull { it.value }?.key,
            mainOutput = r.byOutput.filterKeys { it != AudioOutput.UNKNOWN }.maxByOrNull { it.value }?.key,
            podcastsHeard = r.podcasts.count { it.listenedMs > 0 },
        )
    }

    /** A readable page for the yearly recap. */
    fun markdown(recap: YearRecap): String = buildString {
        val t = recap.totals
        appendLine("# ${recap.year} in podcasts")
        appendLine()
        appendLine("- **${StatsText.hours(t.listenedMs)}** listened, covering ${StatsText.hours(t.audioMs)} of audio")
        appendLine("- **${StatsText.hours(t.savedBySpeedMs)}** saved by speed (average ${StatsText.speed(t.averageSpeed)})")
        if (t.adsSkipped > 0) appendLine("- **${t.adsSkipped}** ad breaks skipped (${StatsText.duration(t.adsSkippedMs)})")
        appendLine("- **${t.episodesFinished}** episodes finished from ${recap.podcastsHeard} podcasts")
        appendLine("- ${t.episodesAbandoned} started and dropped, ${t.episodesDismissed} passed over without starting")
        appendLine("- ${t.daysListened} days with listening; longest streak ${recap.longestStreakInYear} days")
        if (t.clipsSaved > 0) appendLine("- ${t.clipsSaved} clips saved")
        recap.busiestDay?.let { appendLine("- Busiest day: ${LocalDates.long(LocalDates.civil(it.epochDay))} (${StatsText.duration(it.listenedMs)})") }
        recap.busiestMonth?.let { appendLine("- Busiest month: ${LocalDates.monthNames[it - 1]}") }
        recap.favouriteWeekday?.let { appendLine("- Favourite day: ${LocalDates.dayNames[it - 1]}") }
        recap.favouriteHour?.let { appendLine("- Favourite time: ${StatsText.hourRange(it)}") }
        recap.favouriteSpeed?.let { appendLine("- Usual speed: ${StatsText.speed(it)}") }
        recap.mainOutput?.let { appendLine("- Mostly through: ${StatsText.output(it)}") }
        appendLine()
        if (recap.topPodcasts.isNotEmpty()) {
            appendLine("## Top podcasts")
            appendLine()
            appendLine("| # | Podcast | Time | Finished |")
            appendLine("| --- | --- | --- | --- |")
            recap.topPodcasts.forEachIndexed { i, p ->
                appendLine("| ${i + 1} | ${StatsText.cell(p.title)} | ${StatsText.duration(p.listenedMs)} | ${p.finished} |")
            }
            appendLine()
        }
        if (recap.topEpisodes.isNotEmpty()) {
            appendLine("## Most listened episodes")
            appendLine()
            recap.topEpisodes.forEachIndexed { i, e ->
                appendLine("${i + 1}. ${e.history.title} (${e.history.podcastTitle}), ${StatsText.duration(e.listenedMs)}")
            }
            appendLine()
        }
        if (recap.report.standouts.isNotEmpty()) {
            appendLine("## Episodes that stood out")
            appendLine()
            recap.report.standouts.forEach { h ->
                val why = buildList {
                    if (h.info?.favourite == true) add("favourite")
                    if (h.clips > 0) add("${h.clips} clips")
                    if (h.skipBacks > 0) add("rewound ${h.skipBacks}×")
                }.joinToString(", ")
                appendLine("- ${h.title} (${h.podcastTitle})" + if (why.isNotEmpty()) ": $why" else "")
            }
            appendLine()
        }
        appendLine("## By month")
        appendLine()
        appendLine("| Month | Time |")
        appendLine("| --- | --- |")
        recap.months.forEachIndexed { i, ms -> appendLine("| ${LocalDates.monthNames[i]} | ${StatsText.duration(ms)} |") }
    }
}

/** Shared wording for numbers in stats, so the app and the export read the same. */
object StatsText {
    /** "12.5 h" */
    fun hours(ms: Long): String {
        val tenths = (ms / 360_000.0).let { kotlin.math.round(it).toLong() }
        return "${tenths / 10}.${tenths % 10} h"
    }

    /** "3h 05m", "42m", "under a minute" */
    fun duration(ms: Long): String {
        val totalMin = ms / 60_000
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 -> "${h}h ${m.toString().padStart(2, '0')}m"
            m > 0 -> "${m}m"
            ms > 0 -> "under a minute"
            else -> "0m"
        }
    }

    fun speed(s: Float): String {
        val hundredths = kotlin.math.round(s * 100).toInt()
        val whole = hundredths / 100
        val frac = hundredths % 100
        return when {
            frac == 0 -> "$whole×"
            frac % 10 == 0 -> "$whole.${frac / 10}×"
            else -> "$whole.${frac.toString().padStart(2, '0')}×"
        }
    }

    fun hourRange(hour: Int): String = "${hour.toString().padStart(2, '0')}:00–${((hour + 1) % 24).toString().padStart(2, '0')}:00"

    fun output(o: AudioOutput): String = when (o) {
        AudioOutput.PHONE_SPEAKER -> "Phone speaker"
        AudioOutput.WIRED -> "Wired headphones"
        AudioOutput.BLUETOOTH -> "Bluetooth"
        AudioOutput.CAR -> "Car"
        AudioOutput.WATCH -> "Watch"
        AudioOutput.CAST -> "Cast"
        AudioOutput.UNKNOWN -> "Unknown"
    }

    /** "Car (via Bluetooth)" style label for one device, or the output type when the name wasn't recorded. */
    fun device(d: DeviceStats): String = when {
        d.device.isNullOrBlank() -> when (d.output) {
            AudioOutput.BLUETOOTH, AudioOutput.CAR -> output(d.output) + " (device not recorded)"
            else -> output(d.output)
        }
        d.output == AudioOutput.CAR -> "${d.device} (car)"
        else -> d.device
    }

    fun date(epochDay: Long): String = LocalDates.long(LocalDates.civil(epochDay))

    /** Text safe inside a markdown table cell. */
    fun cell(s: String): String = s.replace("|", "\\|").replace("\n", " ")

    fun civil(epochDay: Long): CivilDate = LocalDates.civil(epochDay)
}
