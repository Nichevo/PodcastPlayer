package app.podcastplayer.core.util

object Durations {
    /**
     * Parses "3600", "61:05", "1:01:05", "01:01:05.250" or "3600.5" into seconds.
     * Returns null for anything unparseable.
     */
    fun parseToSeconds(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val parts = s.split(':')
        if (parts.size > 3) return null
        var total = 0.0
        for (part in parts) {
            val v = part.trim().toDoubleOrNull() ?: return null
            if (v < 0) return null
            total = total * 60 + v
        }
        return total
    }

    /** "1:02:03" or "2:03" style clock for player UIs. */
    fun clock(totalSeconds: Long): String {
        val s = if (totalSeconds < 0) 0 else totalSeconds
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "$h:${m.pad()}:${sec.pad()}" else "$m:${sec.pad()}"
    }

    /** Compact "1h 5m", "42m", "30s" for lists. */
    fun short(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            m > 0 -> "${m}m"
            else -> "${totalSeconds}s"
        }
    }

    private fun Long.pad() = toString().padStart(2, '0')
}
