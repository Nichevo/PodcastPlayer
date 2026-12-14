package app.podcastplayer.core.playback

/** Buttons the listener can put on the player's shelf, below the big controls. */
enum class ShelfButton(val key: String, val label: String) {
    SPEED("speed", "Speed"),
    SLEEP("sleep", "Sleep timer"),
    EFFECTS("effects", "Audio effects"),
    NEXT("next", "Next episode"),
    STAR("star", "Star"),
    MARK_PLAYED("played", "Mark played"),
    DETAILS("details", "Episode details"),
    PLAYLIST("playlist", "Add to playlist"),
    SHARE("share", "Share"),
}

/** The shelf's buttons, in order, and how they are stored in settings ("speed,sleep,..."). */
object PlayerShelf {
    val defaults = listOf(ShelfButton.SPEED, ShelfButton.SLEEP, ShelfButton.EFFECTS, ShelfButton.NEXT)

    /** More than this crowds a narrow screen. */
    const val MAX = 6

    fun parse(stored: String?): List<ShelfButton> {
        if (stored == null) return defaults
        val byKey = ShelfButton.entries.associateBy { it.key }
        return stored.split(',').mapNotNull { byKey[it.trim()] }.distinct().take(MAX)
    }

    fun format(buttons: List<ShelfButton>): String = buttons.distinct().take(MAX).joinToString(",") { it.key }

    /** Moves [button] one place earlier ([up]) or later; unchanged at the ends. */
    fun move(buttons: List<ShelfButton>, button: ShelfButton, up: Boolean): List<ShelfButton> {
        val i = buttons.indexOf(button)
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in buttons.indices) return buttons
        return buttons.toMutableList().also { it[i] = it[j]; it[j] = button }
    }

    /** Adds or removes [button]; adding past [MAX] does nothing. */
    fun toggle(buttons: List<ShelfButton>, button: ShelfButton): List<ShelfButton> = when {
        button in buttons -> buttons - button
        buttons.size >= MAX -> buttons
        else -> buttons + button
    }
}
