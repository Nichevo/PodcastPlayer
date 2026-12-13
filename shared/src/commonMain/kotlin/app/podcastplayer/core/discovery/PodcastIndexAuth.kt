package app.podcastplayer.core.discovery

/** SHA-1 hex digest, provided per platform. */
expect fun sha1Hex(input: String): String

/**
 * Headers for the Podcast Index API: the Authorization header is
 * sha1(apiKey + apiSecret + unixTimeSeconds). Keys are entered by the user in
 * the app and never stored in source control.
 */
object PodcastIndexAuth {
    fun headers(apiKey: String, apiSecret: String, nowEpochSeconds: Long, userAgent: String): Map<String, String> =
        mapOf(
            "User-Agent" to userAgent,
            "X-Auth-Key" to apiKey,
            "X-Auth-Date" to nowEpochSeconds.toString(),
            "Authorization" to sha1Hex(apiKey + apiSecret + nowEpochSeconds),
        )
}
