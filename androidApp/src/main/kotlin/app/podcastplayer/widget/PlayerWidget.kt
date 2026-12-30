package app.podcastplayer.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.podcastplayer.MainActivity
import app.podcastplayer.PodcastApp
import app.podcastplayer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Surface = ColorProvider(Color(0xFF1E1B42))
private val Raised = ColorProvider(Color(0xFF2A2752))
private val Accent = ColorProvider(Color(0xFF8F86FF))
private val OnAccent = ColorProvider(Color(0xFF1C1946))
private val TextMain = ColorProvider(Color(0xFFE7E5F5))
private val TextDim = ColorProvider(Color(0xFFB9B5D6))
private val Outline = ColorProvider(Color(0xFF6F6B99))
private val AdOrange = ColorProvider(Color(0xFFFFB86B))

/** 4×2: the player with skip back, play/pause, skip forward and Clip (Skip ad during an ad). */
class PlayerWidget : BasePlayerWidget(showUpNext = false)

/** 4×4: the player on top and the next episodes in Up Next under it. */
class UpNextWidget : BasePlayerWidget(showUpNext = true)

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlayerWidget()
}

class UpNextWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UpNextWidget()
}

open class BasePlayerWidget(private val showUpNext: Boolean) : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = PlayerWidgets.load(context, upNextRows = if (showUpNext) 6 else 0)
        provideContent { WidgetContent(context, data, showUpNext) }
    }
}

@Composable
private fun WidgetContent(context: Context, data: WidgetData, showUpNext: Boolean) {
    val size = LocalSize.current
    val tall = showUpNext && size.height >= 200.dp
    val open = actionStartActivity(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_PLAYER))
    Column(
        modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(Surface).padding(12.dp),
    ) {
        if (data.current == null) {
            Box(GlanceModifier.fillMaxSize().clickable(open), contentAlignment = Alignment.Center) {
                Text("Up Next is empty", style = TextStyle(color = TextDim, fontSize = 14.sp))
            }
            return@Column
        }
        if (tall) {
            CompactHeader(data, open)
            Spacer(GlanceModifier.height(8.dp))
            Progress(data)
            Spacer(GlanceModifier.height(10.dp))
            UpNextList(data)
        } else {
            Header(data, open, artSize = if (size.height >= 130.dp) 60.dp else 44.dp)
            Spacer(GlanceModifier.defaultWeight())
            Controls(data)
        }
    }
}

@Composable
private fun Header(data: WidgetData, open: Action, artSize: Dp) {
    val e = data.current ?: return
    Row(GlanceModifier.fillMaxWidth().clickable(open), verticalAlignment = Alignment.CenterVertically) {
        Art(e, artSize, 14.dp)
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(e.title, maxLines = 1, style = TextStyle(color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold))
            Text(if (data.resume) "Up next · ${e.detail}" else e.detail, maxLines = 1, style = TextStyle(color = TextDim, fontSize = 12.sp))
            Spacer(GlanceModifier.height(6.dp))
            Progress(data)
        }
    }
}

@Composable
private fun CompactHeader(data: WidgetData, open: Action) {
    val e = data.current ?: return
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(GlanceModifier.defaultWeight().clickable(open), verticalAlignment = Alignment.CenterVertically) {
            Art(e, 52.dp, 12.dp)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(e.title, maxLines = 1, style = TextStyle(color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                Text(e.detail, maxLines = 1, style = TextStyle(color = TextDim, fontSize = 12.sp))
            }
        }
        Spacer(GlanceModifier.width(6.dp))
        if (data.song) RoundButton(R.drawable.ic_w_skip_ad, "Next song", 44.dp, Raised, TextMain, action(WidgetActions.FORWARD))
        else RoundButton(if (data.inAd) R.drawable.ic_w_skip_ad else R.drawable.ic_w_clip, if (data.inAd) "Skip ad" else "Clip last 30 seconds", 44.dp, Raised, if (data.inAd) AdOrange else TextMain, action(if (data.inAd) WidgetActions.SKIP_AD else WidgetActions.CLIP))
        Spacer(GlanceModifier.width(6.dp))
        PlayPause(data, 52.dp)
    }
}

@Composable
private fun Progress(data: WidgetData) {
    LinearProgressIndicator(
        progress = data.progress,
        modifier = GlanceModifier.fillMaxWidth().height(4.dp),
        color = Accent,
        backgroundColor = Raised,
    )
}

@Composable
private fun Controls(data: WidgetData) {
    if (data.song) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Pill("Back", WidgetActions.BACK)
            Spacer(GlanceModifier.defaultWeight())
            PlayPause(data, 56.dp)
            Spacer(GlanceModifier.defaultWeight())
            Pill("Next", WidgetActions.FORWARD)
            if (data.between) {
                Spacer(GlanceModifier.width(6.dp))
                Pill("Podcast", WidgetActions.PODCAST)
            }
        }
        return
    }
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(R.drawable.ic_w_back, "Skip back", 48.dp, null, TextMain, action(WidgetActions.BACK))
        Spacer(GlanceModifier.defaultWeight())
        PlayPause(data, 56.dp)
        Spacer(GlanceModifier.defaultWeight())
        RoundButton(R.drawable.ic_w_forward, "Skip forward", 48.dp, null, TextMain, action(WidgetActions.FORWARD))
        Spacer(GlanceModifier.defaultWeight())
        // Clip, or Skip ad while an ad plays.
        val ad = data.inAd
        Row(
            GlanceModifier.height(40.dp).cornerRadius(20.dp).background(if (ad) AdOrange else Raised).padding(horizontal = 12.dp)
                .clickable(action(if (ad) WidgetActions.SKIP_AD else WidgetActions.CLIP)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                ImageProvider(if (ad) R.drawable.ic_w_skip_ad else R.drawable.ic_w_clip),
                contentDescription = null,
                modifier = GlanceModifier.size(16.dp),
                colorFilter = ColorFilter.tint(if (ad) OnAccent else TextMain),
            )
            Spacer(GlanceModifier.width(6.dp))
            Text(if (ad) "Skip ad" else "Clip", style = TextStyle(color = if (ad) OnAccent else TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium))
        }
    }
}

@Composable
private fun Pill(label: String, what: String) = Box(
    GlanceModifier.height(40.dp).cornerRadius(20.dp).background(Raised).padding(horizontal = 12.dp).clickable(action(what)), contentAlignment = Alignment.Center,
) { Text(label, maxLines = 1, style = TextStyle(color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium)) }

@Composable
private fun PlayPause(data: WidgetData, size: Dp) {
    RoundButton(
        if (data.isPlaying) R.drawable.ic_w_pause else R.drawable.ic_w_play,
        if (data.isPlaying) "Pause" else "Play",
        size, Accent, OnAccent, action(WidgetActions.TOGGLE),
    )
}

@Composable
private fun UpNextList(data: WidgetData) {
    val more = data.upNextCount
    Text(
        if (more == 0) "UP NEXT · nothing after this" else "UP NEXT · $more episode${if (more == 1) "" else "s"}",
        style = TextStyle(color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium),
    )
    Spacer(GlanceModifier.height(4.dp))
    LazyColumn(GlanceModifier.fillMaxSize()) {
        items(data.upNext, itemId = { it.id }) { e ->
            Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(e, 40.dp, 8.dp)
                Spacer(GlanceModifier.width(10.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(e.title, maxLines = 1, style = TextStyle(color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                    Text(e.detail, maxLines = 1, style = TextStyle(color = TextDim, fontSize = 12.sp))
                }
                RoundButton(R.drawable.ic_w_play, "Play ${e.title}", 40.dp, Raised, TextMain, action(WidgetActions.PLAY, e.id))
            }
        }
    }
}

@Composable
private fun Art(e: WidgetEpisode, size: Dp, radius: Dp) {
    val bmp = e.art
    if (bmp != null) {
        Image(ImageProvider(bmp), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.size(size).cornerRadius(radius))
    } else {
        Box(GlanceModifier.size(size).cornerRadius(radius).background(Raised), contentAlignment = Alignment.Center) {
            Image(ImageProvider(R.drawable.ic_w_podcast), contentDescription = null, modifier = GlanceModifier.size(size / 2))
        }
    }
}

@Composable
private fun RoundButton(icon: Int, label: String, size: Dp, background: ColorProvider?, tint: ColorProvider, onClick: Action) {
    var m = GlanceModifier.size(size).cornerRadius(size / 2)
    if (background != null) m = m.background(background)
    Box(m.clickable(onClick), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = label, modifier = GlanceModifier.size(size * 0.45f), colorFilter = ColorFilter.tint(tint))
    }
}

private fun action(what: String, episodeId: Long = 0): Action =
    actionRunCallback<WidgetActions>(actionParametersOf(WidgetActions.KEY_ACTION to what, WidgetActions.KEY_EPISODE to episodeId))

/** Button presses on the widgets, sent to the player. */
class WidgetActions : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.applicationContext as PodcastApp
        val what = parameters[KEY_ACTION] ?: return
        val episode = parameters[KEY_EPISODE] ?: 0L
        val head = if (what == TOGGLE) app.repository.db.queue().ids().firstOrNull() else null
        app.books.ready()
        app.music.ready()
        withContext(Dispatchers.Main) {
            val player = app.player
            if (!player.awaitConnected()) return@withContext
            when (what) {
                TOGGLE -> {
                    // Just started, nothing is loaded yet: what played last was a book, or else it's Up Next.
                    val book = app.books.last
                    if (player.hasMedia) player.togglePlayPause() else if (book != null) player.playBook(book) else if (app.music.data.value.queue.loaded) player.playMusic() else head?.let { player.play(it) }
                }
                BACK -> if (player.state.value.songId != null) player.previousSong() else player.skipBack()
                FORWARD -> if (player.state.value.songId != null) player.nextSong() else player.skipForward()
                PODCAST -> player.nextEpisode()
                CLIP -> player.clipLast(30)
                SKIP_AD -> player.skipAd()
                PLAY -> if (episode > 0) player.play(episode)
            }
        }
    }

    companion object {
        val KEY_ACTION = ActionParameters.Key<String>("action")
        val KEY_EPISODE = ActionParameters.Key<Long>("episode")
        const val TOGGLE = "toggle"
        const val BACK = "back"
        const val FORWARD = "forward"
        const val CLIP = "clip"
        const val SKIP_AD = "skipAd"
        const val PLAY = "play"
        const val PODCAST = "podcast"
    }
}
