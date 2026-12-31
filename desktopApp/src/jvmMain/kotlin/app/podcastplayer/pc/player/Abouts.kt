package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.ParsedEpisode
import app.podcastplayer.core.insights.EpisodeAbout
import app.podcastplayer.core.pc.PcFiles
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/** A line or two on what episodes are about, from their show notes, for the lists. Kept, so that they're there at once. */
object Abouts {
    private val file: File get() = File(AppFiles.dir, "abouts.json")
    private val format = MapSerializer(String.serializer(), String.serializer())
    private val _known by lazy { MutableStateFlow(AppFiles.read(file) { PcFiles.json.decodeFromString(format, it) } ?: emptyMap()) }
    val known: StateFlow<Map<String, String>> get() = _known

    /** Takes them from a feed that was just read: of its [newest], and of any that are in [upNext]. */
    fun learn(feedUrl: String, episodes: List<ParsedEpisode>, newest: Int, upNext: Set<String>) {
        val new = HashMap<String, String>()
        episodes.sortedByDescending { it.publishedAtMillis ?: 0 }.forEachIndexed { i, e ->
            val key = PcFiles.key(feedUrl, e.guid)
            if (i < newest || key in upNext) EpisodeAbout.of(null, e.showNotesHtml?.take(EpisodeAbout.NOTES))?.let { new[key] = it }
        }
        add(new)
    }

    @Synchronized
    private fun add(new: Map<String, String>) {
        val was = _known.value
        if (new.all { was[it.key] == it.value }) return
        // The latest at the end, and not more than there's use for.
        _known.value = ((was - new.keys) + new).entries.toList().takeLast(MOST).associate { it.toPair() }
        AppFiles.writeAtomic(file, PcFiles.json.encodeToString(format, _known.value))
    }

    private const val MOST = 4_000
}
