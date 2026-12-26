package app.podcastplayer.pc.player

// How times and speeds are written, in the window and on the Window Dock card.

fun hm(ms: Long): String {
    val m = (ms.coerceAtLeast(0) + 30_000) / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} m" else "$m m"
}

fun speedLabel(s: Float): String = (if (s % 1f == 0f) "%.1f" else "%.2f").format(s).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it } + "x"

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
