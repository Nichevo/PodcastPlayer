package app.podcastplayer.core.books

import app.podcastplayer.core.export.HtmlText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** What a catalogue says about a book. */
@Serializable
data class FoundBookDetails(
    val title: String,
    val author: String = "",
    val year: String? = null,
    val pages: Int? = null,
    val genres: List<String> = emptyList(),
    val series: String? = null,
    val part: String? = null,
    val about: String? = null,
    /** The number of its cover picture. */
    val cover: Long? = null,
    /** In how many editions it came out: a well-known book has many. */
    val editions: Int = 0,
    /** Its page in the catalogue, where the description is. */
    val key: String? = null,
)

/** What came of looking a book up. */
@Serializable
data class LookedUp(
    val at: Long,
    val found: FoundBookDetails? = null,
    /** Books it may be, when the title alone doesn't settle it: you're asked. */
    val maybe: List<FoundBookDetails> = emptyList(),
    /** You said it's none of those: it isn't asked again. */
    val no: Boolean = false,
)

/** A book to look up, with everything that can tell which one it is. */
data class LookFor(
    val title: String,
    val author: String = "",
    val isbns: List<String> = emptyList(),
    /** Where the file is and what's written in it, for a book without an author. */
    val hints: String = "",
)

/** A title the way shops write it: "Golden Son (Red Rising Series Book 2)". */
data class ShopTitle(val title: String, val series: String? = null, val part: String? = null) {
    companion object {
        private val SERIES = Regex("""\s*\((?:the\s+)?([^()#]+?),?\s+(?:(?:series|saga|trilogy|collection)[,:]?\s+)?(?:(?:book|volume|vol\.?|no\.?|number)\s*#?\s*|#\s*)?(\d{1,3}(?:\.\d+)?|one|two|three|four|five|six|seven|eight|nine|ten)\)\s*$""", RegexOption.IGNORE_CASE)
        private val WORDS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

        private const val N = """(\d{1,3}(?:\.\d+)?|one|two|three|four|five|six|seven|eight|nine|ten)"""
        private val AFTER = Regex("""(?i)^(.+?):\s+([^:]{2,60}?),?\s+(?:[-–—]\s+)?(?:book|volume|vol\.?)\s*#?\s*$N$""")
        private val BEFORE = Regex("""(?i)^(.+?):\s+(?:book|volume|vol\.?)\s*#?\s*$N(?:\s+(?:of|in)|:)\s+(?:the\s+)?([^:]{2,60})$""")
        private val FIRST = Regex("""(?i)^(.+?):\s+(?:book|volume)\s+(?:1|one)$""")
        private val EDITION = Regex("""(?i):?\s+(?:\d+th\s+)?(?:anniversary|revised|definitive|expanded|special)\s+edition$""")
        private val KIND = Regex("""(?i)\s+(?:series|saga|trilogy)$""")
        /** "Salt (Sea, Book 2): A Story" */
        private val INSIDE = Regex("""(?i)^([^:()]+?)\s*(\([^()]*\bbook\s+\d+\)):\s+([^()]+)$""")
        private val TAIL = Regex("""\s*\([^()]*\)\s*$""")
        private val PRAISE = Regex("""(?i)\b(?:best-?sell\w*|award|unputdownable|explosive|gripping|thrilling|captivating|breath-?taking|page-turner|must-read|phenomenons?|perfect for fans|winner of|twisty|book club pick|don't want to put|will not want to|soar on|return to the)\b""")

        fun of(raw: String): ShopTitle {
            val t = brackets(raw.replace(INSIDE, "$1: $3 $2"))
            val s = subtitle(t.title)
            val title = s.title.replace(EDITION, "").ifBlank { s.title }
            // "Golden Son: the unputdownable second book": what the shop says about it isn't its name.
            val plain = title.substringBefore(": ").takeIf { it != title && PRAISE.containsMatchIn(title.substringAfter(": ")) } ?: title
            return ShopTitle(plain, t.series ?: s.series, if (t.series != null) t.part else s.part)
        }

        /** "The Second Tale: Saga Book 2" and "The Second Tale: Book Two of the Saga". */
        private fun subtitle(raw: String): ShopTitle {
            val bare = raw.replace(TAIL, "").ifBlank { raw }
            val (title, name, n) = AFTER.find(bare)?.groupValues?.let { Triple(it[1], it[2], it[3]) }
                ?: BEFORE.find(bare)?.groupValues?.let { Triple(it[1], it[3], it[2]) }
                ?: FIRST.find(bare)?.groupValues?.let { Triple(it[1], raw.drop(bare.length).trim(' ', '(', ')').ifEmpty { it[1] }, "1") } ?: return ShopTitle(raw)
            val series = name.trim().trimEnd(',', '-', '–', '—').trim().replace(KIND, "").replace(Regex("^(?i)the "), "")
            if (BookText.plain(series).let { it.isEmpty() || it in NOT_SERIES }) return ShopTitle(raw)
            return ShopTitle(title.trim(), series, number(n))
        }

        private fun number(s: String): String? = s.lowercase().let { n -> WORDS.indexOf(n).takeIf { it >= 0 }?.let { "${it + 1}" } ?: n.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) "${it.toInt()}" else n } }

        private fun brackets(raw: String): ShopTitle {
            val m = SERIES.find(raw) ?: return ShopTitle(raw)
            // "(Part of 2)" and "(Books 1-3)" name no place in a series.
            val name = m.groupValues[1].trim().trimEnd(',', ':', '-').trim()
            val title = raw.substring(0, m.range.first).trim().trimEnd(':').trim()
            if (title.isEmpty() || BookText.plain(name) in NOT_SERIES || Regex("""(?i)\bbooks\b|\d\s*[-–]$""").containsMatchIn(name)) return ShopTitle(raw)
            // A publisher's own row of old books isn't a series.
            if (BookText.plain(name) in IMPRINTS) return ShopTitle(title)
            return ShopTitle(title, name, number(m.groupValues[2]))
        }

        private val IMPRINTS = setOf("gateway essentials", "sf masterworks", "s f masterworks", "fantasy masterworks", "penguin classics")
        private val NOT_SERIES = setOf("book", "part", "volume", "vol", "edition", "version", "of", "from", "since", "in")
    }
}

/**
 * Finds a book in Open Library, a free catalogue anyone may ask. Its answers are only taken when
 * title and author fit: a wrong book's pages are worse than none.
 */
object Catalogue {
    const val FIELDS = "key,title,subtitle,author_name,author_alternative_name,first_publish_year,number_of_pages_median,cover_i,edition_count,subject,series_name,series_position"

    fun cover(id: Long) = "https://covers.openlibrary.org/b/id/$id-L.jpg?default=false"

    /** What a writer can be known by: the last name, and the whole name with the words in any order ("Liu Cixin", "Cixin Liu"). */
    private fun names(author: String): List<String> =
        listOf(BookText.surname(author), BookText.plain(author).split(' ').sorted().joinToString(" ")).filter { it.isNotEmpty() }

    /** The description on a book's own page there. */
    fun about(page: String): String? {
        val d = Json.parseToJsonElement(page) as? JsonObject ?: return null
        val text = (d["description"] as? JsonObject)?.text("value") ?: d.text("description") ?: return null
        // Readers add where they copied it from, and links to other editions.
        return HtmlText.toMarkdown(text).substringBefore("\n----").substringBefore("([source]").substringBefore("\n[1]:").trim().take(4_000).ifEmpty { null }
    }

    /** The books in an answer, with the other names their authors go by. */
    class Hit(val book: FoundBookDetails, val names: Set<String>, /** The title without the subtitle, where the catalogue keeps them apart. */ val bare: String)

    private fun JsonObject.text(name: String) = first(name)?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.first(name: String): JsonPrimitive? = when (val e: JsonElement? = this[name]) { is JsonArray -> e.firstOrNull() as? JsonPrimitive; is JsonPrimitive -> e; else -> null }
    private fun JsonObject.all(name: String): List<String> = (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }

    fun hits(answer: String): List<Hit> {
        val docs = (Json.parseToJsonElement(answer) as? JsonObject)?.get("docs") as? JsonArray ?: return emptyList()
        return docs.filterIsInstance<JsonObject>().mapNotNull { d ->
            val title = d.text("title") ?: return@mapNotNull null
            val sub = d.text("subtitle")
            val authors = d.all("author_name").distinctBy(BookText::plain)
            Hit(
                FoundBookDetails(
                    if (sub == null || ':' in title) title else "$title: $sub", authors.take(3).joinToString(", "), d.text("first_publish_year"), d.first("number_of_pages_median")?.intOrNull?.takeIf { it in 8..5000 },
                    genres(d.all("subject")), d.text("series_name"), d.first("series_position")?.let { p -> p.doubleOrNull?.let { if (it % 1.0 == 0.0) "${it.toInt()}" else "$it" } },
                    null, d.first("cover_i")?.longOrNull?.takeIf { it > 0 }, d.first("edition_count")?.intOrNull ?: 0, d.text("key")?.takeIf { it.startsWith("/works/") },
                ),
                (authors + d.all("author_alternative_name")).flatMap(::names).toSet(), title,
            )
        }
    }

    /**
     * How well a book fits, 0 for not at all. Ours may have a subtitle more. Theirs may not:
     * "Saga" isn't "Saga: The Second Tale".
     */
    private fun fit(title: String, h: Hit): Int {
        val mine = Goodreads.Title(ShopTitle.of(title).title)
        val theirs = Goodreads.Title(h.bare)
        if (BOXED.containsMatchIn(h.book.title) && !BOXED.containsMatchIn(title)) return 0
        val fit = maxOf(Goodreads.fit(mine, "", theirs), if (h.bare == h.book.title) 0 else Goodreads.fit(mine, "", Goodreads.Title(h.book.title)).let { if (it == 1) 0 else it })
        return if (fit >= 2 || fit == 1 && theirs.rest.isEmpty()) fit else 0
    }
    private fun fits(title: String, h: Hit) = fit(title, h) > 0

    private val BOXED = Regex("""(?i)\b(box(ed)? set|collection set|books? \d+\s*(-|–|to)\s*\d+|\d+ books? (set|collection)|trilogy set|summary|study guide|sparknotes|cliffs ?notes|workbook)\b""")

    /** The ways a title may be written in the catalogue. */
    private fun titles(raw: String): List<String> {
        val t = ShopTitle.of(raw).title.replace(Regex("""\s*[(\[][^()\[\]]*[)\]]\s*$"""), "").trim()
        val parts = t.split(Regex(""":\s+|\s+[-–—]\s+""")).map { it.trim() }.filter { it.length > 2 }
        return (listOf(t) + parts.take(2)).filter { it.isNotBlank() }.distinctBy(BookText::plain)
    }

    /**
     * Looks a book up, with [ask] fetching an answer for the search words it's given. [known] are the
     * authors of your other books (see [BookText.plain]). [now] is when.
     */
    fun look(w: LookFor, known: Set<String>, now: Long, ask: (Map<String, String>) -> String): LookedUp {
        fun search(vararg by: Pair<String, String>) = hits(ask(mapOf(*by)))
        val names = BookText.authors(w.author).flatMap(::names).toSet()
        val hints = " " + BookText.plain(w.hints) + " "
        fun named(h: Hit) = h.book.author.split(", ").any { a -> BookText.plain(a).let { it.length > 4 && " $it " in hints } }
        fun best(l: List<Hit>) = l.maxWithOrNull(compareBy({ fit(w.title, it) }, { it.book.pages != null }, { it.book.editions }))
        // One edition's number says it all, unless the file only mentions another book's.
        for (isbn in w.isbns.distinct().take(3)) {
            val h = search("isbn" to isbn).firstOrNull { fits(w.title, it) && (names.isEmpty() || it.names.any { n -> n in names }) || named(it) } ?: continue
            return LookedUp(now, h.book)
        }
        if (names.isNotEmpty()) {
            val author = BookText.authors(w.author).first()
            val found = ArrayList<Hit>()
            fun take(l: List<Hit>): Hit? { found += l.filter { h -> fits(w.title, h) && h.names.any { it in names } }; return best(found)?.takeIf { fit(w.title, it) >= 2 } }
            for (t in titles(w.title)) take(search("title" to t, "author" to author))?.let { return LookedUp(now, it.book) }
            if (found.isEmpty()) take(search("q" to titles(w.title).first() + " " + author))
            // Only the part before the colon fits: it's the book, or all of a series in one. Then the pages aren't this book's.
            return LookedUp(now, best(found)?.book?.let { if ((it.pages ?: 0) > 1100) it.copy(pages = null) else it })
        }
        for (t in titles(w.title)) {
            val found = search("title" to t).filter { h -> h.book.author.isNotBlank() && fits(w.title, h) }
            if (found.isEmpty()) continue
            val by = found.groupBy { BookText.plain(it.book.author.substringBefore(',')) }.mapValues { (_, l) -> best(l)!! }
            // Its folder or its first pages name the author, or it's one you read.
            by.values.filter(::named).let { if (it.size == 1) return LookedUp(now, it[0].book) }
            by.filterKeys { it in known }.values.let { if (it.size == 1) return LookedUp(now, it.first().book) }
            // One that came out twenty times and more, when the others of that name hardly did.
            val famous = by.values.sortedByDescending { it.book.editions }
            if (famous[0].book.editions >= 20 && famous.drop(1).all { it.book.editions * 10 <= famous[0].book.editions }) return LookedUp(now, famous[0].book)
            if (by.size == 1 && BookText.plain(t).split(' ').size >= 3) return LookedUp(now, by.values.first().book)
            return LookedUp(now, maybe = famous.map { it.book }.take(4))
        }
        return LookedUp(now)
    }

    /** Which of the words readers put on a book are genres. The rest is "award:nebula" and "large type books". */
    fun genres(subjects: List<String>): List<String> {
        val words = subjects.flatMap { it.removePrefix("genre:").split(',', '/', ';').flatMap { p -> p.split("--") } }.map(BookText::plain)
        fun most(known: Map<String, String>) = words.mapNotNull(known::get).groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val stories = most(STORIES)
        val facts = most(FACTS)
        // A history has a comic made of it, and a novel is about computers: the most words win.
        val invented = stories.sumOf { it.value } + words.count { it == "fiction" || it.startsWith("nyt") && "fiction" in it && "nonfiction" !in it }
        val real = facts.sumOf { it.value } + words.count { "nonfiction" in it || it == "non fiction" } * 2
        return (if (invented >= real) stories else facts).map { it.key }.take(3)
    }

    private fun map(vararg all: String): Map<String, String> = all.flatMap { l -> val (label, words) = l.split(": "); words.split(", ").map { it to label } }.toMap()

    private val STORIES = map(
        "Science fiction: science fiction, sci fi, american science fiction, english science fiction, hard science fiction, hard sci fi, science fiction and fantasy", "Space opera: space opera, space warfare",
        "Dystopia: dystopian, dystopias, dystopian fiction, dystopia", "Cyberpunk: cyberpunk", "Fantasy: fantasy, fantasy fiction, epic fantasy, epic, high fantasy, urban fantasy, fantasy fiction american, dark fantasy, magic",
        "Horror: horror, horror fiction, horror tales, horror stories, ghost stories", "Mystery: mystery, mystery fiction, detective and mystery stories, mystery and detective, detective fiction",
        "Thriller: thriller, thrillers, suspense, suspense fiction, spy stories, thriller fiction", "Crime: crime, crime fiction, noir fiction", "Romance: romance, love stories, romance fiction, contemporary romance",
        "Historical fiction: historical fiction, historical, fiction historical", "Adventure: adventure, adventure stories, action and adventure, adventure and adventurers, sea stories", "War stories: war stories, war fiction, military fiction, war and military",
        "Short stories: short stories, short stories american, short stories english", "Humour: humorous stories, humorous fiction, humorous, satire", "Comics: comics and graphic novels, graphic novels, comic books strips, comic books strips etc, comics",
        "Classics: classics, classic literature, classic fiction", "Poetry: poetry",
    )
    private val FACTS = map(
        "Biography: biography, personal memoirs, autobiography, biography and autobiography, memoir, memoirs, autobiographies", "History: history, military history, world history", "Philosophy: philosophy, ethics, stoicism", "Psychology: psychology, cognitive psychology, social psychology",
        "Science: science, physics, biology, astronomy, cosmology, evolution, mathematics, neuroscience", "Business: business, business and economics, management, leadership, entrepreneurship, marketing, success in business",
        "Economics: economics, finance, capitalism, investments", "Politics: politics and government, political science, international relations", "Self-help: self help, self improvement, personal growth, self actualization psychology, habit, success",
        "Health: health, health and fitness, medicine, nutrition", "Food: cooking, cookbooks, cookery, food", "Travel: travel, voyages and travels", "Religion: religion, christianity, buddhism, spirituality",
        "Computers: computers, computer science, computer programming, programming, software engineering, python computer program language, computer software", "Artificial intelligence: artificial intelligence, machine learning", "Technology: technology, engineering, technological innovations",
        "Nature: nature, animals, natural history, environment", "Sport: sports, sports and recreation, running", "Art: art, design, photography, music, architecture", "True crime: true crime", "Education: education, study aids", "Society: social science, sociology, culture",
    )
}
