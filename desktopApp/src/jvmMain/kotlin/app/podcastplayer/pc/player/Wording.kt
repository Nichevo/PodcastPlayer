package app.podcastplayer.pc.player

// How times and speeds are written, in the window and on the Window Dock card.

fun hm(ms: Long): String {
    val m = (ms.coerceAtLeast(0) + 30_000) / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} m" else "$m m"
}

fun speedLabel(s: Float): String = (if (s % 1f == 0f) "%.1f" else "%.2f").format(s).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it } + "x"

/** "11:23 am", with the day in front if it wasn't today. */
fun clockTime(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
    fun f(p: String, t: Long) = java.text.SimpleDateFormat(p, java.util.Locale.ENGLISH).format(java.util.Date(t))
    val time = f("h:mm a", ms).lowercase()
    return if (f("yyyyMMdd", ms) == f("yyyyMMdd", nowMs)) time else "${f("d MMM", ms)}, $time"
}

fun ago(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (ms <= 0) return "never"
    val m = (nowMs - ms) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} days ago"
    }
}
