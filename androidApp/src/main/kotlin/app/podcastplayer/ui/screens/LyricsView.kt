package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.music.Lrc
import app.podcastplayer.core.music.Lyrics

/** A song's words: the line that's sung stands out, and the list moves along. A tap on a line goes there. */
@Composable
internal fun LyricsView(words: Lyrics?, loading: Boolean, positionMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    if (words == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (!loading) Text(
                "No lyrics for this song yet. The PC looks for them, and they come over when it's in reach.",
                style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    val lines = words.lines
    val list = rememberLazyListState()
    // The player's place is up to half a second old.
    val at = Lrc.at(lines, positionMs + 250)
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var touched by remember(words) { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { if (dragged) touched = Long.MAX_VALUE else if (touched != 0L) touched = System.currentTimeMillis() }
    LaunchedEffect(words) { list.scrollToItem(0) }
    LaunchedEffect(words, at) {
        // Reading on ahead isn't disturbed.
        if (at < 0 || touched == Long.MAX_VALUE || System.currentTimeMillis() - touched < 5_000) return@LaunchedEffect
        val third = -list.layoutInfo.viewportSize.height / 3
        if (list.layoutInfo.visibleItemsInfo.any { it.index == at }) list.animateScrollToItem(at, third) else list.scrollToItem(at, third)
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
        itemsIndexed(lines) { i, l ->
            val now = i == at
            Text(
                l.text, fontSize = if (now) 22.sp else 18.sp, lineHeight = if (now) 29.sp else 25.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                color = when { now -> scheme.primary; i < at -> scheme.onSurfaceVariant.copy(alpha = 0.5f); words.timed -> scheme.onSurfaceVariant; else -> scheme.onSurface },
                modifier = Modifier.fillMaxWidth()
                    .then(l.atMs?.let { ms -> Modifier.clickable(onClickLabel = "Go to this line") { touched = 0; onSeek(ms) } } ?: Modifier)
                    .padding(vertical = if (words.timed) 7.dp else 2.dp),
            )
        }
    }
}
