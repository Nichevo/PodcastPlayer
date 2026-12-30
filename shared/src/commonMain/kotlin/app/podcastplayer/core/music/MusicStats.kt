package app.podcastplayer.core.music

import app.podcastplayer.core.stats.MonthTotal
import app.podcastplayer.core.stats.Period
import app.podcastplayer.core.stats.Periods
import kotlinx.serialization.Serializable

/** How long and how often one song was played on one day. [day] is days since 1970-01-01, local. */
@Serializable
data class MusicDay(val day: Long, val id: String, val ms: Long = 0, val plays: Int = 0, /** Of [ms], what was between podcasts. */ val betweenMs: Long = 0)

object MusicDays {
    fun add(days: List<MusicDay>, day: Long, id: String, ms: Long, plays: Int, between: Boolean): List<MusicDay> {
        if (ms <= 0 && plays <= 0) return days
        val i = days.indexOfLast { it.day == day && it.id == id }
        val was = if (i < 0) MusicDay(day, id) else days[i]
        val now = was.copy(ms = was.ms + ms, plays = was.plays + plays, betweenMs = was.betweenMs + if (between) ms else 0)
        return if (i < 0) days + now else days.toMutableList().also { it[i] = now }
    }
}

/** What was played most: a song, or everything of an artist, album or genre. */
data class MusicTop(val name: String, val about: String, val ms: Long, val plays: Int, /** The song's or album's id. */ val id: String? = null)

data class MusicReport(
    val fromDay: Long,
    val toDay: Long,
    /** Every day of the period with how long was listened, also the ones with nothing. */
    val days: List<Pair<Long, Long>>,
    val ms: Long,
    val betweenMs: Long,
    val plays: Int,
    /** How many different songs. */
    val different: Int,
    val songs: List<MusicTop>,
    val artists: List<MusicTop>,
    val albums: List<MusicTop>,
    val genres: List<MusicTop>,
) {
    val daysListened: Int get() = days.count { it.second > 0 }
}

/** The music stats: never mixed with the podcasts or the audiobooks. */
object MusicStats {
    fun report(days: List<MusicDay>, songs: Map<String, Song>, period: Period): MusicReport {
        val from = period.fromDay ?: days.minOfOrNull { it.day } ?: period.toDay
        val inside = days.filter { it.day in from..period.toDay }
        val byDay = inside.groupBy { it.day }.mapValues { (_, d) -> d.sumOf { it.ms } }
        fun top(key: (Song) -> List<String>, make: (Song, String) -> MusicTop): List<MusicTop> =
            inside.mapNotNull { d -> songs[d.id]?.let { it to d } }.flatMap { (s, d) -> key(s).filter { it.isNotBlank() }.map { Triple(it.lowercase(), s to it, d) } }
                .groupBy { it.first }.values.map { list -> list.first().second.let { (s, name) -> make(s, name) }.copy(ms = list.sumOf { it.third.ms }, plays = list.sumOf { it.third.plays }) }
                .sortedWith(ORDER)
        val each = inside.groupBy { it.id }.map { (id, d) ->
            val s = songs[id]
            MusicTop(s?.title ?: "A song that's no longer here", s?.artist.orEmpty(), d.sumOf { it.ms }, d.sumOf { it.plays }, id)
        }.sortedWith(ORDER)
        return MusicReport(
            from, period.toDay, (from..period.toDay).map { it to (byDay[it] ?: 0L) }, inside.sumOf { it.ms }, inside.sumOf { it.betweenMs }, inside.sumOf { it.plays }, each.size, each,
            artists = top({ listOf(it.under) }) { _, name -> MusicTop(name, "", 0, 0) },
            albums = top({ if (it.album.isBlank()) emptyList() else listOf(it.albumId) }) { s, id -> MusicTop(s.album, s.under, 0, 0, id) },
            genres = top({ it.genres }) { _, name -> MusicTop(name, "", 0, 0) },
        )
    }

    private val ORDER = compareByDescending<MusicTop> { it.ms }.thenByDescending { it.plays }.thenBy { it.name }

    /** Listening in the [count] months up to the one with [toDay]. */
    fun months(days: List<MusicDay>, toDay: Long, count: Int): List<MonthTotal> {
        val byMonth = days.groupBy { Periods.monthIndex(it.day) }
        val end = Periods.monthIndex(toDay)
        return (end - count + 1..end).map { i -> byMonth[i].orEmpty().sumOf { it.ms }.let { MonthTotal(i.floorDiv(12), i.mod(12) + 1, it, it) } }
    }
}
