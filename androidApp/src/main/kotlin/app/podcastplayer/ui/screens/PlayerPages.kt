package app.podcastplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.ai.AiAvailability
import app.podcastplayer.core.feed.Chapter
import app.podcastplayer.core.insights.AutoChapters
import app.podcastplayer.core.util.Durations
import app.podcastplayer.data.EpisodeEntity
import app.podcastplayer.data.EpisodeInsightEntity
import app.podcastplayer.data.TranscriptEntity
import app.podcastplayer.data.TranscriptStatus
import app.podcastplayer.ui.InsightWork
import kotlinx.coroutines.launch

/** The player's pages, in swipe order. */
val PLAYER_PAGES = listOf("Player", "Transcript", "Chapters", "Sound", "Notes")

/** Tabs over a sideways pager: Now playing, Transcript, Chapters, Sound, Show notes. */
@Composable
fun PlayerPages(pager: PagerState, page: @Composable (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = pager.currentPage) {
            PLAYER_PAGES.forEachIndexed { i, title ->
                Tab(
                    selected = pager.currentPage == i,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                ) {
                    // Not Tab's own text slot: its side padding cuts "Transcript" and "Chapters" short on a phone.
                    Text(
                        title,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp),
                    )
                }
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { i -> page(i) }
    }
}

/**
 * Chapters for the playing episode: the publisher's, and any the phone made from the
 * transcript, with a short summary. The current chapter is highlighted; tap to jump.
 */
@Composable
fun ChaptersPage(
    feedChapters: List<Chapter>,
    insight: EpisodeInsightEntity?,
    transcript: TranscriptEntity?,
    positionMs: Long,
    ai: AiAvailability,
    work: InsightWork?,
    episodeId: Long,
    onPlayAt: (Long) -> Unit,
    onMake: () -> Unit,
    onDelete: () -> Unit,
    onOpenTranscript: () -> Unit,
) {
    val auto = remember(insight) { AutoChapters.decode(insight?.chaptersJson) }
    val publisher = remember(feedChapters) { feedChapters.filter { it.toc } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        insight?.summary?.let {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Summary", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        if (publisher.isNotEmpty()) {
            Text("Chapters", style = MaterialTheme.typography.titleSmall)
            val current = publisher.indexOfLast { (it.startSeconds * 1000).toLong() <= positionMs }
            publisher.forEachIndexed { i, c -> ChapterRow((c.startSeconds * 1000).toLong(), c.title, i == current, false, onPlayAt) }
            Spacer(Modifier.height(16.dp))
        }
        if (auto.isNotEmpty()) {
            Text(
                if (publisher.isEmpty()) "Chapters (made on this phone)" else "Topics (made on this phone)",
                style = MaterialTheme.typography.titleSmall,
            )
            val current = auto.indexOfLast { it.startMs <= positionMs }
            auto.forEachIndexed { i, c -> ChapterRow(c.startMs, c.title, i == current, c.ad, onPlayAt) }
            Text(
                "Made by the phone's built-in AI from the transcript; may be wrong.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onDelete) { Text("Delete these chapters") }
            Spacer(Modifier.height(8.dp))
        }

        val mine = work?.episodeId == episodeId
        val hasTranscript = transcript?.status == TranscriptStatus.DONE && transcript.timed
        when {
            mine -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        work!!.downloading -> "Android is downloading its on-device AI model (once only)…"
                        work.total == 0 -> "Starting…"
                        else -> "Making chapters: ${work.done} of ${work.total}"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                if (work.total > 0) LinearProgressIndicator(progress = { work.done.toFloat() / work.total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Keep the app open on any screen; Android pauses on-device AI when the app is in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            auto.isNotEmpty() -> {}
            !hasTranscript -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (publisher.isEmpty()) Text("No chapters", style = MaterialTheme.typography.titleSmall)
                Text(
                    "The phone can make chapters and a summary once this episode has a transcript with timings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onOpenTranscript) { Text("Go to transcript") }
            }
            ai == AiAvailability.UNAVAILABLE -> Text(
                "This phone's built-in AI (Gemini Nano) isn't available right now, so chapters can't be made here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (publisher.isEmpty()) Text("No chapters from the publisher", style = MaterialTheme.typography.titleSmall)
                Button(onClick = onMake, enabled = work == null) {
                    Icon(Icons.Filled.AutoAwesome, null)
                    Text(if (publisher.isEmpty()) "  Make chapters and summary" else "  Make a summary")
                }
                Text(
                    "Free and private: the phone's built-in AI reads the transcript, nothing is sent anywhere. " +
                        "Takes a minute or two; keep the app open." +
                        if (ai == AiAvailability.DOWNLOADABLE) " The first time, Android downloads the model." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun ChapterRow(startMs: Long, title: String, current: Boolean, ad: Boolean, onPlayAt: (Long) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(8.dp),
            )
            .clickable { onPlayAt(startMs) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Text(
            Durations.clock(startMs / 1000),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(64.dp),
        )
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (ad) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Show notes for the playing episode. */
@Composable
fun NotesPage(episode: EpisodeEntity?, podcastLink: String?, onPlayAt: (Long) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (episode == null) return@Column
        Text(episode.title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        ShowNotes(episode, podcastLink, onPlayAt)
        Spacer(Modifier.height(80.dp))
    }
}
