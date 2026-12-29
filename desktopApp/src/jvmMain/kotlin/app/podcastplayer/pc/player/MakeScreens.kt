package app.podcastplayer.pc.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.LibraryBook
import app.podcastplayer.core.reader.SpokenChapter
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Ffmpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.concurrent.thread

private val Red = Color(0xFFB3261E)

/** Plays the few seconds of each voice that come with the app. */
class Samples {
    var playing by mutableStateOf<Reader?>(null)
        private set
    private var clip: Clip? = null
    private var asked = 0

    @Synchronized fun stop() { asked++; clip?.close(); clip = null; playing = null }

    fun play(r: Reader) {
        stop()
        val mine = synchronized(this) { playing = r; ++asked }
        thread(isDaemon = true, name = "voice-sample") {
            val wav = File(AppFiles.work, "sample-${r.name}.wav")
            runCatching {
                if (!wav.exists()) {
                    val from = File(AppFiles.work, "sample-${r.name}.m4a")
                    Samples::class.java.getResourceAsStream("/${r.sample}")!!.use { from.writeBytes(it.readBytes()) }
                    val p = ProcessBuilder(Ffmpeg.tool("ffmpeg"), "-nostdin", "-v", "error", "-y", "-i", from.path, "-ar", "48000", "-ac", "2", "-c:a", "pcm_s16le", wav.path).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                    if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroyForcibly()
                    from.delete()
                }
                val c = AudioSystem.getClip()
                AudioSystem.getAudioInputStream(wav).use { c.open(it) }
                synchronized(this) { if (mine != asked) { c.close(); return@thread }; clip = c; c.start() }
                Thread.sleep(c.microsecondLength / 1000 + 200)
            }
            synchronized(this) { if (mine == asked) stop() }
        }
    }
}

private fun time(minutes: Long): String = when {
    minutes < 1 -> "less than a minute"
    minutes < 60 -> if (minutes == 1L) "about a minute" else "about $minutes minutes"
    else -> "about ${minutes / 60} h" + if (minutes < 600 && minutes % 60 >= 5) " ${minutes % 60 / 5 * 5} min" else ""
}

/** Before an audiobook is made: whose voice, and which chapters. In the place of the book's pane. */
@Composable
fun MakeAudiobook(maker: BookMaker, shelves: Shelves, b: LibraryBook, onClose: () -> Unit) {
    var chapters by remember { mutableStateOf<List<SpokenChapter>?>(null) }
    var problem by remember { mutableStateOf(BookMaker.cant(b)) }
    var ticked by remember { mutableStateOf(emptySet<Int>()) }
    val samples = remember { Samples() }
    val prefs by Prefs.flow.collectAsState()
    DisposableEffect(Unit) { onDispose { samples.stop() } }
    LaunchedEffect(b.id) {
        if (problem == null) withContext(Dispatchers.IO) {
            runCatching {
                val file = b.readable?.let(shelves::file)?.takeIf { it.exists() } ?: throw java.io.IOException("Its file isn't there now.")
                BookMaker.chapters(file)
            }
        }.onSuccess { l -> chapters = l; ticked = l.indices.filter { l[it].read }.toSet().ifEmpty { l.indices.toSet() } }.onFailure { problem = it.message ?: "The book can't be opened." }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Make an audiobook", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Text("✕", color = Quiet, modifier = Modifier.clickable(onClick = onClose).padding(4.dp))
        }
        Text(b.title, color = Quiet, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        problem?.let { Text(it, color = Red, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp)); return@Column }

        Text("Voice", color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
        Reader.entries.forEach { r ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { Prefs.change { it.copy(bookReader = r) } }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(prefs.bookReader == r, onClick = { Prefs.change { it.copy(bookReader = r) } })
                Text(r.label, fontSize = 13.sp, modifier = Modifier.width(70.dp))
                Text(r.from, color = Quiet, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { if (samples.playing == r) samples.stop() else samples.play(r) }) { Text(if (samples.playing == r) "Stop" else "Listen", fontSize = 12.sp) }
            }
        }

        val all = chapters
        if (all == null) { Text("Reading the book", color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp)); return@Column }
        val chosen = all.filterIndexed { i, _ -> i in ticked }
        Text(time((chosen.sumOf { it.letters } / BookMaker.PACE / 60).toLong()).replaceFirstChar { it.uppercase() } + " of listening.${if (VoiceKit.ready) "" else " The voice is fetched the first time: 360 MB."}", fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 12.dp))
        Button(
            onClick = { samples.stop(); maker.add(b, prefs.bookReader, chosen, shelves.covers(b, small = false).firstOrNull { it.exists() }); onClose() },
            enabled = chosen.isNotEmpty(), modifier = Modifier.padding(top = 8.dp),
        ) { Text("Make it") }
        Text("It's made on this PC, with half of its processor, and goes on after a restart. You'll find it on the Audiobooks page when it's done.", color = Quiet, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))

        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Chapters, ${chosen.size} of ${all.size}", color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(if (ticked.size == all.size) "None" else "All", color = Accent, fontSize = 12.sp, modifier = Modifier.clickable { ticked = if (ticked.size == all.size) emptySet() else all.indices.toSet() }.padding(4.dp))
        }
        all.forEachIndexed { i, c ->
            Row(Modifier.fillMaxWidth().clickable { ticked = if (i in ticked) ticked - i else ticked + i }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Tick(i in ticked)
                Text(c.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).weight(1f))
                Text("${maxOf((c.letters / BookMaker.PACE / 60).toInt(), 1)} min", color = Quiet, fontSize = 11.sp)
            }
        }
    }
}

/** How far an audiobook is, with its buttons. */
@Composable
fun MakingLine(maker: BookMaker, m: Making, modifier: Modifier = Modifier, title: Boolean = true) = Column(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Soft).padding(horizontal = 12.dp, vertical = 6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (title) Text("Making an audiobook of ${m.job.title}", fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.problem ?: listOfNotNull(m.step, m.left?.let { time(it / 60_000) + " left" }).joinToString(", "), color = if (m.problem != null) Red else Quiet, fontSize = 12.sp, lineHeight = 16.sp)
        }
        TextButton(onClick = { maker.pause(m.job.key, !m.job.paused && m.problem == null) }) { Text(if (m.problem != null) "Try again" else if (m.job.paused) "Go on" else "Pause", fontSize = 12.sp) }
        // Hours of work: not gone with one stray click.
        var sure by remember(m.job.key) { mutableStateOf(false) }
        TextButton(onClick = { if (sure) maker.drop(m.job.key) else sure = true }) { Text(if (sure) "Really cancel" else "Cancel", color = if (sure) Red else Accent, fontSize = 12.sp) }
    }
    if (m.far > 0 && m.problem == null) LinearProgressIndicator(progress = { m.far.toFloat() }, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
}

/** All that are being made, on the pages with books. */
@Composable
fun MakingLines(maker: BookMaker) {
    val list by maker.list.collectAsState()
    val finished by maker.finished.collectAsState()
    list.forEach { MakingLine(maker, it, Modifier.padding(top = 8.dp)) }
    finished?.let { t ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(Soft).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The audiobook of $t is ready. It's on the Audiobooks page.", color = Indigo, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("✕", color = Quiet, modifier = Modifier.clickable { maker.finished.value = null }.padding(4.dp))
        }
    }
}
