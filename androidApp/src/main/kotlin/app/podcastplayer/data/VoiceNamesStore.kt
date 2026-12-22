package app.podcastplayer.data

import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.audio.EpisodeClues
import app.podcastplayer.core.audio.EpisodeVoices
import app.podcastplayer.core.audio.NamedVoices
import app.podcastplayer.core.audio.VoiceBook
import app.podcastplayer.core.audio.VoiceNaming
import app.podcastplayer.core.audio.VoiceSummary
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.pc.PcPerson
import app.podcastplayer.core.sync.PlayerSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Who the voices are: a [VoiceBook] per show (its hosts, known again by voice in every episode)
 * and what's known about single episodes. Kept in the app's files; shared only with the
 * listener's own PC, through PhoneSync.
 */
class VoiceNamesStore(private val repo: Repository, private val filesDir: File) {
    private val lock = Mutex()
    private val _version = MutableStateFlow(0)
    /** Goes up when a name changes, so screens name the voices again. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun bookFile(podcastId: Long) = File(File(filesDir, "voice-books").apply { mkdirs() }, "$podcastId.json")
    private fun episodeFile(id: Long) = File(File(filesDir, "episode-voices").apply { mkdirs() }, "$id.json")

    private fun book(podcastId: Long): VoiceBook = VoiceBook.parse(bookFile(podcastId).takeIf { it.exists() }?.readText()) ?: VoiceBook()
    private fun episode(id: Long): EpisodeVoices = EpisodeVoices.parse(episodeFile(id).takeIf { it.exists() }?.readText()) ?: EpisodeVoices()

    private fun save(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    /**
     * Names the episode's voices, and lets the show learn its hosts from it. [lines] only when
     * their times match the phone's file.
     */
    suspend fun name(episodeId: Long, summary: VoiceSummary, lines: List<TranscriptSegmentEntity>, ads: List<AdSegment>): NamedVoices = withContext(Dispatchers.IO) {
        lock.withLock {
            val e = repo.db.episodes().get(episodeId) ?: return@withLock NamedVoices(summary)
            val p = repo.db.podcasts().get(e.podcastId) ?: return@withLock NamedVoices(summary)
            val saved = episode(episodeId)
            val tagged = repo.persons(e).filter { VoiceNaming.isName(it.name) }.map { PcPerson(it.name.trim(), it.role?.contains("host", ignoreCase = true) == true) }
            val clues = EpisodeClues(
                podcastTitle = p.title, author = p.author.orEmpty(), title = e.title, notes = HtmlText.toMarkdown(e.showNotes),
                lines = lines.map { it.toModel() }, ads = ads, people = saved.people.orEmpty().ifEmpty { tagged },
            )
            val book = book(p.id)
            val (named, learned) = NamedVoices.resolve(summary, clues, saved, book, PlayerSync.key(p.feedUrl, e.guid), System.currentTimeMillis())
            if (learned != book) save(bookFile(p.id), learned.toJson())
            named
        }
    }

    /** The listener named a voice. */
    suspend fun choose(episodeId: Long, now: NamedVoices, voice: Int, name: String, remember: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            val e = repo.db.episodes().get(episodeId) ?: return@withLock
            val p = repo.db.podcasts().get(e.podcastId) ?: return@withLock
            val book = book(p.id)
            val (saved, learned) = NamedVoices.choose(
                now, voice, name, remember, episode(episodeId), book, PlayerSync.key(p.feedUrl, e.guid), System.currentTimeMillis(),
            )
            save(episodeFile(episodeId), saved.toJson())
            if (learned != book) save(bookFile(p.id), learned.toJson())
        }
        _version.update { it + 1 }
    }

    fun people(episodeId: Long): List<PcPerson>? = episode(episodeId).people

    /** Who the PC's model says is in the episode. */
    suspend fun savePeople(episodeId: Long, people: List<PcPerson>) {
        lock.withLock { save(episodeFile(episodeId), episode(episodeId).copy(people = people).toJson()) }
        _version.update { it + 1 }
    }

    /**
     * Takes in what the PC knows ([theirs], by feed address) and returns everything the phone
     * knows now, for the PC.
     */
    suspend fun exchange(theirs: Map<String, VoiceBook>, shows: List<PodcastEntity>): Map<String, VoiceBook> = withContext(Dispatchers.IO) {
        var changed = false
        val all = lock.withLock {
            shows.sortedBy { it.feedUrl }.mapNotNull { p ->
                val mine = book(p.id)
                val both = theirs[p.feedUrl]?.let { mine.mergedWith(it) } ?: mine
                if (both != mine) { save(bookFile(p.id), both.toJson()); changed = true }
                (p.feedUrl to both).takeIf { both != VoiceBook() }
            }.toMap()
        }
        if (changed) _version.update { it + 1 }
        all
    }

    fun forgetShow(podcastId: Long) { bookFile(podcastId).delete() }
    fun forgetEpisodes(ids: Collection<Long>) = ids.forEach { episodeFile(it).delete() }
}
