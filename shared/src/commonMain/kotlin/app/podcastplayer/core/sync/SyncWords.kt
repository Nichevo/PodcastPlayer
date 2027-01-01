package app.podcastplayer.core.sync

/** What the phone knows about the sync with the PC, for the line above Up Next. */
data class PhoneSyncState(
    /** When the phone last had an answer about the PC's news; 0 = not since the app started. */
    val lookedAt: Long = 0,
    /** When the PC last wrote anything. */
    val pcHeardAt: Long = 0,
    /** Why it doesn't work now, or null. */
    val problem: String? = null,
    /** Syncing because you asked for it. */
    val busy: Boolean = false,
    /** What the PC changed in Up Next, until it has been on screen a while. */
    val news: UpNextNews? = null,
)

/** What the other device did to Up Next. */
data class UpNextNews(val added: Int = 0, val removed: Int = 0, val moved: Boolean = false) {
    operator fun plus(later: UpNextNews) = UpNextNews(added + later.added, removed + later.removed, moved || later.moved)

    val words: String get() {
        fun n(count: Int) = if (count == 1) "1 episode" else "$count episodes"
        return when {
            added > 0 && removed > 0 -> "${n(added)} added and $removed removed on the PC"
            added > 0 -> "${n(added)} added on the PC"
            removed > 0 -> "${n(removed)} removed on the PC"
            else -> "New order from the PC"
        }
    }

    companion object {
        /** From [before] to [after]; null when nothing changed. */
        fun between(before: List<String>, after: List<String>): UpNextNews? {
            if (before == after) return null
            val was = before.toSet()
            val now = after.toSet()
            return UpNextNews((now - was).size, (was - now).size, before.filter { it in now } != after.filter { it in was })
        }
    }
}

/** The words both apps use for how the sync is doing. */
object SyncWords {
    /** The PC writes something at least every few minutes while it runs. */
    const val PC_QUIET_MS = 20L * 60 * 1000
    /** A phone not heard from for this long is worth saying. */
    const val PHONE_QUIET_MS = 60L * 60 * 1000

    const val NO_DROPBOX = "Can't reach Dropbox."
    const val SIGN_IN = "Dropbox wants you to connect again, in Settings › Export."

    /** The phone's line above Up Next. [clock] writes a time. */
    fun phone(s: PhoneSyncState, now: Long, clock: (Long) -> String): String = when {
        s.busy -> "Syncing with the PC"
        s.problem == NO_DROPBOX -> "$NO_DROPBOX Changes wait here. Tap to try again."
        s.problem != null -> s.problem
        s.lookedAt == 0L -> "Checking with the PC"
        s.pcHeardAt == 0L -> "Waiting to hear from the PC"
        now - s.pcHeardAt > PC_QUIET_MS -> "PC last heard from ${clock(s.pcHeardAt)}"
        now - s.lookedAt < 60_000 -> "In step with the PC · just now"
        else -> "In step with the PC · ${clock(s.lookedAt)}"
    }

    /**
     * On the PC: how many episodes came or went in Up Next that the phone hasn't seen yet, 0 when it's only
     * the order, null when the phone is up to date. A phone that has seen the list can still differ on purpose.
     */
    fun waiting(upNext: List<String>, changedAt: Long, phone: SyncSnapshot?): Int? {
        if (phone == null || phone.upNext == upNext || changedAt <= phone.seenUpNextAt) return null
        val theirs = phone.upNext.toSet()
        return upNext.count { it !in theirs } + (theirs - upNext.toSet()).size
    }

    fun waitingWords(count: Int): String = when (count) {
        0 -> "New order"
        1 -> "1 change"
        else -> "$count changes"
    } + " on the way. Opening the phone app fetches it."
}
