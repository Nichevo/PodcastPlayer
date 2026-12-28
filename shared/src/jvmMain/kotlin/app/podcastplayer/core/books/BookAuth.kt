package app.podcastplayer.core.books

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * The phone asks the PC for a book over the home network. Each request is signed with a secret the
 * two share through the owner's own Dropbox, so nothing else on the network can fetch files, and
 * the secret itself is never sent.
 */
object BookAuth {
    const val TIME = "X-Time"
    const val SIGN = "X-Sign"
    /** The two clocks may differ this much. */
    private const val SLACK_MS = 15 * 60_000L

    fun secret(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun sign(secret: String, path: String, time: String, range: String?): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return mac.doFinal("$path\n$time\n${range.orEmpty()}".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun allowed(secret: String, path: String, time: String?, range: String?, sign: String?, now: Long): Boolean {
        val at = time?.toLongOrNull() ?: return false
        if (sign == null || abs(now - at) > SLACK_MS) return false
        return MessageDigest.isEqual(sign(secret, path, time, range).toByteArray(), sign.toByteArray())
    }
}
