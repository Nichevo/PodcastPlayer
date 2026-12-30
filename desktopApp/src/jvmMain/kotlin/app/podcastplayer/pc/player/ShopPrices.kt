package app.podcastplayer.pc.player

import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.books.Buy
import app.podcastplayer.core.books.Buying
import app.podcastplayer.core.books.ShopOffer
import app.podcastplayer.core.books.ShopTitle
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.xml.XmlParser
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A book to look for in the shops; [key] is its name here: see [Buy.key]. */
data class ToBuy(val key: String, val title: String, val author: String)

/**
 * What the books you don't have cost, and which ones come without copy protection. Apple's shop
 * answers questions about one book. Smashwords asks not to be searched, but offers its whole list
 * once a day: that is fetched once a week and looked through here.
 */
class ShopPrices(
    private val file: File = File(AppFiles.dir, "where-to-buy.json"), private val list: File = File(AppFiles.dir, "smashwords.tsv.gz"), /** Apple allows about 20 questions a minute. */ private val pauseMs: Long = 3_500,
    private val get: (String) -> String = Net::text, private val open: (String) -> InputStream = Net::packed,
) {
    @Serializable private data class Kept(val books: Map<String, Buying> = emptyMap(), /** The books that were looked for in [list], as it was then. */ val sought: Set<String> = emptySet(), val listAt: Long = 0)

    private var kept = runCatching { SyncFiles.json.decodeFromString(Kept.serializer(), file.readText()) }.getOrDefault(Kept())
    private val _found = MutableStateFlow(kept.books)
    val found: StateFlow<Map<String, Buying>> = _found

    @Synchronized
    private fun keep(change: (Kept) -> Kept) {
        val next = change(kept)
        if (next == kept) return
        AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(Kept.serializer(), next))
        kept = next
        _found.value = next.books
    }

    private var askedAt = 0L

    /** Asks Apple's shop about one book. Throws if it can't be reached. */
    @Synchronized
    fun ask(b: ToBuy, now: Long = System.currentTimeMillis()) {
        (askedAt + pauseMs - System.currentTimeMillis()).takeIf { it > 0 }?.let(Thread::sleep)
        askedAt = System.currentTimeMillis()
        val offer = Buy.apple(get(Buy.appleUrl(b.title, b.author, COUNTRY)), b.title, b.author)
        keep { k -> k.copy(books = k.books + (b.key to (k.books[b.key] ?: Buying()).copy(apple = offer, at = now))) }
    }

    fun due(key: String, now: Long = System.currentTimeMillis()) = now - (found.value[key]?.at ?: 0) > AGAIN

    /** Looks up [books] that weren't in the last two weeks, for as long as [on] says so. False if a shop couldn't be reached. */
    fun refresh(books: List<ToBuy>, now: Long = System.currentTimeMillis(), on: () -> Boolean = { true }): Boolean {
        val all = books.filter { it.title.isNotBlank() && it.author.isNotBlank() }.distinctBy { it.key }
        val keys = all.map { it.key }.toSet()
        // One that isn't on the list any more is forgotten, after the time it takes to change your mind.
        keep { k -> k.copy(books = k.books.filter { (key, b) -> key in keys || now - b.at < AGAIN }) }
        val listed = !on() || all.isEmpty() || runCatching { smashwords(all, now) }.isSuccess
        for (b in all) if (due(b.key, now)) { if (!on()) return true; if (runCatching { ask(b, now) }.isFailure) return false }
        return listed
    }

    // ---------- Smashwords ----------

    private fun smashwords(books: List<ToBuy>, now: Long) {
        val fresh = now - kept.listAt > WEEK || !list.exists()
        if (fresh) fetch()
        val todo = books.filter { fresh || it.key !in kept.sought }
        if (todo.isEmpty()) return
        val want = HashMap<String, MutableList<ToBuy>>()
        for (b in todo) names(b.title).forEach { n -> want.getOrPut(n) { ArrayList() } += b }
        val best = HashMap<String, MutableList<Triple<String, Int, ShopOffer>>>()
        GZIPInputStream(list.inputStream().buffered()).bufferedReader().useLines { lines ->
            for (line in lines) {
                val (title, by, link, price) = line.split('\t').takeIf { it.size == 4 } ?: continue
                for (b in names(title).flatMap { want[it].orEmpty() }.distinct()) {
                    val fit = Buy.fits(b.title, b.author, title, by)
                    if (fit > 0) best.getOrPut(b.key) { ArrayList() } += Triple(title, fit, ShopOffer(price.substringBefore(' ').toDoubleOrNull(), price.substringAfter(' ', "USD"), link, free = true))
                }
            }
        }
        keep { k -> k.copy(books = k.books + todo.associate { it.key to (k.books[it.key] ?: Buying()).copy(smashwords = best[it.key]?.let(Buy::best)) }, sought = (if (fresh) emptySet() else k.sought) + todo.map { it.key }, listAt = if (fresh) now else k.listAt) }
    }

    /** What a title is looked for under: the whole name, and both sides of a colon. */
    private fun names(title: String): Set<String> = title.substringBefore('(').ifBlank { title }.let { t -> setOf(t.substringBefore(':'), t.substringAfter(':')) }.map(BookText::sortKey).filter { it.isNotEmpty() }.toSet() +
        BookText.sortKey(ShopTitle.of(title).title.takeIf { it.length < title.length } ?: title)

    /** Reads the shop's list and keeps of each book its title, author, link and price: a tenth of the size. */
    private fun fetch() {
        val part = File(list.path + ".part")
        var n = 0
        try {
            GZIPOutputStream(part.outputStream().buffered()).bufferedWriter().use { out ->
                open(FEED).bufferedReader().useLines { lines ->
                    var title = ""; var link = ""; var price = ""
                    fun String.inside() = XmlParser.decodeEntities(substringAfter('>').substringBeforeLast("</")).replace(Regex("\\s+"), " ").trim()
                    for (raw in lines) {
                        val l = raw.trimStart()
                        when {
                            l.startsWith("<entry>") -> { title = ""; link = ""; price = "" }
                            l.startsWith("<title>") -> title = l.inside()
                            l.startsWith("<link>") -> link = l.inside()
                            l.startsWith("<g:price>") -> price = l.inside()
                            // The last line of a book.
                            l.startsWith("<g:brand>") -> if (title.isNotEmpty() && link.startsWith("https://www.smashwords.com/")) { out.append(title).append('\t').append(l.inside()).append('\t').append(link).append('\t').append(price).append('\n'); n++ }
                        }
                    }
                }
            }
            if (n == 0) throw java.io.IOException("No books in the list")
            java.nio.file.Files.move(part.toPath(), list.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            part.delete()
        }
    }

    companion object {
        /** Your country as Windows has it: prices and shops differ. */
        val COUNTRY: String get() = Locale.getDefault().country.lowercase().takeIf { it.length == 2 } ?: "us"
        const val FEED = "https://www.smashwords.com/productfile/productfile-0.xml"
        private const val WEEK = 7L * 24 * 3_600_000
        private const val AGAIN = 2 * WEEK
    }
}
