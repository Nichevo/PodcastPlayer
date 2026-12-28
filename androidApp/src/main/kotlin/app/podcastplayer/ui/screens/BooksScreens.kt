package app.podcastplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalUriHandler
import java.time.LocalDate
import app.podcastplayer.books.PhoneBooks
import app.podcastplayer.core.books.Book
import app.podcastplayer.core.books.BookFilter
import app.podcastplayer.core.books.BookMark
import app.podcastplayer.core.books.BookShelf
import app.podcastplayer.core.books.BookSort
import app.podcastplayer.core.books.BookState
import app.podcastplayer.core.books.BookStatus
import app.podcastplayer.core.books.Series
import app.podcastplayer.core.books.SeriesRow
import app.podcastplayer.core.export.HtmlText
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.core.util.Durations
import app.podcastplayer.playback.Commands
import app.podcastplayer.playback.PlayerUiState
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.Format
import app.podcastplayer.ui.components.SkipIcon
import app.podcastplayer.ui.components.ToggleRow

private fun length(b: Book, s: BookState): String = when (s.status) {
    BookStatus.PLAYING -> "${Durations.short(((b.durationMs - s.positionMs) / 1000).coerceAtLeast(0))} left"
    BookStatus.FINISHED -> "Finished" + (s.finishedAt?.let { " " + Format.date(it) } ?: "")
    BookStatus.NOT_STARTED -> Durations.short(b.durationMs / 1000)
}

/** The Audiobooks tab: every book the PC has, and which of them are here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BooksScreen(
    d: PhoneBooks,
    player: PlayerUiState,
    /** The phone shares with the PC app (Settings, Backup & export). */
    synced: Boolean,
    cover: @Composable (String) -> String?,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onPaper: (String, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var filterName by rememberSaveable { mutableStateOf(BookFilter.ALL.name) }
    var sortName by rememberSaveable { mutableStateOf(BookSort.TITLE.name) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var bySeries by rememberSaveable { mutableStateOf(false) }
    var allOf by rememberSaveable { mutableStateOf<String?>(null) }
    val today = remember(d.series) { LocalDate.now().toString() }
    val views = remember(d.series, d.books, d.notes) { Series.views(d.series, d.books, d.notes, today) }
    var sortOpen by remember { mutableStateOf(false) }
    val filter = BookFilter.valueOf(filterName)
    val sort = BookSort.valueOf(sortName)
    val sections = remember(d.books, d.states, d.have, d.wishes, filter, sort, query) {
        BookShelf.arrange(d.books, d.states, filter, sort, query, onPhone = d.have + d.wishes.filter { it.value.onPhone }.keys)
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Audiobooks") },
            actions = {
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, if (searching) "Close search" else "Search books") }
                Box {
                    IconButton(onClick = { sortOpen = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort books") }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        BookSort.entries.forEach { s ->
                            DropdownMenuItem(text = { Text(if (s == sort) "✓  ${s.label}" else s.label) }, onClick = { sortName = s.name; sortOpen = false })
                        }
                    }
                }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
            },
        )
        if (!d.loaded) return@Column
        if (d.books.isEmpty()) {
            if (synced) EmptyState("No audiobooks yet", "Add your book folders on the Audiobooks page of PodcastPlayer on your PC. The books show up here, and you choose which ones to send to the phone.")
            else EmptyState("Your audiobooks come from your PC", "Connect Dropbox and turn on \"Sync with the PC player\" in Settings, Backup & export. Then the books of PodcastPlayer on your PC show up here.")
            return@Column
        }
        if (searching) {
            OutlinedTextField(
                query, { query = it }, placeholder = { Text("Title, author, narrator or series") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BookFilter.entries.forEach { f -> FilterChip(selected = f == filter && !bySeries, onClick = { filterName = f.name; bySeries = false }, label = { Text(f.label) }) }
            if (views.isNotEmpty()) FilterChip(selected = bySeries, onClick = { bySeries = true }, label = { Text("Series") })
        }
        if (bySeries) {
            val shown = views.filter { query.isBlank() || Series.matches(it, query) }
            LazyColumn(Modifier.fillMaxSize()) {
                if (shown.isEmpty()) item { Text("No series here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp)) }
                shown.forEach { v ->
                    item(key = "series:${v.id}") {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                            Text(v.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(Series.summary(v, d.states), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val few = if (v.rows.size <= 8 || allOf == v.id) v.rows else v.rows.filter { it.book != null || Series.isNews(it, d.notes, today) }
                    items(few) { r -> SeriesLine(r, d, today, false, Modifier.padding(horizontal = 16.dp), onOpen, onPaper) }
                    if (few.size < v.rows.size) item { TextButton(onClick = { allOf = v.id }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Show all ${v.rows.size}") } }
                }
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            val news = views.flatMap { v -> v.rows.filter { Series.isNews(it, d.notes, today) } }
            if (news.isNotEmpty() && filter == BookFilter.ALL && query.isBlank()) item(key = "news") {
                Card(onClick = { bySeries = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("New in your series", style = MaterialTheme.typography.titleSmall)
                        Text(
                            news.take(3).joinToString(", ") { it.title } + if (news.size > 3) " and ${news.size - 3} more" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (sections.isEmpty()) item { Text("No books here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp)) }
            sections.forEachIndexed { n, section ->
                section.title?.let { t ->
                    item(key = "title:$n") {
                        Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                    }
                }
                items(section.books, key = { it.id }) { b ->
                    BookRow(b, d, cover(b.id), playing = player.bookId == b.id && player.isPlaying, onOpen = { onOpen(b.id) }, onPlay = { onPlay(b.id) })
                }
            }
        }
    }
}

@Composable
private fun BookRow(b: Book, d: PhoneBooks, cover: String?, playing: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val s = d.state(b.id)
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(cover, 60.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(b.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(b.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(length(b, s), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.status == BookStatus.PLAYING && b.durationMs > 0) {
                LinearProgressIndicator({ (s.positionMs.toFloat() / b.durationMs).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            b.id in d.have -> IconButton(onClick = onPlay) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play ${b.title}", tint = MaterialTheme.colorScheme.primary) }
            d.wanted(b.id) -> Text(d.coming[b.id]?.takeIf { it.waiting == null }?.let { "${(it.fraction * 100).toInt()}%" } ?: "Waiting", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            else -> Icon(Icons.Filled.Download, "On the PC only", tint = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(12.dp))
        }
    }
}

/** A line of a series: opens your book, or the shop's page of one you don't have. */
@Composable
private fun SeriesLine(r: SeriesRow, d: PhoneBooks, today: String, current: Boolean, modifier: Modifier, onOpen: (String) -> Unit, onPaper: (String, Boolean) -> Unit) {
    val links = LocalUriHandler.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val paper = Series.onPaper(r.key, d.paper, d.notes)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !current) { r.book?.let { onOpen(it.id) } ?: r.shop?.let { runCatching { links.openUri("https://www.audible.com/pd/${it.asin}") } } }.then(modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(r.part.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = Modifier.width(36.dp), maxLines = 1)
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (r.book != null) FontWeight.Medium else null, color = if (r.book != null) MaterialTheme.colorScheme.onSurface else quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Series.label(r, d.states, d.paper, d.notes, today), style = MaterialTheme.typography.bodySmall,
                color = if (Series.news(r, today) != null) MaterialTheme.colorScheme.primary else quiet, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        FilterChip(selected = paper, onClick = { onPaper(r.key, !paper) }, label = { Text(if (paper) "✓ Paper" else "Paper") })
    }
}

/** One book: getting it here, where you are in it, and what it's about. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookScreen(
    b: Book?,
    d: PhoneBooks,
    player: PlayerUiState,
    cover: String?,
    onBack: () -> Unit,
    onPlay: (Long?) -> Unit,
    onWant: (Boolean) -> Unit,
    onTryNow: () -> Unit,
    onStatus: (BookStatus) -> Unit,
    onOpen: (String) -> Unit,
    onPaper: (String, Boolean) -> Unit,
    onDeleteMark: (BookMark) -> Unit,
    onRemoveFinished: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(b?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { BackButton(onBack) })
        if (b == null) return@Column
        val s = d.state(b.id)
        val here = b.id in d.have
        val playing = player.bookId == b.id && player.isPlaying
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row {
                Artwork(cover, 120.dp, corner = 12.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    b.subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    Text(b.author, style = MaterialTheme.typography.titleSmall)
                    if (b.narrator.isNotBlank()) Text("Read by ${b.narrator}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    b.seriesLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(
                        listOfNotNull(Durations.short(b.durationMs / 1000), b.chapters.size.takeIf { it > 1 }?.let { "$it chapters" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                here -> Button(onClick = { onPlay(null) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null)
                    Text(if (playing) "  Pause" else if (s.status == BookStatus.PLAYING) "  Carry on · ${length(b, s)}" else if (s.status == BookStatus.FINISHED) "  Play again" else "  Play")
                }
                d.wanted(b.id) -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val c = d.coming[b.id]
                        Text(if (c != null && c.waiting == null) "Coming from the PC · ${(c.fraction * 100).toInt()}%" else "Waiting to come from the PC", style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator({ c?.fraction ?: 0f }, Modifier.fillMaxWidth())
                        Text(
                            c?.waiting ?: "It comes over your home Wi-Fi, and carries on by itself if it's cut off.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onWant(false) }) { Text("Cancel") }
                            if (c == null || c.waiting != null) TextButton(onClick = onTryNow) { Text("Try now") }
                        }
                    }
                }
                else -> Button(onClick = { onWant(true) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Filled.Download, null)
                    Text("  Get it from the PC · ${Format.bytes(b.bytes)}")
                }
            }
            Text("Status", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                BookStatus.entries.forEachIndexed { i, st ->
                    SegmentedButton(selected = s.status == st, onClick = { if (s.status != st) onStatus(st) }, shape = SegmentedButtonDefaults.itemShape(i, BookStatus.entries.size)) { Text(st.label, maxLines = 1) }
                }
            }
            if (s.bookmarks.isNotEmpty()) {
                Text("Bookmarks", style = MaterialTheme.typography.titleSmall)
                s.bookmarks.forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = here) { onPlay(m.positionMs) }, verticalAlignment = Alignment.CenterVertically) {
                        Text(m.note.ifBlank { b.chapters.getOrNull(b.chapterAt(m.positionMs))?.title ?: "Bookmark" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Durations.clock(m.positionMs / 1000), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { onDeleteMark(m) }) { Icon(Icons.Filled.Close, "Delete bookmark") }
                    }
                }
            }
            val today = remember(d.series) { LocalDate.now().toString() }
            val series = remember(d.series, d.books, b.id) { d.series.map { Series.view(it, d.books) }.firstOrNull { v -> v.have.any { it.book?.id == b.id } } }
            if (series != null) Column {
                Text(series.title, style = MaterialTheme.typography.titleSmall)
                Text(Series.summary(series, d.states), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                series.rows.forEach { r -> SeriesLine(r, d, today, r.book?.id == b.id, Modifier, onOpen, onPaper) }
            } else ToggleRow("I have it on paper", Series.onPaper(b.id, d.paper, d.notes)) { onPaper(b.id, it) }
            val about = remember(b.id, b.about) { b.about?.let { HtmlText.toMarkdown(it) }.orEmpty() }
            if (about.isNotBlank()) {
                Text("About", style = MaterialTheme.typography.titleSmall)
                Text(about, style = MaterialTheme.typography.bodyMedium)
            }
            Text("On this phone", style = MaterialTheme.typography.titleSmall)
            val all = d.books.filter { it.id in d.have }
            Text("${all.size} ${if (all.size == 1) "book" else "books"}, ${Format.bytes(all.sumOf { it.bytes })}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ToggleRow("Remove books from the phone when finished", d.removeFinished, onRemoveFinished)
            if (here) OutlinedButton(onClick = { onWant(false) }) { Text("Remove from phone") }
            Text("The PC keeps its copy.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The player while an audiobook is loaded: the slider is the chapter, the whole book is in words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookPlayerScreen(
    b: Book?,
    state: PlayerUiState,
    cover: String?,
    skipBackSeconds: Int,
    skipForwardSeconds: Int,
    onClose: (() -> Unit)?,
    onOpenBook: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    onBookmark: () -> Unit,
    /** Back to the podcasts: takes the book out of the player. */
    onPutAway: () -> Unit,
) {
    if (b == null) return
    val i = b.chapterAt(state.positionMs)
    val start = b.chapters.getOrNull(i)?.startMs ?: 0
    val end = if (i >= 0) b.chapterEnd(i) else b.durationMs
    val long = (end - start).coerceAtLeast(1)
    var scrubbing by remember(b.id, i) { mutableStateOf(false) }
    var scrub by remember(b.id, i) { mutableFloatStateOf(0f) }
    var speedOpen by remember { mutableStateOf(false) }
    var sleepOpen by remember { mutableStateOf(false) }
    var chapters by remember { mutableStateOf(false) }
    val pos = if (scrubbing) start + (scrub * long).toLong() else state.positionMs
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Filled.ExpandMore, "Close player") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onPutAway) { Text("Back to podcasts") }
            IconButton(onClick = onOpenBook) { Icon(Icons.Filled.Info, "Book details") }
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Artwork(cover, (maxWidth * 0.75f).coerceAtMost(320.dp), corner = 16.dp) }
        Spacer(Modifier.height(16.dp))
        Text(b.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(b.author.ifBlank { null }, b.narrator.ifBlank { null }?.let { "read by $it" }).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        if (i >= 0) {
            Text(b.chapters[i].title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Chapter ${i + 1} of ${b.chapters.size}", style = MaterialTheme.typography.labelMedium, color = quiet)
        }
        Slider(
            value = if (scrubbing) scrub else ((state.positionMs - start).toFloat() / long).coerceIn(0f, 1f),
            onValueChange = { scrubbing = true; scrub = it },
            onValueChangeFinished = { onSeek(start + (scrub * (long - 1)).toLong()); scrubbing = false },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(Durations.clock(((pos - start) / 1000).coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text("-" + Durations.clock(((end - pos) / 1000 / state.speed.coerceAtLeast(0.5f)).toLong().coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            // To this chapter's start, or the one before it within its first seconds.
            IconButton(enabled = i >= 0, onClick = { onSeek(b.chapters[if (state.positionMs - start > 4_000) i else (i - 1).coerceAtLeast(0)].startMs) }) { Icon(Icons.Filled.SkipPrevious, "Previous chapter") }
            IconButton(onClick = onSkipBack, modifier = Modifier.size(56.dp)) { SkipIcon(skipBackSeconds, forward = false, "Back $skipBackSeconds seconds", 36.dp) }
            FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(80.dp), shape = CircleShape) {
                Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play", Modifier.size(48.dp))
            }
            IconButton(onClick = onSkipForward, modifier = Modifier.size(56.dp)) { SkipIcon(skipForwardSeconds, forward = true, "Forward $skipForwardSeconds seconds", 36.dp) }
            IconButton(enabled = i in 0 until b.chapters.lastIndex, onClick = { onSeek(b.chapters[i + 1].startMs) }) { Icon(Icons.Filled.SkipNext, "Next chapter") }
        }
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator({ (pos.toFloat() / b.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        Text(
            "Whole book ${pos * 100 / b.durationMs.coerceAtLeast(1)}% · ${Durations.short(((b.durationMs - pos) / 1000 / state.speed.coerceAtLeast(0.5f)).toLong().coerceAtLeast(0))} left at ${Speed.label(state.speed)}",
            style = MaterialTheme.typography.labelMedium, color = quiet, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Box {
                Tool(Icons.Filled.Speed, Speed.label(state.speed)) { speedOpen = true }
                DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                        TextButton(onClick = { onSpeed(Speed.step(state.speed, up = false)) }) { Text("−0.05") }
                        Text(Speed.label(state.speed), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { onSpeed(Speed.step(state.speed, up = true)) }) { Text("+0.05") }
                    }
                    Speed.presets.forEach { s -> DropdownMenuItem(text = { Text(Speed.label(s)) }, onClick = { onSpeed(s); speedOpen = false }) }
                }
            }
            Box {
                val label = when {
                    state.sleepEndOfEpisode -> "Chapter end"
                    state.sleepAtMillis > 0 -> "${((state.sleepAtMillis - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min"
                    else -> "Sleep"
                }
                Tool(Icons.Filled.Bedtime, label) { sleepOpen = true }
                DropdownMenu(expanded = sleepOpen, onDismissRequest = { sleepOpen = false }) {
                    listOf(5, 15, 30, 45, 60).forEach { m -> DropdownMenuItem(text = { Text("$m minutes") }, onClick = { onSleep(m); sleepOpen = false }) }
                    DropdownMenuItem(text = { Text("End of chapter") }, onClick = { onSleep(Commands.SLEEP_END_OF_EPISODE); sleepOpen = false })
                    DropdownMenuItem(text = { Text("Off") }, onClick = { onSleep(0); sleepOpen = false })
                }
            }
            Tool(Icons.AutoMirrored.Filled.List, "Chapters", enabled = b.chapters.isNotEmpty()) { chapters = true }
            Tool(Icons.Filled.BookmarkAdd, "Bookmark", onClick = onBookmark)
        }
        Spacer(Modifier.height(24.dp))
    }
    if (chapters) ModalBottomSheet(onDismissRequest = { chapters = false }) {
        LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = (i - 2).coerceAtLeast(0))) {
            itemsIndexed(b.chapters) { n, c ->
                Row(Modifier.fillMaxWidth().clickable { onSeek(c.startMs); chapters = false }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(c.title, Modifier.weight(1f), fontWeight = if (n == i) FontWeight.Bold else null, color = if (n == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Durations.clock((b.chapterEnd(n) - c.startMs) / 1000), style = MaterialTheme.typography.labelMedium, color = quiet)
                }
            }
        }
    }
}

@Composable
private fun Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
