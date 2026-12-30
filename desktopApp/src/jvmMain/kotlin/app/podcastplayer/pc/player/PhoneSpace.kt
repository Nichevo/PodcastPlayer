package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.sync.PhoneStorage
import app.podcastplayer.pc.AppFiles
import app.podcastplayer.pc.Dropbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** What the app takes on the phone, as the phone last told it. */
object PhoneSpace {
    private val file get() = File(AppFiles.dir, "phone-storage.json")
    private val _state = MutableStateFlow(PhoneStorage.parse(runCatching { file.readText() }.getOrNull()))
    val state: StateFlow<PhoneStorage?> = _state

    fun sync(dropbox: Dropbox) {
        val text = dropbox.readText(PhoneStorage.FILE) ?: return
        val now = PhoneStorage.parse(text) ?: return
        if (now == _state.value) return
        AppFiles.writeAtomic(file, text)
        _state.value = now
    }

    // As the phone says it.
    fun size(b: Long): String = when {
        b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "${b / (1L shl 20)} MB"
        b > 0 -> "${b / 1024} KB"
        else -> "0 MB"
    }
}

/** Podcasts, audiobooks and music on the phone, and every show with what it takes. */
@Composable
internal fun PhoneSpaceDialog(s: PhoneStorage, onClose: () -> Unit) {
    val colors = seriesColors()
    fun count(n: Int, one: String) = if (n == 1) "1 $one" else "${"%,d".format(n)} ${one}s"
    val parts = listOfNotNull(
        Triple("Podcasts", s.podcasts, colors[0]) to count(s.episodes, "episode"),
        Triple("Audiobooks", s.books, colors[1]) to count(s.bookCount, "book"),
        Triple("Music", s.music, colors[2]) to count(s.songCount, "song"),
        if (s.other > 0) Triple("Everything else", s.other, Color(0xFF8A8799)) to "speech models, transcripts, pictures" else null,
    )
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose, title = { Text("Space on the phone") },
        text = {
            Column(Modifier.width(520.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${PhoneSpace.size(s.used)} used", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    if (s.free > 0) Text("${PhoneSpace.size(s.free)} free of ${PhoneSpace.size(s.size)}", color = Quiet, fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(Soft), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    parts.forEach { (p, _) -> (p.second.toFloat() / s.used.coerceAtLeast(1)).let { f -> if (f > 0.003f) Box(Modifier.weight(f).fillMaxSize().background(p.third)) } }
                }
                parts.forEach { (p, about) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(p.third))
                        Text(p.first, Modifier.padding(start = 10.dp), fontSize = 14.sp)
                        Text(about, Modifier.weight(1f).padding(horizontal = 8.dp), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(PhoneSpace.size(p.second), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (s.podcastCap > 0) Text("Podcasts may take ${PhoneSpace.size(s.podcastCap)}, set on the phone.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                if (s.shows.isNotEmpty()) {
                    Text("Shows taking the most", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                    val most = s.shows.first().bytes.coerceAtLeast(1)
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(end = 6.dp)) {
                        s.shows.forEach { show ->
                            Column(Modifier.padding(vertical = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(show.title.ifBlank { "A show you left" }, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(count(show.episodes, "episode"), Modifier.padding(horizontal = 10.dp), color = Quiet, fontSize = 12.sp)
                                    Text(PhoneSpace.size(show.bytes), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                                Box(Modifier.padding(top = 3.dp).fillMaxWidth((show.bytes.toFloat() / most).coerceIn(0.01f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors[0]))
                            }
                        }
                    }
                }
                Text("As the phone said ${ago(s.writtenAt)}.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
internal fun PhoneIcon(color: Color) = Canvas(Modifier.size(16.dp)) {
    val w = size.width
    val line = w * 0.1f
    drawRoundRect(color, Offset(w * 0.24f, line / 2), Size(w * 0.52f, w - line), CornerRadius(w * 0.1f), style = Stroke(line))
    drawLine(color, Offset(w * 0.43f, w * 0.8f), Offset(w * 0.57f, w * 0.8f), line)
}
