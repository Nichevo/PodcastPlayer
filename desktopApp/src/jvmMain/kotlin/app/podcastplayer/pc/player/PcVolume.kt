package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** How loud podcasts, audiobooks and music are on this PC, next to other programs. Windows' own volume isn't touched. */
object PcVolume {
    data class Level(/** 0 to 1, as the slider stands. */ val at: Float = 1f, val muted: Boolean = false) {
        /** What the sound is multiplied by. Squared, so that each step of the slider sounds about as big. */
        val gain: Float get() = if (muted) 0f else at * at
        val heard: Float get() = if (muted) 0f else at
    }

    private val _level = MutableStateFlow(Prefs.value.let { Level(it.volume.coerceIn(0f, 1f), it.muted) })
    val level: StateFlow<Level> = _level

    /** Moving the slider ends the silence, as in other programs. */
    fun set(to: Float) = _level.update { Level(to.coerceIn(0f, 1f)) }

    fun step(up: Boolean) = set(((_level.value.heard * 20).roundToInt() + if (up) 1 else -1) / 20f)

    fun mute() = _level.update { if (it.at == 0f) Level(0.5f) else it.copy(muted = !it.muted) }

    fun save() = _level.value.let { l -> Prefs.change { it.copy(volume = l.at, muted = l.muted) } }

    /** Makes 16-bit stereo louder or softer, going from [from] to [to] along the way, so it doesn't crackle. */
    fun apply(buf: ByteArray, at: Int, size: Int, from: Float, to: Float) {
        if (from == 1f && to == 1f) return
        val b = ByteBuffer.wrap(buf, at, size).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = size / 4
        for (i in 0 until frames) {
            val g = from + (to - from) * (i + 1) / frames
            for (c in 0..1) (i * 2 + c).let { n -> b.put(n, (b.get(n) * g).roundToInt().coerceIn(-32768, 32767).toShort()) }
        }
    }
}

private val Rail = Color(0xFFDEDAF3)

/** A speaker to click for silence, and a slider. The mouse wheel works on both. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VolumeControl(modifier: Modifier = Modifier, on: PlayOn = PlayOn.app) {
    val pc by PcVolume.level.collectAsState()
    val away by on.state.collectAsState()
    // While HomePods play it's their own loudness, once that's known; the PC's stays as it is.
    val pods = away.chosen.isNotEmpty()
    val now = if (pods) PcVolume.Level(away.loudest(pc.heard) ?: 0f) else pc
    val ready = !pods || away.loudest(pc.heard) != null
    val color = if (ready) Accent else Rail
    fun set(to: Float) = if (pods) on.volume(to) else PcVolume.set(to)
    fun mute() = if (pods) on.mute() else PcVolume.mute()
    fun step(up: Boolean) = if (pods) on.volume((now.at + if (up) 0.02f else -0.02f).coerceIn(0f, 1f)) else PcVolume.step(up)
    // Written once the slider rests, not for each step on the way.
    LaunchedEffect(pc) { delay(400); PcVolume.save() }
    Row(
        modifier.onPointerEvent(PointerEventType.Scroll) { e -> e.changes.first().scrollDelta.y.let { if (it != 0f) step(up = it < 0) }; e.changes.forEach { it.consume() } },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(
            Modifier.clip(CircleShape).clickable(onClickLabel = if (now.heard == 0f) "Sound on" else "Sound off", enabled = ready) { mute() }
                .semantics { contentDescription = if (now.heard == 0f) "Volume off" else "Volume ${(now.at * 100).roundToInt()}%" }.padding(6.dp).size(18.dp),
        ) {
            val u = size.width / 18
            drawPath(Path().apply { moveTo(1.5f * u, 6.5f * u); lineTo(4.5f * u, 6.5f * u); lineTo(8.5f * u, 3f * u); lineTo(8.5f * u, 15f * u); lineTo(4.5f * u, 11.5f * u); lineTo(1.5f * u, 11.5f * u); close() }, color)
            val pen = Stroke(1.5f * u, cap = StrokeCap.Round)
            if (now.heard == 0f) {
                drawLine(color, Offset(11.5f * u, 6.5f * u), Offset(16.5f * u, 11.5f * u), 1.5f * u, StrokeCap.Round)
                drawLine(color, Offset(16.5f * u, 6.5f * u), Offset(11.5f * u, 11.5f * u), 1.5f * u, StrokeCap.Round)
            } else {
                fun wave(r: Float) = drawArc(color, -45f, 90f, false, Offset((9f - r) * u, (9f - r) * u), Size(2 * r * u, 2 * r * u), style = pen)
                wave(4f)
                if (now.heard > 0.5f) wave(7f)
            }
        }
        Canvas(
            Modifier.width(80.dp).height(28.dp)
                .semantics { contentDescription = "Volume"; progressBarRangeInfo = ProgressBarRangeInfo(now.heard, 0f..1f); setProgress { set(it); true } }
                .pointerInput(pods) {
                    val edge = 7.dp.toPx()
                    fun to(x: Float) = set((x - edge) / (size.width - 2 * edge))
                    awaitEachGesture {
                        // Taken here, so the mini player's window stays where it is.
                        val down = awaitFirstDown()
                        down.consume()
                        to(down.position.x)
                        drag(down.id) { to(it.position.x); it.consume() }
                    }
                },
        ) {
            val edge = 7.dp.toPx(); val y = size.height / 2
            val x = edge + (size.width - 2 * edge) * now.heard
            drawLine(Rail, Offset(edge, y), Offset(size.width - edge, y), 4.dp.toPx(), StrokeCap.Round)
            if (now.heard > 0f) drawLine(color, Offset(edge, y), Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
            drawCircle(color, 6.dp.toPx(), Offset(x, y))
        }
    }
}
