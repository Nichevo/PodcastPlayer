package app.podcastplayer.pc

import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.util.LocalDates
import app.podcastplayer.pc.player.LibraryData
import app.podcastplayer.pc.player.Net
import app.podcastplayer.pc.player.NewState
import app.podcastplayer.pc.player.NowPlaying
import app.podcastplayer.pc.player.Prefs
import app.podcastplayer.pc.player.StatsState
import app.podcastplayer.pc.player.SyncStatus
import app.podcastplayer.pc.player.ago
import app.podcastplayer.pc.player.hm
import app.podcastplayer.pc.player.speedLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.roundToInt

/** One line of a view: text, a value at the right, and a bar for [share] (0 to 1). */
@Serializable
data class DockRow(val label: String, val value: String? = null, val level: String? = null, val share: Double? = null)

@Serializable
data class DockGraph(val values: List<Double>, val from: String? = null, val to: String? = null)

@Serializable
data class DockViewData(val id: String, val name: String, val rows: List<DockRow>, val graph: DockGraph? = null)

@Serializable
data class DockFeed(val app: String, val pid: Long, val open: String? = null, val views: List<DockViewData>)

/** What the views are made from: what the app knows at [nowMs]. */
data class DockState(
    val now: NowPlaying = NowPlaying(),
    val library: LibraryData = LibraryData(),
    val news: NewState = NewState(),
    val helper: HelperUi = HelperUi(),
    val sync: SyncStatus = SyncStatus(),
    val stats: StatsState = StatsState(),
    /** Keys of episodes with a copy on this PC, and of ones whose download failed. */
    val offline: Set<String> = emptySet(),
    val failedDownloads: Set<String> = emptySet(),
    /** The chapter playing now, when the episode has chapters. */
    val chapter: String? = null,
    val nowMs: Long = 0,
)

/** A view the dock can offer: [id] never changes, because the dock remembers the choice by it. */
class DockView(val id: String, val name: String, val about: String, val build: (DockState) -> Pair<List<DockRow>, DockGraph?>)

/**
 * Tells Window Dock, a bar with a button for each window, what to show on this app's card: a small
 * file with views, kept up to date while the app runs, also with its window minimised or hidden.
 * Other programs can read the file, so error messages (they can hold private links) stay out of it.
 */
class WindowDock(
    private val dockDir: File? = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { File(it, "WindowDock") },
    private val state: () -> DockState,
) {
    private val file = dockDir?.let { File(File(it, "feeds"), "podcastplayer.json") }
    private var written: String? = null
    private var writtenAt = 0L
    private var stopped = false

    fun start(scope: CoroutineScope) {
        if (file == null) return
        // However the app ends, its views go with it.
        Runtime.getRuntime().addShutdownHook(Thread { stop() })
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                // Whatever goes wrong here is tried again next time: it must never get in the app's way.
                runCatching { update(Prefs.value.dockViewsOff) }
                delay(EVERY_MS)
            }
        }
    }

    /** Writes the file when something changed, or when it's getting old. */
    @Synchronized
    fun update(off: Set<String>) {
        if (stopped || file == null || dockDir?.isDirectory != true) return
        if (VIEWS.all { it.id in off }) { delete(); return }
        val s = state().let { it.copy(chapter = chapterOf(it)) }
        val text = JSON.encodeToString(DockFeed.serializer(), feed(s, off))
        if (text == written && s.nowMs - writtenAt in 0 until REWRITE_MS && file.exists()) return
        AppFiles.writeAtomic(file, text)
        written = text
        writtenAt = s.nowMs
    }

    /** The app closes: the dock goes back to its picture of the window. */
    @Synchronized
    fun stop() {
        stopped = true
        delete()
    }

    private fun delete() {
        written = null
        file?.let { f -> runCatching { f.delete(); File(f.parentFile, f.name + ".tmp").delete() } }
    }

    /** The playing episode's chapters, read from disk once. */
    private var chapters: Pair<Any, List<Pair<Long, String>>>? = null

    private fun chapterOf(s: DockState): String? {
        val key = s.now.episode?.key ?: return null
        val version = Triple(key, Net.resultsChanged.value, key in s.offline)
        val list = chapters?.takeIf { it.first == version }?.second
            ?: runCatching { Net.result(key)?.chapters.orEmpty().map { it.startMs to it.title } }.getOrDefault(emptyList())
                .also { chapters = version to it }
        return list.lastOrNull { it.first <= s.now.positionMs }?.second
    }

    companion object {
        /** All views, the best one first. To add one, add it here: Settings gets its switch by itself. */
        val VIEWS = listOf(
            DockView("glance", "At a glance", "What's playing, Up Next, new episodes, transcribing and problems", ::glance),
            DockView("listening", "My listening", "Hours today and this week, with the last two weeks as a graph", ::listening),
        )

        val JSON = Json { encodeDefaults = false; explicitNulls = false; ignoreUnknownKeys = true }
        const val MAX_ROWS = 14
        const val MAX_LABEL = 40
        const val MAX_VALUE = 20
        private const val EVERY_MS = 2_000L
        private const val REWRITE_MS = 10_000L
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val GRAPH_DAYS = 14

        fun feed(s: DockState, off: Set<String> = emptySet()) = DockFeed(
            app = "PodcastPlayer",
            pid = ProcessHandle.current().pid(),
            open = System.getProperty("jpackage.app-path") ?: ProcessHandle.current().info().command().orElse(null),
            views = VIEWS.filter { it.id !in off }.map { v ->
                val (rows, graph) = v.build(s)
                DockViewData(v.id, v.name, rows.take(MAX_ROWS), graph)
            },
        )

        private fun row(label: String, value: String? = null, level: String? = null, share: Double? = null) =
            DockRow(clip(label.ifBlank { "Untitled" }, MAX_LABEL), value?.let { clip(it, MAX_VALUE) }, level, share?.let { (it.coerceIn(0.0, 1.0) * 100).roundToInt() / 100.0 })

        private fun clip(text: String, max: Int): String {
            val t = text.replace(Regex("\\s+"), " ").trim()
            if (t.length <= max) return t
            // Not through the middle of an emoji.
            val end = if (t[max - 2].isHighSurrogate()) max - 2 else max - 1
            return t.take(end).trimEnd() + "…"
        }

        private fun glance(s: DockState): Pair<List<DockRow>, DockGraph?> =
            playing(s) + upNext(s) + new(s) + processing(s) + problems(s) to null

        private fun playing(s: DockState): List<DockRow> {
            val e = s.now.episode ?: return listOf(row("Nothing is playing"))
            val length = s.now.durationMs
            val left = if (length > 0) hm(((length - s.now.positionMs) / s.now.speed).toLong()) + " left" else null
            return listOfNotNull(
                row(e.title, left, share = if (length > 0) s.now.positionMs.toDouble() / length else null),
                row(e.podcastTitle.ifBlank { "Podcast" }, if (s.now.playing) "playing at ${speedLabel(s.now.speed)}" else "paused", if (s.now.playing) "ok" else null),
                s.chapter?.let { row("Chapter: $it") },
            )
        }

        /** The total is the Up Next page's: everything in the list, at the phone's usual speed. */
        private fun upNext(s: DockState): List<DockRow> {
            val queue = s.library.queue()
            if (queue.isEmpty()) return listOf(row("Up Next is empty"))
            val speed = s.library.phone?.defaultSpeed ?: 1f
            fun left(e: SyncEpisode) = ((e.durationMs ?: 0) - e.positionMs).coerceAtLeast(0)
            val total = row("Up Next: ${queue.size} ${if (queue.size == 1) "episode" else "episodes"}", hm((queue.sumOf(::left) / speed).toLong()))
            return listOf(total) + queue.filter { it.key != s.now.episode?.key }.take(3).map { e ->
                row(e.title, if ((e.durationMs ?: 0) > 0) hm((left(e) / speed).toLong()) else null)
            }
        }

        /** "Today" is the last 24 hours, like the New page's filter. */
        private fun new(s: DockState): List<DockRow> {
            if (s.news.checkedAt == 0L) return listOf(row("New episodes", "not checked yet"))
            val new = s.news.episodes.map { s.library.episodes[it.key] ?: it }.filter { !it.played }
            return listOf(row("New today", "${new.count { it.publishedAt >= s.nowMs - DAY_MS }}")) +
                new.sortedByDescending { it.publishedAt }.take(2).map { row(it.title, ago(it.publishedAt, s.nowMs)) }
        }

        private fun processing(s: DockState): List<DockRow> {
            val h = s.helper
            val pause = h.forgePause?.takeIf { it.active(s.nowMs) }
            val waiting = h.queue.size
            val working = h.workingTitle
            return listOfNotNull(
                when {
                    !h.config.dropboxConnected -> row("Transcribing", "not set up")
                    !h.modelInstalled -> row("Transcribing", "needs a model", "warn")
                    h.config.paused -> row("Transcribing", "paused", "warn")
                    pause != null -> row("Transcribing", "paused by ${pause.by}", "warn")
                    working != null -> row("Transcribing $working", "${(h.workingProgress * 100).roundToInt()}%", share = h.workingProgress.toDouble())
                    waiting > 0 -> row("Transcribing", "waiting")
                    else -> row("Transcribing", "all done", "ok")
                },
                if (waiting > 0) row("Waiting for a transcript", "$waiting") else null,
            )
        }

        /** One line for each thing that went wrong, two at most. */
        private fun problems(s: DockState): List<DockRow> {
            val known = s.library.upNext.toSet() + listOfNotNull(s.now.episode?.key)
            val downloads = s.failedDownloads.filter { it in known && it !in s.offline }
            val all = listOfNotNull(
                if (s.now.error != null) row("Playing stopped", "failed", "bad") else null,
                if (s.sync.error != null) row("Phone sync", "failed", "bad") else null,
                if (downloads.isNotEmpty()) row("Downloads that failed", "${downloads.size}", "bad") else null,
                if (s.helper.problem != null) row("Processing had a problem", "see Processing", "bad") else null,
                if (s.news.failed > 0) row("Feeds that didn't load", "${s.news.failed}", "warn") else null,
            )
            return when {
                all.isEmpty() -> listOf(row("Problems", "none", "ok"))
                all.size <= 2 -> all
                else -> listOf(all[0], row("More problems", "${all.size - 1}", "bad"))
            }
        }

        private fun listening(s: DockState): Pair<List<DockRow>, DockGraph?> {
            val stats = s.stats.stats ?: return listOf(row("No listening history from the phone yet")) to null
            val today = LocalDates.epochDay(s.nowMs, stats.zone)
            val monday = LocalDates.weekStart(today)
            fun hours(days: LongRange) = hm(days.sumOf { stats.allDays[it] ?: 0L })
            val first = today - GRAPH_DAYS + 1
            val rows = listOf(
                row("Today", hours(today..today)),
                row("This week", hours(monday..today)),
                row("Last week", hours(monday - 7 until monday)),
                row("From the phone", ago(s.stats.writtenAt, s.nowMs)),
            )
            val day = SimpleDateFormat("d MMM").apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(first * DAY_MS))
            return rows to DockGraph((first..today).map { d -> ((stats.allDays[d] ?: 0L) / 36_000L) / 100.0 }, day, "today")
        }
    }
}
