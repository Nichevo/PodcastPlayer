package app.podcastplayer.core.discovery

import java.security.MessageDigest

actual fun sha1Hex(input: String): String =
    MessageDigest.getInstance("SHA-1").digest(input.encodeToByteArray())
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
