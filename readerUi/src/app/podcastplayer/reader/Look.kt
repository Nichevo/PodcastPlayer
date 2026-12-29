package app.podcastplayer.reader

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.reader.Mark
import app.podcastplayer.core.reader.ReaderLook.Paper

/** The colours of a page. */
data class Tint(val back: Color, val text: Color, val dark: Boolean) {
    val quiet: Color get() = lerp(text, back, .42f)
    val link: Color get() = if (dark) Color(0xFFA9A2FF) else Color(0xFF4A42B8)
    fun mark(k: Mark.Kind): Color = when (k) {
        Mark.Kind.GREEN -> if (dark) Color(0xFF2E6B4C) else Color(0xFFB9E8C9); Mark.Kind.BLUE -> if (dark) Color(0xFF2F5A8A) else Color(0xFFBBDDFB)
        Mark.Kind.PINK -> if (dark) Color(0xFF7D3B5B) else Color(0xFFFBC9DD); else -> if (dark) Color(0xFF6E5A1C) else Color(0xFFFFE58A)
    }
    val chosen: Color get() = if (dark) Color(0xFF4A4590) else Color(0xFFCFCBF6)

    /** The colours of bars and lists around the page. */
    fun scheme(): ColorScheme {
        val raised = lerp(back, text, if (dark) .09f else .04f)
        val more = lerp(back, text, if (dark) .16f else .09f)
        val base = if (dark) darkColorScheme(primary = Color(0xFFA9A2FF), onPrimary = Color(0xFF1C1946), secondaryContainer = Color(0xFF3A3578), onSecondaryContainer = Color(0xFFEDEBFF))
        else lightColorScheme(primary = Color(0xFF2E2A6B), onPrimary = Color.White, secondaryContainer = Color(0xFFDAD5FB), onSecondaryContainer = Color(0xFF2E2A6B))
        return base.copy(
            background = back, onBackground = text, surface = raised, onSurface = text, onSurfaceVariant = lerp(text, back, .3f), surfaceVariant = more, surfaceContainer = raised, surfaceContainerLow = raised, surfaceContainerHigh = raised, surfaceContainerHighest = more,
            outline = lerp(text, back, .5f), outlineVariant = lerp(text, back, .82f),
        )
    }

    companion object {
        fun of(p: Paper): Tint = when (p) {
            Paper.WHITE -> Tint(Color(0xFFFFFFFF), Color(0xFF1B1B1F), false); Paper.CREAM -> Tint(Color(0xFFFBF6E9), Color(0xFF2B2620), false); Paper.SEPIA -> Tint(Color(0xFFF1E4C8), Color(0xFF3F3226), false)
            Paper.GREY -> Tint(Color(0xFFDCDCDF), Color(0xFF232326), false); Paper.DARK -> Tint(Color(0xFF1D1D22), Color(0xFFCFCDD6), true); Paper.BLACK -> Tint(Color(0xFF000000), Color(0xFFB4B2BB), true)
        }
    }
}

/** The few icons the reader needs (from Google's Material Icons), so that the PC app does without the whole set. */
internal object Icons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()
    val back by lazy { icon("back", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z") }
    val close by lazy { icon("close", "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z") }
    val search by lazy { icon("search", "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z") }
    val contents by lazy { icon("contents", "M3,9h14V7H3v2zM3,13h14v-2H3v2zM3,17h14v-2H3v2zM19,17h2v-2h-2v2zM19,7v2h2V7h-2zM19,13h2v-2h-2v2z") }
    val bookmark by lazy { icon("bookmark", "M17,3H7c-1.1,0 -1.99,0.9 -1.99,2L5,21l7,-3 7,3V5c0,-1.1 -0.9,-2 -2,-2z") }
    val noBookmark by lazy { icon("noBookmark", "M17,3H7c-1.1,0 -1.99,0.9 -1.99,2L5,21l7,-3 7,3V5c0,-1.1 -0.9,-2 -2,-2zM17,18l-5,-2.18L7,18V5h10v13z") }
    val undo by lazy { icon("undo", "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z") }
    val before by lazy { icon("before", "M6,6h2v12H6zM9.5,12l8.5,6V6z") }
    val after by lazy { icon("after", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z") }
    val star by lazy { icon("star", "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z") }
}

@Composable
internal fun Pic(icon: ImageVector, label: String?, size: Dp = 24.dp, color: Color = LocalContentColor.current) = Icon(icon, label, Modifier.size(size), tint = color)
