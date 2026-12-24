package app.podcastplayer.core.feed

import java.nio.charset.Charset

/** Turns a downloaded feed into text, for both apps. */
object FeedText {
    private val declared = Regex("""encoding\s*=\s*["']([A-Za-z0-9._-]+)["']""")
    private val inHeader = Regex("""(?i)charset\s*=\s*"?([A-Za-z0-9._:-]+)""")

    /**
     * Decoded by its byte order mark, else the character set the server names, else the XML's own
     * encoding declaration (some feeds are Latin-1 and would otherwise show garbled accents), else
     * as UTF-8.
     */
    fun decode(bytes: ByteArray, fromServer: Charset? = null): String {
        fun at(i: Int) = bytes.getOrNull(i)?.toInt()?.and(0xFF)
        if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        // This decoder reads the mark itself, to tell which way round the bytes are.
        if ((at(0) == 0xFE && at(1) == 0xFF) || (at(0) == 0xFF && at(1) == 0xFE)) return String(bytes, Charsets.UTF_16)
        if (fromServer != null) return String(bytes, fromServer)
        val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1).trimStart()
        val named = if (head.startsWith("<?xml")) declared.find(head.substringBefore("?>"))?.groupValues?.get(1) else null
        return String(bytes, named?.let(::charset) ?: Charsets.UTF_8)
    }

    /** The character set in a Content-Type header, or null when it names none (or none known here). */
    fun charsetOf(contentType: String?): Charset? = contentType?.let { inHeader.find(it) }?.groupValues?.get(1)?.let(::charset)

    private fun charset(name: String): Charset? = runCatching { Charset.forName(name) }.getOrNull()
}
