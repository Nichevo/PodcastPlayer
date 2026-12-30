package app.podcastplayer.core.music

import app.podcastplayer.core.books.BookText

/** The big groups that the many genres in music files come under. */
enum class GenreFamily(val label: String) {
    ROCK("Rock"), POP("Pop"), METAL("Metal"), COUNTRY("Country & folk"), JAZZ("Jazz & blues"), SOUL("Soul, R&B & funk"), HIPHOP("Hip hop"),
    ELECTRONIC("Electronic & dance"), CLASSICAL("Classical"), SCREEN("Films, games & shows"), WORLD("World & reggae"), CALM("Calm & new age"),
    GOSPEL("Gospel & Christian"), CHILDREN("Children"), CHRISTMAS("Christmas"), SPOKEN("Spoken & comedy"), OTHER("Other");

    /** What it's ticked by in the filters. No genre has a name like it. */
    val key: String get() = "~" + name.lowercase()

    companion object { fun of(key: String): GenreFamily? = entries.firstOrNull { it.key == key } }
}

/** A big group with the genres that are in it, the largest first. */
data class GenreGroup(/** Null for songs without a genre. */ val family: GenreFamily?, val songs: List<Song>, val genres: List<SongGroup>) {
    /** Where there's only one genre in it, that's its name. */
    val label: String get() = genres.singleOrNull()?.name ?: family?.label ?: "No genre"
    val key: String get() = family?.key ?: SongRule.NONE
}

object Genres {
    private val MARKS = Regex("""[;,/|\\\u0000]""")
    /** One genre, though it's written with a slash. */
    private val WHOLE = Regex("""(?i)singer\s*/\s*songwriter""")

    /** A file's genre can be several in one: "Pop, Rock", "Alternative / Indie Rock". */
    fun split(tag: String): List<String> = WHOLE.replace(tag, "Singer-Songwriter").split(MARKS)
        .map { it.trim().removePrefix("&").trim() }.filter { BookText.plain(it).isNotEmpty() }.distinctBy { BookText.plain(it) }

    /** "Pop-Rock" and "Pop Rock" are one genre. */
    fun plain(genre: String): String = BookText.plain(genre)

    /** A genre that's called what its group is called: songs that say no more than "Rock". */
    fun general(genre: String, family: GenreFamily): Boolean = plain(genre).let { it == plain(family.label) || it in GENERAL[family].orEmpty() }

    /** What a genre is called among the others of its group. */
    fun label(genre: String, family: GenreFamily): String = if (family != GenreFamily.OTHER && general(genre, family)) "Just \"$genre\"" else genre

    fun family(genre: String): GenreFamily = find(plain(genre))

    private fun find(p: String): GenreFamily {
        PHRASES.firstOrNull { (words, _) -> " $p ".contains(" $words ") }?.let { return it.second }
        val words = p.split(' ')
        // What it is comes last, what kind of it before: folk rock is rock, country folk is folk.
        for (w in words.asReversed()) {
            WORDS[w]?.let { return it }
            ENDINGS.firstOrNull { (end, _) -> w.length > end.length && w.endsWith(end) }?.let { return it.second }
        }
        return GenreFamily.OTHER
    }

    /** The big groups, the largest first, with "Other" and the songs without a genre at the end. A song can be in several. */
    fun groups(songs: List<Song>): List<GenreGroup> {
        val all = Songs.genres(songs)
        return all.filter { it.name.isNotBlank() }.groupBy { family(it.name) }.map { (f, list) ->
            GenreGroup(f, Songs.byArtist(list.flatMap { it.songs }.distinctBy { it.id }), list.sortedWith(compareBy({ -it.songs.size }, { it.name.lowercase() })))
        }.sortedWith(compareBy({ it.family == GenreFamily.OTHER }, { -it.songs.size }, { it.label })) + all.filter { it.name.isBlank() }.map { GenreGroup(null, it.songs, emptyList()) }
    }

    private val GENERAL = mapOf(
        GenreFamily.CLASSICAL to setOf("klassiek", "klassik", "classique", "classical music"), GenreFamily.HIPHOP to setOf("hiphop"), GenreFamily.POP to setOf("pop music"), GenreFamily.ROCK to setOf("rock music"),
        GenreFamily.CHRISTMAS to setOf("kerst", "xmas", "holiday"), GenreFamily.CHILDREN to setOf("childrens", "childrens music", "kids"),
    )

    /** Where the last word would mislead, or says nothing. The first that's in the genre counts. */
    private val PHRASES: List<Pair<String, GenreFamily>> = listOf(
        GenreFamily.CHRISTMAS to "christmas|xmas|holiday|kerst|kerstmis|weihnachten",
        GenreFamily.CHILDREN to "children|childrens|kids|nursery|lullaby|lullabies|kinder|kinderliedjes",
        GenreFamily.SCREEN to "soundtrack|soundtracks|original score|film|films|movie|movies|game|games|video game|musical|musicals|show tunes|broadway|theatre|theater|tv|television|anime|disney|ost",
        GenreFamily.SPOKEN to "comedy|spoken|spoken word|speech|audiobook|podcast|humour|humor",
        GenreFamily.GOSPEL to "gospel|christian|worship|religious|ccm|praise",
        GenreFamily.ELECTRONIC to "drum and bass|drum n bass|trip hop|new beat|italo disco|big beat|electro swing|hard dance|uk garage",
        GenreFamily.HIPHOP to "hip hop",
        GenreFamily.SOUL to "r and b|rnb|rhythm and blues|neo soul|new jack swing",
        GenreFamily.ROCK to "rock and roll|rock n roll|new wave|new romantic|no wave|post punk|alternative and punk|rockabilly",
        GenreFamily.COUNTRY to "singer songwriter|americana",
        GenreFamily.CALM to "new age|easy listening",
        GenreFamily.WORLD to "bossa nova|afro beat",
        GenreFamily.POP to "adult contemporary|top 40|charts",
    ).flatMap { (f, words) -> words.split('|').map { it to f } }

    private val WORDS: Map<String, GenreFamily> = listOf(
        GenreFamily.ROCK to "rock alternative indie punk grunge emo shoegaze psychedelic prog progressive hardcore garage ska britpop",
        GenreFamily.POP to "pop vocal ballad ballads oldies schlager",
        GenreFamily.METAL to "metal thrash djent grindcore metalcore deathcore",
        GenreFamily.COUNTRY to "country folk bluegrass acoustic celtic honky traditional songwriter",
        GenreFamily.JAZZ to "jazz blues swing bebop bop fusion ragtime dixieland boogie",
        GenreFamily.SOUL to "soul funk motown disco groove",
        GenreFamily.HIPHOP to "hiphop rap trap grime drill",
        GenreFamily.ELECTRONIC to "electronic electronica electro dance edm house techno trance dubstep dub idm synthwave vaporwave downtempo chillout chill lounge industrial breakbeat jungle club eurodance hardstyle rave",
        GenreFamily.CLASSICAL to "classical classic klassiek klassik classique orchestral orchestra opera baroque symphony chamber choral piano concerto",
        GenreFamily.WORLD to "world reggae dancehall latin latino salsa samba tango flamenco afrobeat afrobeats african reggaeton soca calypso cumbia bachata merengue fado chanson nederlandstalig levenslied international arabic indian bollywood hawaiian polynesian maori pacific",
        GenreFamily.CALM to "ambient meditation relaxation relaxing sleep nature healing",
    ).flatMap { (f, words) -> words.split(' ').map { it to f } }.toMap()

    /** Synthpop, krautrock, nu-metalcore. */
    private val ENDINGS = listOf("pop" to GenreFamily.POP, "rock" to GenreFamily.ROCK, "metal" to GenreFamily.METAL, "metalcore" to GenreFamily.METAL, "punk" to GenreFamily.ROCK, "folk" to GenreFamily.COUNTRY, "jazz" to GenreFamily.JAZZ, "tronica" to GenreFamily.ELECTRONIC, "step" to GenreFamily.ELECTRONIC, "wave" to GenreFamily.ELECTRONIC)
}
