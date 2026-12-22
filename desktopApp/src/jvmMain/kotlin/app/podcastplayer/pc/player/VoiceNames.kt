package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.audio.EpisodeClues
import app.podcastplayer.core.audio.EpisodeVoices
import app.podcastplayer.core.audio.NamedVoices
import app.podcastplayer.core.audio.VoiceBook
import app.podcastplayer.core.audio.VoiceSummary
import app.podcastplayer.core.pc.LlmPass
import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Who the voices are, as on the phone: a [VoiceBook] per show and the names given in single
 * episodes. The books are shared with the phone, so a host named on one is known on the other.
 */
object VoiceNames {
    private val dir get() = File(AppFiles.dir, "voices").apply { mkdirs() }
    private val booksFile get() = File(dir, "books.json")
    private fun episodeFile(key: String) = File(File(dir, "episodes").apply { mkdirs() }, "$key.json")

    private val _version = MutableStateFlow(0)
    /** Goes up when a name changes, so the panes name the voices again. */
    val version: StateFlow<Int> = _version

    private var books: Map<String, VoiceBook>? = null
    private fun books(): Map<String, VoiceBook> =
        books ?: (VoiceBook.parseAll(booksFile.takeIf { it.exists() }?.readText()) ?: emptyMap()).also { books = it }

    private fun save(all: Map<String, VoiceBook>) {
        books = all
        AppFiles.writeAtomic(booksFile, VoiceBook.allToJson(all))
    }

    private fun episode(key: String) = EpisodeVoices.parse(episodeFile(key).takeIf { it.exists() }?.readText()) ?: EpisodeVoices()

    /** Whether [result]'s times fit the copy this PC plays (and measured the voices from). */
    fun timesMatch(key: String, result: PcResult?): Boolean = result != null && result.audioBytes > 0 && Offline.file(key)?.length() == result.audioBytes

    @Synchronized
    fun name(e: SyncEpisode, summary: VoiceSummary, result: PcResult?): NamedVoices {
        val match = timesMatch(e.key, result)
        val clues = EpisodeClues(
            podcastTitle = e.podcastTitle, title = e.title,
            lines = if (match) result?.segments.orEmpty().map { TranscriptSegment(it.startMs, it.endMs, it.text) } else emptyList(),
            ads = if (match) LlmPass.toAdSegments(result?.ads.orEmpty()) else emptyList(),
            people = result?.people.orEmpty().map { if (match) it else it.copy(spoken = emptyList()) },
        )
        val book = books()[e.feedUrl] ?: VoiceBook()
        val (named, learned) = NamedVoices.resolve(summary, clues, episode(e.key), book, e.key, System.currentTimeMillis())
        if (learned != book) save(books() + (e.feedUrl to learned))
        return named
    }

    fun choose(e: SyncEpisode, now: NamedVoices, voice: Int, name: String, remember: Boolean) {
        synchronized(this) {
            val book = books()[e.feedUrl] ?: VoiceBook()
            val (saved, learned) = NamedVoices.choose(now, voice, name, remember, episode(e.key), book, e.key, System.currentTimeMillis())
            AppFiles.writeAtomic(episodeFile(e.key), saved.toJson())
            if (learned != book) save(books() + (e.feedUrl to learned))
        }
        _version.update { it + 1 }
    }

    private var sent: String? = null

    /** Takes in the voices the phone knows, and sends it what this PC knows. */
    fun sync(dropbox: Dropbox) {
        val theirs = VoiceBook.parseAll(dropbox.readText(SyncFiles.PHONE_VOICES)).orEmpty()
        var changed = false
        val mine = synchronized(this) {
            val was = books()
            val all = (was.keys + theirs.keys).sorted().associateWith { feed ->
                val a = was[feed]
                val b = theirs[feed]
                if (a != null && b != null) a.mergedWith(b) else a ?: b!!
            }
            if (all != was) { save(all); changed = true }
            VoiceBook.allToJson(all)
        }
        if (changed) _version.update { it + 1 }
        if (sent == null) sent = dropbox.readText(SyncFiles.PC_VOICES)
        if (mine != sent && (sent != null || books().isNotEmpty())) {
            dropbox.write(SyncFiles.PC_VOICES, mine)
            sent = mine
        }
    }
}

/** The colour of a voice or person, in any order. */
fun personColor(index: Int): Color = VoiceColors[index.mod(VoiceColors.size)]

/** A round badge with the first letter of a name ("2" for "Voice 2"). */
@Composable
fun PersonBadge(label: String, index: Int, size: Dp = 20.dp) {
    val mark = if (label.startsWith("Voice ")) label.removePrefix("Voice ") else label.take(1).uppercase()
    Box(Modifier.size(size).background(personColor(index), CircleShape), contentAlignment = Alignment.Center) {
        Text(mark, color = Color.White, fontSize = if (size > 24.dp) 14.sp else 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/** "Who is this voice?": pick a name or type one. */
@Composable
fun VoiceNameDialog(voices: NamedVoices, voice: Int, onHear: ((Long) -> Unit)?, onName: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var typed by remember(voice) { mutableStateOf("") }
    var keep by remember(voice) { mutableStateOf(true) }
    val now = voices.names[voice]?.name
    val others = voices.names.filterKeys { it != voice }.values.map { it.name }
    val offers = (listOfNotNull(now) + others + voices.suggestions).distinctBy { it.lowercase() }.take(7)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Who is this voice?", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val sample = voices.sample(voice)
                if (onHear != null && sample != null) TextButton(onClick = { onHear(sample) }) { Text("▶ Go to where they talk (${clock(sample)})") }
                offers.forEach { n ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (n == now) Soft else Color(0xFFF7F6FC))
                            .clickable { onName(n, keep) }.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(n, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (n in others) Text("same person", fontSize = 11.sp, color = Quiet)
                    }
                }
                OutlinedTextField(typed, { typed = it }, placeholder = { Text("Type a name") }, singleLine = true, modifier = Modifier.fillMaxWidth().typing())
                Row(Modifier.clickable { keep = !keep }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keep, onCheckedChange = { keep = it })
                    Text("Remember this voice for this podcast", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { TextButton(enabled = typed.isNotBlank(), onClick = { onName(typed, keep) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
