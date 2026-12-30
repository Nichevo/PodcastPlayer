package app.podcastplayer.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.edit
import androidx.glance.appwidget.updateAll
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.util.Durations
import app.podcastplayer.core.playback.Speed
import app.podcastplayer.data.EpisodeWithPodcast
import app.podcastplayer.data.Http
import app.podcastplayer.music.MusicStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/** One row of the widget's Up Next list. */
data class WidgetEpisode(
    val id: Long,
    val title: String,
    val podcast: String,
    val detail: String,
    val art: Bitmap?,
)

/** What a widget shows. */
data class WidgetData(
    /** The loaded episode, or the top of Up Next when nothing is loaded. */
    val current: WidgetEpisode?,
    val isPlaying: Boolean,
    /** 0..1 */
    val progress: Float,
    val inAd: Boolean,
    /** True when [current] is just the head of Up Next (play resumes it). */
    val resume: Boolean,
    val upNext: List<WidgetEpisode>,
    val upNextCount: Int,
    /** Music: next and previous are songs. [between]: it comes after a podcast, and another one follows. */
    val song: Boolean = false,
    val between: Boolean = false,
)

/** Shared state between the playback service and the home-screen widgets. */
object PlayerWidgets {
    private const val PREFS = "widget_state"

    /** Called by the playback service whenever playback changes. Cheap: a few prefs writes. */
    fun saveState(context: Context, episodeId: Long?, playing: Boolean, positionMs: Long, durationMs: Long, inAd: Boolean, speed: Float = 0f, bookId: String? = null, song: String? = null) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putLong("episode", episodeId ?: 0)
            putString("book", bookId)
            putString("song", song)
            putBoolean("playing", playing)
            putLong("position", positionMs.coerceAtLeast(0))
            putLong("duration", durationMs.takeIf { it > 0 } ?: 0)
            putBoolean("inAd", inAd)
            if (speed > 0f) putFloat("speed", speed)
        }
    }

    /** Redraws both widgets (in the background). */
    fun requestUpdate(context: Context) {
        val app = context.applicationContext as? PodcastApp ?: return
        app.appScope.launch {
            runCatching { PlayerWidget().updateAll(app) }
            runCatching { UpNextWidget().updateAll(app) }
        }
    }

    suspend fun load(context: Context, upNextRows: Int): WidgetData = withContext(Dispatchers.IO) {
        val app = context.applicationContext as PodcastApp
        val repo = app.repository
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val settings = repo.settings.current()
        val queue = repo.db.queue().ids()
        val loadedId = prefs.getLong("episode", 0).takeIf { it > 0 }
        val loaded = loadedId?.let { repo.db.episodes().getWithPodcast(it) }
        val current = loaded ?: queue.firstOrNull()?.let { repo.db.episodes().getWithPodcast(it) }
        val playing = loaded != null && prefs.getBoolean("playing", false)

        val durationMs = prefs.getLong("duration", 0).takeIf { it > 0 && loaded != null }
            ?: current?.episode?.durationSec?.times(1000) ?: 0
        val positionMs = if (loaded != null) prefs.getLong("position", 0) else current?.episode?.positionMs ?: 0
        val podcast = current?.let { repo.db.podcasts().get(it.episode.podcastId) }
        val usual = podcast?.speed ?: settings.defaultSpeed
        val speed = (if (loaded != null) prefs.getFloat("speed", usual) else usual).takeIf { it > 0f } ?: 1f

        val books = app.books
        books.ready()
        val book = prefs.getString("book", null)?.let { books.data.value.book(it) }
        val bookRow = book?.let { b ->
            val left = ((b.durationMs - prefs.getLong("position", 0)) / 1000).coerceAtLeast(0)
            WidgetEpisode(0, b.title, b.author, "${b.author} · ${Durations.short((left / prefs.getFloat("speed", 1f).coerceAtLeast(0.5f)).toLong())} left", bookArt(books.cover(b.id)))
        }
        val music = app.music
        music.ready()
        val songItem = prefs.getString("song", null)
        val song = MusicStore.idOf(songItem)?.let { music.data.value.byId[it] }
        val between = MusicStore.gapOf(songItem) != null
        val songRow = song?.let { s ->
            WidgetEpisode(0, s.title, s.artist, if (between) "${s.artist} · between podcasts" else listOf(s.artist, s.album).filter { it.isNotBlank() }.joinToString(" · "), bookArt(music.cover(s)))
        }
        val apart = book != null || song != null
        val currentRow = current?.let { e ->
            val leftSec = ((durationMs - positionMs) / 1000).coerceAtLeast(0)
            val parts = buildList {
                add(e.podcastTitle)
                if (durationMs > 0) add("${Durations.short((leftSec / speed).toLong())} left")
                if (speed != 1f) add(Speed.label(speed))
            }
            WidgetEpisode(e.episode.id, e.episode.title, e.podcastTitle, parts.joinToString(" · "), art(context, e.artworkUrl, 192))
        }

        // With a book or music loaded, all of Up Next is still to come.
        val rest = queue.filter { apart || it != current?.episode?.id }
        val rows = if (upNextRows > 0) {
            rest.take(upNextRows).mapNotNull { id -> repo.db.episodes().getWithPodcast(id) }.map { e ->
                val len = e.episode.durationSec?.let { Durations.short((it * 1000 - e.episode.positionMs).coerceAtLeast(0) / 1000) }
                WidgetEpisode(e.episode.id, e.episode.title, e.podcastTitle, listOfNotNull(e.podcastTitle, len).joinToString(" · "), art(context, e.artworkUrl, 96))
            }
        } else emptyList()

        WidgetData(
            current = songRow ?: bookRow ?: currentRow,
            isPlaying = if (apart) prefs.getBoolean("playing", false) else playing,
            progress = if (apart) (prefs.getLong("position", 0).toFloat() / (song?.durationMs ?: book?.durationMs ?: 1).coerceAtLeast(1)).coerceIn(0f, 1f) else if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            inAd = loaded != null && prefs.getBoolean("inAd", false),
            resume = !apart && loaded == null && current != null,
            upNext = rows,
            upNextCount = rest.size,
            song = song != null,
            between = song != null && between,
        )
    }

    private fun bookArt(f: File?): Bitmap? = f?.let { runCatching { BitmapFactory.decodeFile(it.path)?.let { b -> Bitmap.createScaledBitmap(b, 192, 192, true) } }.getOrNull() }

    /** Small artwork for the widget, cached on disk. Widgets can't load images themselves. */
    private fun art(context: Context, url: String?, sizePx: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val dir = File(context.cacheDir, "widget-art").apply { mkdirs() }
            val key = MessageDigest.getInstance("SHA-1").digest("$sizePx:$url".toByteArray()).joinToString("") { "%02x".format(it) }
            val file = File(dir, "$key.png")
            if (file.exists()) return@runCatching BitmapFactory.decodeFile(file.path)
            val bytes = Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                r.body.bytes()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@runCatching null
            val scaled = Bitmap.createScaledBitmap(decoded, sizePx, sizePx, true)
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            scaled
        }.getOrNull()
    }
}
