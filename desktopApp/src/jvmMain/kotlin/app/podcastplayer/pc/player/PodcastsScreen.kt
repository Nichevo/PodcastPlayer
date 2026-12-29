package app.podcastplayer.pc.player

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncPodcast
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date

private val Line = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)
private val Good = Color(0xFF1E7A4F)
private const val DAY = 24 * 60 * 60_000L

enum class ShowSort(val label: String) { NAME("Name"), NEWEST("Newest episode"), LISTENED("Most listened"), FRESH("Most new episodes"), QUIET("Longest without a new one") }

/** The filters on the Podcasts page; a show has to pass every one that's on. */
enum class ShowFilter(val label: String) {
    FRESH("New to hear"), STARTED("Started"), USUAL("My usual shows"), AUTO("Goes to Up Next"), NOT_LISTENED("Not listened to lately"), QUIET("Nothing new for 3 months"), NOT_LOADED("Didn't load"),
}

/** The Podcasts page as it was left. */
@Serializable
data class PodcastsView(
    /** How many of each show's last episodes are listed under it. */
    val episodes: Int = 2,
    val sort: ShowSort = ShowSort.NAME,
    val filters: Set<ShowFilter> = emptySet(),
) {
    fun toggle(f: ShowFilter) = copy(filters = if (f in filters) filters - f else filters + f)
}

/** One show on the Podcasts page, with what its feed and the listening history say about it. */
data class ShowRow(
    val show: SyncPodcast,
    /** Its newest episodes, newest first; empty until the feed is read. */
    val episodes: List<SyncEpisode> = emptyList(),
    /** How many came out lately and aren't played. */
    val fresh: Int = 0,
    /** Listened to over the "usual shows" days. */
    val listenedMs: Long = 0,
    val notLoaded: Boolean = false,
) {
    val newestAt: Long get() = episodes.firstOrNull()?.publishedAt ?: 0
    val started: Boolean get() = episodes.any { !it.played && it.positionMs > 0 }

    /** How often a new one comes, from the time between the last few; null when there are too few to tell. */
    val every: String? get() {
        val gaps = episodes.map { it.publishedAt }.filter { it > 0 }.zipWithNext { a, b -> a - b }
        if (gaps.size < 3) return null
        val days = gaps.sorted()[gaps.size / 2] / DAY.toDouble()
        return when {
            days < 0.6 -> "several a day"
            days < 1.6 -> "daily"
            days < 5 -> "a few a week"
            days < 10 -> "weekly"
            days < 20 -> "every two weeks"
            days < 45 -> "monthly"
            else -> "now and then"
        }
    }

    /** The usual length: the middle one of the last few. */
    val length: Long? get() = episodes.mapNotNull { e -> e.durationMs?.takeIf { it > 0 } }.sorted().let { it.getOrNull(it.size / 2) }

    fun passes(f: ShowFilter, now: Long): Boolean = when (f) {
        ShowFilter.FRESH -> fresh > 0
        ShowFilter.STARTED -> started
        ShowFilter.USUAL -> listenedMs > 0
        ShowFilter.AUTO -> show.autoAdd
        ShowFilter.NOT_LISTENED -> listenedMs <= 0
        ShowFilter.QUIET -> newestAt in 1 until now - 90 * DAY
        ShowFilter.NOT_LOADED -> notLoaded
    }
}

/** What the Podcasts page lists: every show with its details, then the filters, the search and the order. */
object ShowList {
    fun rows(data: LibraryData, news: NewState, listened: Map<String, Long>, newDays: Int, now: Long): List<ShowRow> = data.podcasts.map { p ->
        val eps = news.shows[p.feedUrl].orEmpty().distinctBy { it.key }.map { data.episodes[it.key] ?: it }
        ShowRow(p, eps, eps.count { !it.played && it.publishedAt >= now - newDays * DAY }, listened[p.feedUrl] ?: 0, p.feedUrl in news.notLoaded)
    }

    fun shown(rows: List<ShowRow>, view: PodcastsView, query: String, now: Long): List<ShowRow> {
        val q = query.trim()
        val left = rows.filter { r ->
            view.filters.all { r.passes(it, now) } &&
                (q.isEmpty() || r.show.title.contains(q, true) || r.show.author?.contains(q, true) == true || r.episodes.any { it.title.contains(q, true) })
        }
        val name = compareBy(String.CASE_INSENSITIVE_ORDER) { r: ShowRow -> r.show.title.removePrefix("The ").trim() }
        return left.sortedWith(
            when (view.sort) {
                ShowSort.NAME -> name
                ShowSort.NEWEST -> compareByDescending<ShowRow> { it.newestAt }.then(name)
                ShowSort.LISTENED -> compareByDescending<ShowRow> { it.listenedMs }.then(name)
                ShowSort.FRESH -> compareByDescending<ShowRow> { it.fresh }.then(name)
                ShowSort.QUIET -> compareBy<ShowRow> { if (it.newestAt > 0) it.newestAt else Long.MAX_VALUE }.then(name)
            },
        )
    }
}

/** What stays while a show is open: the search and the place in the list. */
class PodcastsDesk {
    val list = LazyListState()
    var query by mutableStateOf("")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PodcastsPage(
    desk: PodcastsDesk, lib: Library, news: NewState, stats: StatsState, now: NowPlaying,
    onRefresh: () -> Unit, onSelect: (SyncEpisode) -> Unit, onPlay: (SyncEpisode) -> Unit, sync: SyncLoop, onOpen: (SyncPodcast) -> Unit,
) {
    val data by lib.data.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val view = prefs.podcastsView
    fun change(v: PodcastsView) = Prefs.change { it.copy(podcastsView = v) }
    val listened = remember(stats, prefs.usualDays) { listenedByFeed(stats, prefs.usualDays) }
    val nowMs = remember(data, news) { System.currentTimeMillis() }
    val rows = remember(data, news, listened, prefs.newDays) { ShowList.rows(data, news, listened, prefs.newDays, nowMs) }
    val list = remember(rows, view, desk.query) { ShowList.shown(rows, view, desk.query, nowMs) }
    fun toUpNext(e: SyncEpisode, next: Boolean) { lib.addToUpNext(e, next); sync.soon() }
    fun play(e: SyncEpisode) { lib.addToUpNext(e, next = true); onPlay(e); sync.soon() }

    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
        PageTop("Podcasts", desk.query, { desk.query = it }, "Search shows and episodes", search = rows.isNotEmpty()) {
            if (rows.isNotEmpty()) TextButton(enabled = !news.checking, onClick = onRefresh) { Text(if (news.checking) "Checking…" else "Check now") }
        }
        Text(
            when {
                rows.isEmpty() -> "Your subscriptions appear once the phone has synced."
                list.size < rows.size -> "${list.size} of ${rows.size} shows"
                else -> "${rows.size} shows, from the phone"
            } + when {
                rows.isEmpty() -> ""
                news.checkedAt == 0L -> " · reading their feeds…"
                else -> " · ${rows.count { it.fresh > 0 }} with something new to hear · checked ${ago(news.checkedAt)}"
            },
            color = Quiet, fontSize = 13.sp,
        )
        if (rows.isEmpty()) return@Column
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShowFilter.entries.forEach { f ->
                val n = rows.count { it.passes(f, nowMs) }
                // Without the phone's listening history every show would count as not listened to.
                if (listened.isEmpty() && f == ShowFilter.NOT_LISTENED && f !in view.filters) return@forEach
                if (n > 0 || f in view.filters) Toggle("${f.label} $n", f in view.filters) { change(view.toggle(f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Picker(episodesLabel(view.episodes), listOf(0, 1, 2, 3, 5).map { it to episodesLabel(it) }) { change(view.copy(episodes = it)) }
            Picker("Sort: ${view.sort.label}", ShowSort.entries.map { it to it.label }) { change(view.copy(sort = it)) }
            if (view.filters.isNotEmpty() || desk.query.isNotBlank()) TextButton(onClick = { change(view.copy(filters = emptySet())); desk.query = "" }) { Text("Clear filters", color = Quiet) }
        }
        Spacer(Modifier.height(8.dp))
        if (list.isEmpty()) Text("No shows fit these filters.", color = Quiet, modifier = Modifier.padding(top = 12.dp))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Room enough: the episodes stand beside the show, and more shows fit on the page.
            val beside = maxWidth >= 840.dp
            LazyColumn(state = desk.list) {
                items(list, key = { it.show.feedUrl }) { r ->
                    val eps = r.episodes.take(view.episodes)
                    val open = { onOpen(r.show) }
                    val head = @Composable { m: Modifier ->
                        ContextMenuArea(items = { showMenu(r, open, onPlay = ::play, onNext = { toUpNext(it, true) }, onLast = { toUpNext(it, false) }, onAuto = { lib.setAutoAdd(r.show.feedUrl, it); sync.soon() }) }) {
                            ShowHead(r, news.checkedAt > 0 || r.episodes.isNotEmpty(), prefs.usualDays, m.clip(RoundedCornerShape(10.dp)).clickable(onClick = open).padding(8.dp))
                        }
                    }
                    val lines = @Composable { m: Modifier ->
                        Column(m) {
                            eps.forEach { e -> EpisodeLine(e, now, e.key in data.upNext, onClick = { onSelect(e) }, onPlay = { if (now.episode?.key == e.key) onPlay(e) else play(e) }, onAdd = { toUpNext(e, false) }) }
                        }
                    }
                    if (eps.isEmpty()) head(Modifier.fillMaxWidth())
                    else if (beside) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.weight(0.42f)) { head(Modifier.fillMaxWidth()) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(0.58f)) { lines(Modifier.padding(top = 4.dp)) }
                    } else Column(Modifier.padding(vertical = 4.dp)) { head(Modifier.fillMaxWidth()); lines(Modifier.padding(start = 68.dp)) }
                    if (view.episodes > 0) HorizontalDivider(color = Line)
                }
            }
        }
    }
}

/** "5 h ago", "3 weeks ago", "2 years ago": a feed can have been quiet for long. */
internal fun since(ms: Long, now: Long = System.currentTimeMillis()): String = when (val d = (now - ms) / DAY) {
    in Long.MIN_VALUE..13 -> ago(ms, now)
    in 14..59 -> "${d / 7} weeks ago"
    in 60..729 -> "${d / 30} months ago"
    else -> "${d / 365} years ago"
}

/** "24 Nov", with the year once that's no longer plain. */
private fun dated(ms: Long): String? = if (ms <= 0 || System.currentTimeMillis() - ms < 330 * DAY) date(ms) else SimpleDateFormat("d MMM yyyy").format(Date(ms))

private fun episodesLabel(n: Int) = when (n) { 0 -> "Shows only"; 1 -> "Last episode"; else -> "Last $n episodes" }

@Composable
private fun ShowHead(r: ShowRow, read: Boolean, days: Int, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    ArtworkBox(r.show.artworkUrl, 52.dp, tile(r.show.feedUrl))
    Spacer(Modifier.width(12.dp))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.show.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (r.fresh > 0) { Spacer(Modifier.width(8.dp)); Pill("${r.fresh} new", Color(0xFFE3F4EC), Good) }
            if (r.show.autoAdd) { Spacer(Modifier.width(6.dp)); Pill("Up Next", Soft, Accent) }
        }
        val author = r.show.author?.takeIf { it.isNotBlank() && it != r.show.title }
        val facts = listOfNotNull(
            r.newestAt.takeIf { it > 0 }?.let { "last one ${since(it)}" }, r.every, r.length?.let { "about ${hm(it)}" },
            r.listenedMs.takeIf { it >= 60_000 }?.let { "${hm(it)} listened in $days days" },
            r.show.speed?.let { speedLabel(it) },
        ).joinToString(" · ")
        when {
            r.notLoaded -> Text("The feed didn't load" + if (facts.isEmpty()) "" else " this time · $facts", color = Red, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else -> Text(
                listOfNotNull(author, facts.ifEmpty { if (read) null else "reading the feed…" }).joinToString(" · ").replaceFirstChar { it.uppercase() },
                color = Quiet, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Pill(text: String, back: Color, ink: Color) =
    Text(text, fontSize = 11.sp, maxLines = 1, softWrap = false, color = ink, modifier = Modifier.background(back, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))

/** One episode under its show, on one line; right-click has everything else. */
@Composable
private fun EpisodeLine(e: SyncEpisode, now: NowPlaying, queued: Boolean, onClick: () -> Unit, onPlay: () -> Unit, onAdd: () -> Unit) = EpisodeMenu(e) {
    val current = now.episode?.key == e.key
    Row(
        Modifier.fillMaxWidth().background(if (current) Soft else Color.Transparent, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (current && now.playing) "❚❚" else "▶", color = Accent, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onPlay).padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Text(e.title, fontSize = 13.sp, color = if (e.played) Quiet else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        val length = e.durationMs?.takeIf { it > 0 }
        Text(
            listOfNotNull(
                dated(e.publishedAt),
                when { e.played -> "played"; e.positionMs > 0 && length != null -> "${hm((length - e.positionMs).coerceAtLeast(0))} left"; else -> length?.let { hm(it) } },
            ).joinToString(" · "),
            color = Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false,
        )
        Text(
            if (queued) "In Up Next" else "+ Up Next", color = if (queued) Quiet else Accent, fontSize = 12.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !queued, onClick = onAdd).padding(horizontal = 8.dp, vertical = 4.dp).widthIn(min = 68.dp),
        )
    }
}

/** Right-click on a show. */
private fun showMenu(r: ShowRow, onOpen: () -> Unit, onPlay: (SyncEpisode) -> Unit, onNext: (SyncEpisode) -> Unit, onLast: (SyncEpisode) -> Unit, onAuto: (Boolean) -> Unit): List<ContextMenuItem> = buildList {
    add(ContextMenuItem("Show all its episodes", onOpen))
    r.episodes.firstOrNull { !it.played }?.let { e ->
        add(ContextMenuItem("Play the newest one") { onPlay(e) })
        add(ContextMenuItem("Play the newest one next") { onNext(e) })
        add(ContextMenuItem("Add the newest one to Up Next") { onLast(e) })
    }
    add(if (r.show.autoAdd) ContextMenuItem("Stop adding new ones to Up Next") { onAuto(false) } else ContextMenuItem("Always add new ones to Up Next") { onAuto(true) })
    add(ContextMenuItem("Copy the feed's link") { copyText(r.show.feedUrl) })
}
