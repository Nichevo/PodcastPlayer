package app.podcastplayer.pc.player

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One video on the Videos page, as a grid card or a list row. */
class VideoCard(
    val key: String,
    val thumb: String?,
    val title: String,
    /** Channel or show, and date. */
    val line: String,
    /** Saved, watched, looking… */
    val status: String?,
    val durationMs: Long?,
    /** How far through, 0..1. */
    val progress: Float?,
    val highlighted: Boolean = false,
    /** Saving the video: how far (0..1). */
    val saving: Float? = null,
    val onClick: () -> Unit,
    /** Buttons under the card (and in its right-click menu). */
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
)

/** YouTube's own thumbnail for a video id. */
fun ytThumb(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

/** The grid/list and thumbnail size switches, for the Videos page header. */
@Composable
fun VideoLayoutSwitch() {
    val prefs by Prefs.flow.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Toggle("Grid", prefs.videoGrid) { Prefs.change { it.copy(videoGrid = true) } }
        Spacer(Modifier.width(4.dp))
        Toggle("List", !prefs.videoGrid) { Prefs.change { it.copy(videoGrid = false) } }
        Spacer(Modifier.width(8.dp))
        Picker(
            "Size: " + sizeLabel(prefs.videoThumbWidth),
            listOf(200, 280, 380, 520).map { it to sizeLabel(it) },
        ) { w -> Prefs.change { it.copy(videoThumbWidth = w) } }
    }
}

private fun sizeLabel(w: Int) = when {
    w <= 200 -> "Small"
    w <= 280 -> "Medium"
    w <= 380 -> "Large"
    else -> "Extra large"
}

@Composable
fun VideoCards(cards: List<VideoCard>) {
    val prefs by Prefs.flow.collectAsState()
    if (prefs.videoGrid) {
        LazyVerticalGrid(
            GridCells.Adaptive(prefs.videoThumbWidth.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(cards, key = { it.key }) { c -> Menu(c) { GridCard(c) } }
        }
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(cards, key = { it.key }) { c -> Menu(c) { ListRow(c, (prefs.videoThumbWidth * 0.6f).coerceIn(120f, 260f).toInt()) } }
        }
    }
}

@Composable
private fun Menu(c: VideoCard, content: @Composable () -> Unit) {
    if (c.actions.isEmpty()) content()
    else ContextMenuArea(items = { c.actions.map { (l, a) -> ContextMenuItem(l, a) } }, content = content)
}

@Composable
private fun GridCard(c: VideoCard) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (c.highlighted) Soft else Color.Transparent)
            .clickable(onClick = c.onClick).padding(6.dp),
    ) {
        Thumb(c, Modifier.fillMaxWidth())
        SavingBar(c)
        Spacer(Modifier.height(8.dp))
        Text(c.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(c.line, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        c.status?.let { Text(it, color = Quiet, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        if (c.actions.isNotEmpty()) Actions(c, shown = 1)
    }
}

@Composable
private fun ListRow(c: VideoCard, thumbWidth: Int) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (c.highlighted) Soft else Color.Transparent)
            .clickable(onClick = c.onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(c, Modifier.width(thumbWidth.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(c.line, color = Quiet, fontSize = 12.sp)
            c.status?.let { Text(it, color = Quiet, fontSize = 12.sp) }
            SavingBar(c)
        }
        Actions(c, shown = 2)
    }
}

/** The first [shown] actions as buttons, the rest under ⋯. */
@Composable
private fun Actions(c: VideoCard, shown: Int) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        c.actions.take(shown).forEach { (l, a) -> TextButton(onClick = a) { Text(l, fontSize = 12.sp) } }
        val rest = c.actions.drop(shown)
        if (rest.isNotEmpty()) Box {
            TextButton(onClick = { open = true }) { Text("⋯ More", fontSize = 12.sp, color = Quiet) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                rest.forEach { (l, a) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; a() }) }
            }
        }
    }
}

@Composable
private fun SavingBar(c: VideoCard) {
    val p = c.saving ?: return
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Accent, trackColor = Soft)
        Text("Saving ${(p * 100).toInt()}%", color = Accent, fontSize = 11.sp)
    }
}

/** A 16:9 thumbnail with the length in the corner and a progress line along the bottom. */
@Composable
private fun Thumb(c: VideoCard, modifier: Modifier) {
    var img by remember(c.thumb) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(c.thumb) { img = c.thumb?.let { Artwork.load(it, wide = true) } }
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Lavender)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        c.durationMs?.takeIf { it > 0 }?.let { d ->
            Text(
                clock(d), color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        c.progress?.takeIf { it > 0f }?.let { p ->
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p.coerceIn(0f, 1f)).height(4.dp).background(Color(0xFFE53935)))
        }
    }
}
