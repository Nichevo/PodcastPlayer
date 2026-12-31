package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookForm
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Ebook
import app.podcastplayer.core.books.Goodreads
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.pc.PcFiles
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.io.StringReader
import java.nio.charset.Charset
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory

/** Reads what ebook files say about themselves: EPUB, PDF and Kindle files, and Calibre's notes beside them. Never changes them. */
object EbookScan {
    private val FORMS = mapOf(
        "epub" to BookForm.EPUB, "pdf" to BookForm.PDF,
        "mobi" to BookForm.KINDLE, "azw" to BookForm.KINDLE, "azw3" to BookForm.KINDLE, "azw4" to BookForm.KINDLE, "kfx" to BookForm.KINDLE, "prc" to BookForm.KINDLE,
    )

    fun form(f: File): BookForm? = FORMS[f.extension.lowercase()]

    /** The books in [folder]. [unread] gets the folders that couldn't be looked in now. */
    fun files(folder: File, skip: Set<String> = emptySet(), unread: MutableList<File>? = null): List<File> = folder.walkTopDown()
        .onFail { f, _ -> unread?.add(f) }
        .onEnter { !it.name.startsWith(".") && !it.name.startsWith("$") && (it == folder || it.path !in skip) }
        .filter { it.isFile && !it.name.startsWith(".") && form(it) != null }.toList().also { if (BookScan.gone(folder)) unread?.add(folder) }

    /** What a file or its notes say; everything can be missing. */
    private class Said(
        val title: String? = null, val author: String? = null, val series: String? = null, val part: String? = null, val year: String? = null, val language: String? = null,
        val isbn: String? = null, val asin: String? = null, val about: String? = null, val genres: List<String> = emptyList(), val locked: Boolean = false,
    )

    /** Null if the file can't be opened now. A file that's only odd inside goes by its name. */
    fun read(f: File): Ebook? {
        val form = form(f) ?: return null
        if (!f.canRead()) return null
        val own = runCatching { when (form) { BookForm.EPUB -> epub(f); BookForm.KINDLE -> kindle(f); else -> null } }.getOrNull() ?: Said()
        // Calibre keeps one folder per book, with what you corrected there in metadata.opf.
        val calibre = File(f.parentFile, "metadata.opf").takeIf { it.isFile }?.let { opf -> runCatching { opf(opf.readText()) }.getOrNull() } ?: Said()
        val named = named(f)
        val title = calibre.title ?: own.title ?: named.title ?: f.nameWithoutExtension
        val author = calibre.author ?: own.author ?: named.author.orEmpty()
        return Ebook(
            id = PcFiles.key("ebook", "${BookText.plain(title)}|${BookText.plain(author)}|$form|${f.length()}"),
            form = form, title = title, author = author,
            series = calibre.series ?: own.series, seriesPart = if (calibre.series != null) calibre.part else own.part,
            year = calibre.year ?: own.year, language = calibre.language ?: own.language,
            isbn = own.isbn ?: calibre.isbn, asin = own.asin ?: calibre.asin,
            about = (calibre.about ?: own.about)?.take(6_000), genres = calibre.genres.ifEmpty { own.genres }.take(12),
            pages = if (form == BookForm.PDF) runCatching { PcPdf.pages(f) }.getOrNull() else null, locked = own.locked, bytes = f.length(), addedAt = f.lastModified(),
        )
    }

    /** "Ann Lee - The Salt Road.pdf". A PDF's own title is more often "Microsoft Word - final2" than the book's. */
    private fun named(f: File): Said {
        val name = f.nameWithoutExtension.replace('_', ' ').replace(Regex("""\s*[(\[](z-?lib[^)\]]*|\d{4}|epub|pdf|mobi|azw3?|retail)[)\]]""", RegexOption.IGNORE_CASE), "").replace(Regex("""\s+"""), " ").trim()
        val parts = name.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size != 2) return Said(title = name.ifEmpty { null })
        // Folders are often named after the author: that settles which side is which.
        val folders = generateSequence(f.parentFile) { it.parentFile }.take(2).map { BookText.plain(it.name) }.toSet()
        fun named(s: String) = BookText.plain(s) in folders
        // No one is called "The ...", or has five names or a number in them.
        fun title(s: String) = Regex("""(?i)(the|a|an)\s.*|.*\d.*""").matches(s) || s.split(' ', ',').count { it.isNotEmpty() } > 4
        return if (named(parts[1]) || (!named(parts[0]) && title(parts[0]) && !title(parts[1]))) Said(title = parts[0], author = parts[1]) else Said(title = parts[1], author = parts[0])
    }

    // ---------- EPUB ----------

    private fun ZipFile.text(name: String): String? = getEntry(name)?.takeIf { it.size < 8_000_000 }?.let { e -> getInputStream(e).use { it.readNBytes(8_000_000) }.toString(Charsets.UTF_8) }

    private fun xml(text: String): Element {
        val f = DocumentBuilderFactory.newInstance()
        // Books come from anywhere: nothing in them may make this fetch or open something else.
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        f.isNamespaceAware = true
        f.isExpandEntityReferences = false
        val clean = text.removePrefix("\uFEFF").replace(Regex("""<!DOCTYPE[^>\[]*(\[[^\]]*])?[^>]*>"""), "").trimStart()
        return f.newDocumentBuilder().apply { setErrorHandler(null) }.parse(InputSource(StringReader(clean))).documentElement
    }

    private fun Element.all(name: String): List<Element> = getElementsByTagNameNS("*", name).let { l -> (0 until l.length).map { l.item(it) as Element } }
    private fun Element.said(): String? = textContent?.replace(Regex("""\s+"""), " ")?.trim()?.ifEmpty { null }
    private fun Element.attr(local: String): String? = (0 until attributes.length).map { attributes.item(it) }.firstOrNull { (it.localName ?: it.nodeName) == local }?.nodeValue?.trim()?.ifEmpty { null }

    /** Where the book's own description is in the zip. */
    private fun ZipFile.opfName(): String? = text("META-INF/container.xml")?.let { c -> xml(c).all("rootfile").firstNotNullOfOrNull { it.attr("full-path") } }
        ?: entries().asSequence().map { it.name }.firstOrNull { it.endsWith(".opf") }

    private fun epub(f: File): Said = ZipFile(f).use { zip ->
        val said = zip.opfName()?.let { zip.text(it) }?.let { opf(it) } ?: Said()
        // Scrambled fonts are common and harmless; scrambled pages are copy protection.
        val scrambled = zip.text("META-INF/encryption.xml")?.let { e -> xml(e).all("CipherReference").mapNotNull { it.attr("URI") } }.orEmpty()
        val locked = scrambled.any { Regex("""\.(x?html?|xml)$""", RegexOption.IGNORE_CASE).containsMatchIn(it) } || zip.getEntry("META-INF/rights.xml") != null || zip.getEntry("META-INF/sinf.xml") != null
        Said(said.title, said.author, said.series, said.part, said.year, said.language, said.isbn, said.asin, said.about, said.genres, locked)
    }

    /** An EPUB's description, and Calibre's: both are written the same way. */
    private fun opf(text: String): Said {
        val root = xml(text)
        val meta = root.all("metadata").firstOrNull() ?: root
        val metas = meta.all("meta")
        fun named(name: String) = metas.firstOrNull { it.attr("name") == name }?.attr("content")
        // EPUB 3 says things about other lines: "#title is the main one".
        fun about(id: String?, property: String) = if (id == null) null else metas.firstOrNull { it.attr("refines") == "#$id" && it.attr("property") == property }?.said()
        val titles = meta.all("title")
        val title = titles.firstOrNull { about(it.attr("id"), "title-type") == "main" } ?: titles.firstOrNull()
        val creators = meta.all("creator")
        val authors = creators.filter { (it.attr("role") ?: about(it.attr("id"), "role") ?: "aut") == "aut" }.ifEmpty { creators }
        val names = authors.mapNotNull { it.said() }.flatMap { it.split(';', '&') }.map { turned(it.trim()) }.filter { it.isNotEmpty() && BookText.plain(it) != "unknown" }.distinct()
        val collection = metas.firstOrNull { it.attr("property") == "belongs-to-collection" && about(it.attr("id"), "collection-type") != "set" }
        val ids = meta.all("identifier").mapNotNull { e -> e.said()?.let { (e.attr("scheme").orEmpty().lowercase() + ":" + it) } }
        return Said(
            title = title?.said()?.takeIf { BookText.plain(it) !in setOf("unknown", "untitled", "cover") },
            author = names.joinToString(", ").ifEmpty { null },
            series = named("calibre:series") ?: collection?.said(),
            part = (if (named("calibre:series") != null) named("calibre:series_index") else about(collection?.attr("id"), "group-position"))?.removeSuffix(".0"),
            year = meta.all("date").mapNotNull { it.said() }.mapNotNull { Regex("""^\d{4}""").find(it)?.value }.firstOrNull { it.toInt() in 1000..2100 },
            language = meta.all("language").firstNotNullOfOrNull { it.said() },
            isbn = ids.filter { "isbn" in it.lowercase() || Regex("""97[89][\d-]{10,}""").containsMatchIn(it) }.firstNotNullOfOrNull { Goodreads.isbn(it.substringAfterLast(':')) },
            asin = ids.firstOrNull { it.startsWith("mobi-asin:") || it.startsWith("amazon:") || it.startsWith("asin:") }?.substringAfterLast(':'),
            about = meta.all("description").firstNotNullOfOrNull { it.said() }?.let { HtmlText.toMarkdown(it) }?.ifBlank { null },
            genres = genres(meta.all("subject").mapNotNull { it.said() }),
        )
    }

    /** "Lee, Ann" is how shelves write "Ann Lee". */
    private fun turned(name: String): String = name.split(',').map { it.trim() }.let { p -> if (p.size == 2 && p[1].isNotEmpty() && ' ' !in p[0]) "${p[1]} ${p[0]}" else name }

    /** Shops write "FICTION / Science Fiction / Space Opera" and "Fiction--History": the second word is the genre. */
    private fun genres(subjects: List<String>): List<String> = subjects.flatMap { s -> if ('/' in s || "--" in s) listOf(s) else s.split(',', ';') }.mapNotNull { s ->
        val parts = s.split(Regex("""\s*(/|--)\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
        val g = parts.firstOrNull { BookText.plain(it) !in setOf("fiction", "nonfiction", "non fiction", "juvenile fiction", "young adult fiction", "general") } ?: parts.firstOrNull()
        g?.takeIf { it.length in 3..40 && it.any { c -> c.isLetter() } && !it.contains(':') }?.let { if (it == it.uppercase() || it == it.lowercase()) it.lowercase().replaceFirstChar(Char::uppercase) else it }
    }.distinctBy(BookText::plain)

    // ---------- Kindle files ----------

    /** The header of a MOBI, AZW or AZW3 file. Newer KFX files keep theirs elsewhere: they go by name. */
    private fun kindle(f: File): Said? = RandomAccessFile(f, "r").use { r ->
        if (r.length() < 100) return null
        val top = ByteArray(78).also { r.readFully(it) }
        if (top.copyOfRange(60, 68).toString(Charsets.ISO_8859_1) !in setOf("BOOKMOBI", "TEXtREAd")) return null
        r.seek(78)
        val start = r.readInt().toLong() and 0xffffffffL
        if (start >= r.length()) return null
        r.seek(start)
        val b = ByteArray(minOf(64 * 1024L, r.length() - start).toInt()).also { r.readFully(it) }
        fun u16(at: Int) = if (at + 2 > b.size) 0 else (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)
        fun u32(at: Int) = (u16(at) shl 16) or u16(at + 2)
        val locked = u16(12) != 0
        if (b.size < 132 || String(b, 16, 4, Charsets.ISO_8859_1) != "MOBI") return Said(locked = locked)
        val letters: Charset = if (u32(28) == 65001) Charsets.UTF_8 else charset("windows-1252")
        fun text(at: Int, n: Int) = if (at < 0 || n <= 0 || n > 60_000 || at + n > b.size) null else String(b, at, n, letters).trim().ifEmpty { null }
        val facts = HashMap<Int, MutableList<String>>()
        val exth = 16 + u32(20)
        if (u32(128) and 0x40 != 0 && exth in 0..b.size - 12 && String(b, exth, 4, Charsets.ISO_8859_1) == "EXTH") {
            var at = exth + 12
            repeat(u32(exth + 8).coerceIn(0, 500)) {
                val n = u32(at + 4)
                if (n < 8 || at + n > b.size) return@repeat
                text(at + 8, n - 8)?.let { facts.getOrPut(u32(at)) { ArrayList() } += it }
                at += n
            }
        }
        fun fact(n: Int) = facts[n]?.firstOrNull()
        Said(
            title = fact(503) ?: text(u32(84), u32(88)),
            author = facts[100]?.flatMap { it.split(';', '&') }?.map { turned(it.trim()) }?.filter { it.isNotEmpty() }?.distinct()?.joinToString(", "),
            year = fact(106)?.take(4)?.takeIf { y -> y.length == 4 && y.all { it.isDigit() } }, language = fact(524),
            isbn = Goodreads.isbn(fact(104)), asin = (fact(504) ?: fact(113))?.takeIf { Regex("[A-Z0-9]{10}").matches(it) },
            about = fact(103)?.let { HtmlText.toMarkdown(it) }, genres = genres(facts[105].orEmpty()), locked = locked,
        )
    }

    // ---------- For a book without an author ----------

    /** What else can tell which book a file is: the numbers printed in it, and names in its folders and pages. */
    class Hints(val isbns: List<String>, val words: String)

    private val ISBN = Regex("""(?<!\d)97[89][-\s]?(?:\d[-\s]?){9}\d(?!\d)""")

    fun hints(f: File): Hints {
        val folders = generateSequence(f.parentFile) { it.parentFile }.take(3).joinToString(" / ") { it.name } + " / " + f.nameWithoutExtension
        val text = runCatching { when (form(f)) { BookForm.EPUB -> pages(f); BookForm.PDF -> pdf(f); else -> "" } }.getOrDefault("")
        return Hints(ISBN.findAll(folders + "\n" + text).mapNotNull { Goodreads.isbn(it.value) }.filter(::checks).distinct().take(3).toList(), folders + "\n" + text.take(20_000))
    }

    /** The last digit of an ISBN follows from the others: a phone number that looks like one doesn't pass. */
    private fun checks(isbn: String): Boolean = isbn.length == 13 && isbn.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum() % 10 == 0

    /** The first pages, where the title page and the copyright notice are. */
    private fun pages(f: File): String = ZipFile(f).use { zip ->
        zip.entries().asSequence().filter { Regex("""\.x?html?$""", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }.sortedBy { it.name }.take(8)
            .mapNotNull { zip.text(it.name)?.take(60_000) }.joinToString("\n") { it.replace(Regex("""(?s)<head.*?</head>|<[^>]+>"""), " ").take(6_000) }
    }

    /** A PDF's own notes on author and title, where they aren't packed away. */
    private fun pdf(f: File): String = RandomAccessFile(f, "r").use { r ->
        fun part(at: Long) = ByteArray(minOf(1_000_000L, r.length() - at).toInt()).also { r.seek(at); r.readFully(it) }.toString(Charsets.ISO_8859_1)
        val text = part(0) + if (r.length() > 1_000_000) part(maxOf(1_000_000L, r.length() - 1_000_000)) else ""
        val said = Regex("""/(?:Author|Title|Subject|Keywords)\s*\(((?:[^()\\]|\\.){2,200})\)""").findAll(text).map { it.groupValues[1] }.map { s ->
            if (s.startsWith("\u00FE\u00FF")) s.drop(2).toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_16BE) else s
        }
        val more = Regex("""(?s)<(?:dc:creator|dc:title|dc:identifier|prism:isbn)>(.{2,400}?)</""").findAll(text).map { it.groupValues[1].replace(Regex("<[^>]+>"), " ") }
        (said + more).take(20).joinToString("\n")
    }

    // ---------- Covers ----------

    /** Keeps a downloaded picture as a cover. False if it isn't a picture. */
    fun cover(picture: ByteArray, big: File, small: File): Boolean {
        val img = runCatching { ImageIO.read(picture.inputStream()) }.getOrNull()?.takeIf { it.width > 20 && it.height > 20 } ?: return false
        return runCatching { save(img, 600, big); save(img, 240, small); true }.getOrDefault(false)
    }

    /** Makes [big] and [small] from the picture in an EPUB, the first page of a PDF, or the one Calibre keeps beside a book. */
    fun cover(f: File, big: File, small: File): Boolean {
        val beside = File(f.parentFile, "cover.jpg").takeIf { it.isFile && File(f.parentFile, "metadata.opf").isFile }
        val img = beside?.let { runCatching { ImageIO.read(it) }.getOrNull() }
            ?: runCatching { when (form(f)) { BookForm.EPUB -> inside(f); BookForm.PDF -> PcPdf.cover(f); else -> null } }.getOrNull() ?: return false
        return runCatching { save(img, 600, big); save(img, 240, small); true }.getOrDefault(false)
    }

    private fun inside(f: File): BufferedImage? = ZipFile(f).use { zip ->
        val opf = zip.opfName() ?: return null
        val root = xml(zip.text(opf) ?: return null)
        val items = root.all("item")
        val id = root.all("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
        val pictures = items.filter { it.attr("media-type").orEmpty().startsWith("image/") }
        val item = pictures.firstOrNull { "cover-image" in it.attr("properties").orEmpty() } ?: pictures.firstOrNull { it.attr("id") == id }
            ?: pictures.firstOrNull { "cover" in (it.attr("id").orEmpty() + it.attr("href")).lowercase() } ?: return null
        val href = java.net.URLDecoder.decode(item.attr("href")?.replace("+", "%2B") ?: return null, Charsets.UTF_8)
        val path = java.net.URI("x:/").resolve(java.net.URI(null, null, "/" + opf.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }, null)).resolve(java.net.URI(null, null, href, null)).path.trimStart('/')
        val e = zip.getEntry(path) ?: return null
        if (e.size > 40_000_000) return null
        zip.getInputStream(e).use { ImageIO.read(it) }
    }

    private fun save(img: BufferedImage, px: Int, to: File) {
        val by = minOf(1.0, px.toDouble() / maxOf(img.width, img.height))
        val w = (img.width * by).toInt().coerceAtLeast(1)
        val h = (img.height * by).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            color = java.awt.Color.WHITE
            fillRect(0, 0, w, h)
            drawImage(img, 0, 0, w, h, null)
            dispose()
        }
        val part = File(to.path + ".part")
        ImageIO.write(out, "jpg", part)
        to.delete()
        if (!part.renameTo(to)) part.delete()
    }
}
