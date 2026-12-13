package app.podcastplayer.core.util

/**
 * Lenient RFC 822 / RFC 2822 date parser for RSS pubDate values, e.g.
 * "Tue, 10 Jun 2025 04:00:00 +0000", "10 Jun 2025 04:00 GMT", "Tue, 10 Jun 25 04:00:00 EST".
 * Also accepts ISO 8601 ("2025-06-10T04:00:00Z") which some feeds use.
 */
object Rfc822Date {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val zones = mapOf(
        "UT" to 0, "UTC" to 0, "GMT" to 0, "Z" to 0,
        "EST" to -300, "EDT" to -240, "CST" to -360, "CDT" to -300,
        "MST" to -420, "MDT" to -360, "PST" to -480, "PDT" to -420,
        "BST" to 60, "CET" to 60, "CEST" to 120, "AEST" to 600, "AEDT" to 660,
    )

    fun parseMillis(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.length >= 10 && s[4] == '-' && s[7] == '-') return parseIso(s)

        val tokens = s.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        if (tokens.isNotEmpty() && tokens[0].firstOrNull()?.isLetter() == true &&
            months.none { tokens[0].lowercase().startsWith(it) }
        ) tokens.removeAt(0) // weekday
        if (tokens.size < 3) return null

        // Accept both "10 Jun 2025" and "Jun 10 2025".
        val (dayTok, monTok) = if (tokens[0].first().isDigit()) tokens[0] to tokens[1] else tokens[1] to tokens[0]
        val day = dayTok.toIntOrNull() ?: return null
        val month = months.indexOfFirst { monTok.lowercase().startsWith(it) }.takeIf { it >= 0 }?.plus(1) ?: return null
        var year = tokens[2].toIntOrNull() ?: return null
        if (year < 100) year += if (year < 70) 2000 else 1900

        var hour = 0; var minute = 0; var second = 0
        var offsetMinutes = 0
        if (tokens.size >= 4) {
            val t = tokens[3].split(':')
            hour = t.getOrNull(0)?.toIntOrNull() ?: 0
            minute = t.getOrNull(1)?.toIntOrNull() ?: 0
            second = t.getOrNull(2)?.substringBefore('.')?.toIntOrNull() ?: 0
        }
        if (tokens.size >= 5) offsetMinutes = parseZone(tokens[4]) ?: 0

        return toEpochMillis(year, month, day, hour, minute, second, offsetMinutes)
    }

    private fun parseZone(z: String): Int? {
        if (z.length == 5 && (z[0] == '+' || z[0] == '-')) {
            val h = z.substring(1, 3).toIntOrNull() ?: return null
            val m = z.substring(3, 5).toIntOrNull() ?: return null
            val v = h * 60 + m
            return if (z[0] == '-') -v else v
        }
        if (z.length == 6 && z[3] == ':') return parseZone(z.removeRange(3, 4))
        return zones[z.uppercase()]
    }

    private fun parseIso(s: String): Long? {
        val year = s.substring(0, 4).toIntOrNull() ?: return null
        val month = s.substring(5, 7).toIntOrNull() ?: return null
        val day = s.substring(8, 10).toIntOrNull() ?: return null
        var hour = 0; var minute = 0; var second = 0; var offset = 0
        if (s.length >= 16 && (s[10] == 'T' || s[10] == ' ')) {
            hour = s.substring(11, 13).toIntOrNull() ?: 0
            minute = s.substring(14, 16).toIntOrNull() ?: 0
            if (s.length >= 19 && s[16] == ':') second = s.substring(17, 19).toIntOrNull() ?: 0
            val tail = s.substring(16).dropWhile { it != 'Z' && it != '+' && it != '-' }
            offset = when {
                tail.startsWith("Z") || tail.isEmpty() -> 0
                else -> parseZone(tail) ?: 0
            }
        }
        return toEpochMillis(year, month, day, hour, minute, second, offset)
    }

    /** Days-from-civil (Howard Hinnant), proleptic Gregorian. */
    fun toEpochMillis(y0: Int, m: Int, d: Int, hh: Int, mm: Int, ss: Int, offsetMinutes: Int): Long? {
        if (m !in 1..12 || d !in 1..31 || hh !in 0..23 || mm !in 0..59 || ss !in 0..60) return null
        val y = if (m <= 2) y0 - 1 else y0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era.toLong() * 146097 + doe - 719468
        val seconds = days * 86400 + hh * 3600 + mm * 60 + ss - offsetMinutes * 60L
        return seconds * 1000
    }
}
