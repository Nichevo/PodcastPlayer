package app.podcastplayer.core

import app.podcastplayer.core.books.BookAuth
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookAuthTest {
    private val now = 1_700_000_000_000L
    private val sign = BookAuth.sign("secret", "/book/a/0", "$now", "bytes=5-")
    private fun ok(secret: String = "secret", path: String = "/book/a/0", time: String? = "$now", range: String? = "bytes=5-", sign: String? = this.sign, at: Long = now) =
        BookAuth.allowed(secret, path, time, range, sign, at)

    @Test
    fun onlyTheSignedRequestCounts() {
        assertTrue(ok())
        assertTrue(ok(at = now + 60_000))
        assertFalse(ok(secret = "other"))
        assertFalse(ok(path = "/book/b/0"))
        assertFalse(ok(range = null))
        assertFalse(ok(sign = null))
        assertFalse(ok(time = null))
        assertFalse(ok(time = "${now + 1}"))
        assertFalse(ok(at = now + 3_600_000))
    }
}
