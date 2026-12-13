package app.podcastplayer.core.util

/** The phone's time zone, as an offset from UTC at a given moment (so daylight saving is handled). */
fun interface ZoneOffsets {
    fun offsetMs(utcMillis: Long): Long

    companion object {
        val UTC = ZoneOffsets { 0L }
        fun fixed(offsetMs: Long) = ZoneOffsets { offsetMs }
    }
}

/** A calendar date with no time zone. */
data class CivilDate(val year: Int, val month: Int, val day: Int) : Comparable<CivilDate> {
    override fun compareTo(other: CivilDate): Int = compareValuesBy(this, other, { it.year }, { it.month }, { it.day })

    /** "2026-03-07" */
    override fun toString(): String = "$year-${month.pad2()}-${day.pad2()}"
}

/** A moment in local time: the local day (days since 1970-01-01) and the minute of that day. */
data class LocalStamp(val epochDay: Long, val minuteOfDay: Int) {
    val hour: Int get() = minuteOfDay / 60
    val date: CivilDate get() = LocalDates.civil(epochDay)

    /** ISO day of week: 1 = Monday … 7 = Sunday. */
    val dayOfWeek: Int get() = LocalDates.dayOfWeek(epochDay)

    /** "2026-03-07 08:15" */
    override fun toString(): String = "$date ${hour.pad2()}:${(minuteOfDay % 60).pad2()}"
}

object LocalDates {
    const val DAY_MS = 86_400_000L

    fun stamp(utcMillis: Long, zone: ZoneOffsets): LocalStamp {
        val local = utcMillis + zone.offsetMs(utcMillis)
        val day = local.floorDiv(DAY_MS)
        val minute = (local - day * DAY_MS) / 60_000
        return LocalStamp(day, minute.toInt())
    }

    fun epochDay(utcMillis: Long, zone: ZoneOffsets): Long = stamp(utcMillis, zone).epochDay

    fun dayOfWeek(epochDay: Long): Int = (epochDay + 3).mod(7) + 1

    /** Days since 1970-01-01 to a calendar date (proleptic Gregorian). */
    fun civil(epochDay: Long): CivilDate {
        val z = epochDay + 719_468
        val era = (if (z >= 0) z else z - 146_096) / 146_097
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
        return CivilDate(y, m, d)
    }

    /** A calendar date to days since 1970-01-01. */
    fun epochDay(date: CivilDate): Long {
        val y = date.year.toLong() - if (date.month <= 2) 1 else 0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (date.month + 9) % 12
        val doy = (153 * mp + 2) / 5 + date.day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /** UTC millis of local midnight at the start of [epochDay]. Good to the hour around DST changes. */
    fun startOfDayMillis(epochDay: Long, zone: ZoneOffsets): Long {
        val guess = epochDay * DAY_MS
        return guess - zone.offsetMs(guess - zone.offsetMs(guess))
    }

    /** Monday of the week that contains [epochDay]. */
    fun weekStart(epochDay: Long): Long = epochDay - (dayOfWeek(epochDay) - 1)

    val monthNames = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    val dayNames = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /** "7 March 2026" */
    fun long(date: CivilDate): String = "${date.day} ${monthNames[date.month - 1]} ${date.year}"
}

internal fun Int.pad2() = toString().padStart(2, '0')
