package app.podcastplayer.core.reader

import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile

/** An EPUB file on this device. */
class BookFile(file: File) : Packed, Closeable {
    private val zip = ZipFile(file)
    override val names: Set<String> = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toSet()
    override fun size(name: String): Long = zip.getEntry(name)?.size?.coerceAtLeast(0) ?: 0
    override fun bytes(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readNBytesUpTo(MOST) } }
    override fun text(name: String): String? {
        val b = bytes(name) ?: return null
        // Old books say in their first line which letters they use.
        val said = Regex("""(?:encoding=|charset=)["']?([\w-]+)""").find(String(b, 0, minOf(b.size, 400), Charsets.ISO_8859_1))?.groupValues?.get(1)
        val set = when {
            b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() || b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16
            said != null -> runCatching { charset(said) }.getOrDefault(Charsets.UTF_8)
            else -> Charsets.UTF_8
        }
        return String(b, set).removePrefix("\uFEFF")
    }

    override fun close() = zip.close()

    private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        val buf = ByteArray(64 * 1024)
        while (out.size() < most) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
    }.toByteArray()

    companion object {
        private const val MOST = 60_000_000
        /** Goes by what the file starts with, not by its name. */
        fun isPdf(file: File): Boolean = file.inputStream().use { i -> val b = ByteArray(1024); val n = i.read(b); n > 4 && "%PDF-" in String(b, 0, n, Charsets.ISO_8859_1) }
    }
}
