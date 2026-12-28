package app.podcastplayer.core.books

import app.podcastplayer.core.pc.PcFiles

/** One audio file as ffprobe describes it. */
data class ProbedFile(
    /** Folders and name below the chosen folder, with "/" between them. */
    val path: String,
    val bytes: Long,
    val modifiedAt: Long,
    val durationMs: Long,
    /** Tag names in lower case. */
    val tags: Map<String, String> = emptyMap(),
    val chapters: List<BookChapter> = emptyList(),
) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
}

/** Turns audio files into books: which files belong together, and what the book is called. */
object BookBuilder {
    /** What both players can play. */
    val AUDIO = setOf("m4b", "m4a", "mp3", "flac", "ogg", "opus")
    /** Audible's own files, locked to its apps. */
    val LOCKED = setOf("aax", "aaxc", "aa")

    private val DISC = Regex("""^(cd|disc|disk|part|side)[ _-]*\d+$""", RegexOption.IGNORE_CASE)
    private val DISC_END = Regex("""[\s,:(\[\-]*\b(cd|disc|disk|part|side)[ _-]*\d+(\s*(of|/)\s*\d+)?\s*[)\]]*$""", RegexOption.IGNORE_CASE)
    private val UNABRIDGED = Regex("""\s*[(\[]\s*(un)?abridged\s*[)\]]""", RegexOption.IGNORE_CASE)

    /**
     * An m4b is a whole book. Other files in one folder (and its "CD 1", "CD 2") are one book in
     * parts, unless their album names say otherwise. Loose files at the top are a book each.
     */
    fun group(files: List<ProbedFile>): List<List<ProbedFile>> = files.groupBy { f ->
        if (f.ext == "m4b") return@groupBy "file:" + f.path
        var folder = f.folder
        while (folder.isNotEmpty() && DISC.matches(folder.substringAfterLast('/'))) folder = folder.substringBeforeLast('/', "")
        val album = f.tags["album"]?.let { BookText.plain(it.replace(DISC_END, "")) }.orEmpty()
        when {
            folder.isEmpty() && album.isEmpty() -> "file:" + f.path
            else -> "folder:$folder|$album"
        }
    }.values.map(::inOrder)

    private fun number(s: String?): Int? = s?.trim()?.substringBefore('/')?.trim()?.toIntOrNull()

    /** By disc and track number when every file has its own, else by name with numbers in counting order. */
    fun inOrder(files: List<ProbedFile>): List<ProbedFile> {
        if (files.size < 2) return files
        val keys = files.map { f -> number(f.tags["track"])?.let { t -> (number(f.tags["disc"]) ?: 0) * 100_000L + t } }
        // Track numbers that start over on each disc without saying which disc tell nothing.
        if (keys.all { it != null } && keys.toSet().size == files.size) return files.zip(keys).sortedBy { it.second }.map { it.first }
        return files.sortedWith { a, b -> natural(a.path, b.path) }
    }

    /** "Part 2" before "Part 10". */
    fun natural(a: String, b: String): Int {
        val token = Regex("""\d+|\D+""")
        val x = token.findAll(a.lowercase()).map { it.value }.toList()
        val y = token.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i].trimStart('0').ifEmpty { "0" }
            val q = y[i].trimStart('0').ifEmpty { "0" }
            val c = if (x[i][0].isDigit() && y[i][0].isDigit()) compareValuesBy(p, q, { it.length }, { it }) else x[i].compareTo(y[i])
            if (c != 0) return c
        }
        return x.size - y.size
    }

    private fun clean(s: String?): String? = s?.replace(UNABRIDGED, "")?.trim()?.ifBlank { null }

    private fun fileTitle(f: ProbedFile): String =
        f.name.substringBeforeLast('.').replace(Regex("""\s*\[[^\]]*]\s*$"""), "").replace('_', ' ').trim().ifEmpty { f.name }

    fun build(files: List<ProbedFile>): Book {
        val first = files.first()
        val t = first.tags
        fun tag(vararg names: String): String? = names.firstNotNullOfOrNull { n -> t[n]?.trim()?.ifBlank { null } }
        val many = files.size > 1
        val folderName = generateSequence(first.folder) { it.substringBeforeLast('/', "") }
            .takeWhile { it.isNotEmpty() }.map { it.substringAfterLast('/') }.firstOrNull { !DISC.matches(it) }
        // In a book of many files each file's title is its chapter's.
        val title = if (many) clean(tag("album")?.replace(DISC_END, "")) ?: folderName ?: fileTitle(first)
        else clean(tag("title")) ?: clean(tag("album")) ?: fileTitle(first)
        val author = tag("album_artist", "albumartist", "artist", "author").orEmpty()
        val narrator = tag("narrator", "narratedby", "composer").orEmpty().takeIf { it != author }.orEmpty()
        val duration = files.sumOf { it.durationMs }
        val asin = tag("audible_asin", "asin")
        val chapters = ArrayList<BookChapter>()
        var start = 0L
        files.forEachIndexed { i, f ->
            if (f.chapters.size > 1 || (!many && f.chapters.isNotEmpty())) f.chapters.mapTo(chapters) { it.copy(startMs = start + it.startMs) }
            else if (many) chapters += BookChapter(clean(f.tags["title"])?.takeIf { it != title } ?: "Part ${i + 1}", start)
            start += f.durationMs
        }
        return Book(
            // The store's own number, else what the book is: moving or renaming its files doesn't make it another book.
            id = PcFiles.key("audiobook", asin ?: "${BookText.plain(title)}|${BookText.plain(author)}|${files.sumOf { it.bytes }}"),
            title = title,
            subtitle = tag("subtitle")?.takeIf { it != title },
            author = author,
            narrator = narrator,
            series = tag("series", "mvnm", "movementname"),
            seriesPart = tag("part", "series-part", "series_part", "mvin", "movement"),
            year = tag("date", "year")?.take(4),
            about = tag("description", "synopsis", "comment", "desc"),
            durationMs = duration,
            chapters = chapters,
            parts = files.map { BookPart(it.ext, it.bytes, it.durationMs) },
            addedAt = files.maxOf { it.modifiedAt },
            asin = asin,
        )
    }
}
