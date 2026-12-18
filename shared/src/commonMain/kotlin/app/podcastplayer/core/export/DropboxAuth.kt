package app.podcastplayer.core.export

/**
 * Dropbox sign-in without a server or client secret: OAuth 2 code flow with PKCE and no
 * redirect, so Dropbox shows a code that is pasted back into the app. Needs only an app key
 * from a Dropbox app the user creates (App folder access, files.content.write/read scopes).
 */
object DropboxAuth {
    const val AUTHORIZE = "https://www.dropbox.com/oauth2/authorize"
    const val TOKEN = "https://api.dropboxapi.com/oauth2/token"
    const val UPLOAD = "https://content.dropboxapi.com/2/files/upload"
    const val DELETE = "https://api.dropboxapi.com/2/files/delete_v2"
    const val SESSION_START = "https://content.dropboxapi.com/2/files/upload_session/start"
    const val SESSION_APPEND = "https://content.dropboxapi.com/2/files/upload_session/append_v2"
    const val SESSION_FINISH = "https://content.dropboxapi.com/2/files/upload_session/finish"

    private const val VERIFIER_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    /** A code verifier: 64 characters from the PKCE alphabet. [random] gives values 0..65 . */
    fun verifier(random: (Int) -> Int): String = buildString { repeat(64) { append(VERIFIER_CHARS[random(VERIFIER_CHARS.length)]) } }

    /** base64url without padding of SHA-256(verifier); the platform supplies SHA-256. */
    fun challenge(verifier: String, sha256: (ByteArray) -> ByteArray): String = base64Url(sha256(verifier.encodeToByteArray()))

    fun authorizeUrl(appKey: String, challenge: String): String =
        "$AUTHORIZE?client_id=${enc(appKey)}&response_type=code&code_challenge=${enc(challenge)}" +
            "&code_challenge_method=S256&token_access_type=offline"

    fun exchangeForm(appKey: String, code: String, verifier: String): Map<String, String> = mapOf(
        "grant_type" to "authorization_code",
        "code" to code.trim(),
        "code_verifier" to verifier,
        "client_id" to appKey,
    )

    fun refreshForm(appKey: String, refreshToken: String): Map<String, String> = mapOf(
        "grant_type" to "refresh_token",
        "refresh_token" to refreshToken,
        "client_id" to appKey,
    )

    /** The Dropbox-API-Arg header for an upload that replaces the file. Non-ASCII is escaped as the API requires. */
    fun uploadArg(path: String): String = asciiJson("""{"path":${jsonString(path)},"mode":"overwrite","mute":true,"strict_conflict":false}""")

    /** Upload sessions send big files in pieces (each request must be under 150 MB). */
    fun sessionStartArg(): String = """{"close":false}"""

    fun sessionAppendArg(sessionId: String, offset: Long): String =
        asciiJson("""{"cursor":{"session_id":${jsonString(sessionId)},"offset":$offset},"close":false}""")

    fun sessionFinishArg(sessionId: String, offset: Long, path: String): String = asciiJson(
        """{"cursor":{"session_id":${jsonString(sessionId)},"offset":$offset},""" +
            """"commit":{"path":${jsonString(path)},"mode":"overwrite","mute":true,"strict_conflict":false}}"""
    )

    fun deleteBody(path: String): String = """{"path":${jsonString(path)}}"""

    /** Paths in the app folder start with "/". */
    fun remotePath(folder: String, path: String): String {
        val f = folder.trim().trim('/')
        return if (f.isEmpty()) "/$path" else "/$f/$path"
    }

    fun jsonString(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c)
            }
        }
        append('"')
    }

    /** HTTP headers must be ASCII: escape everything else as \uXXXX (valid JSON). */
    fun asciiJson(s: String): String = buildString {
        s.forEach { c -> if (c.code > 126) append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c) }
    }

    private fun enc(s: String): String = buildString {
        s.encodeToByteArray().forEach { b ->
            val c = (b.toInt() and 0xff)
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 128 || ch in "-._~") append(ch) else append("%" + c.toString(16).uppercase().padStart(2, '0'))
        }
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun base64Url(bytes: ByteArray): String = buildString {
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xff
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else -1
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else -1
            append(B64[b0 shr 2])
            append(B64[((b0 and 3) shl 4) or (if (b1 < 0) 0 else b1 shr 4)])
            if (b1 >= 0) append(B64[((b1 and 15) shl 2) or (if (b2 < 0) 0 else b2 shr 6)])
            if (b2 >= 0) append(B64[b2 and 63])
            i += 3
        }
    }
}
