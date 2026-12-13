package app.podcastplayer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand colours from the app icon: indigo background, lavender accent.
val Indigo = Color(0xFF2E2A6B)
val IndigoDeep = Color(0xFF1C1946)
val IndigoSoft = Color(0xFF443F8F)
val Lavender = Color(0xFF8F86FF)
val LavenderLight = Color(0xFFC9C3FF)
val LavenderPale = Color(0xFFEDEBFF)

private val DarkColors = darkColorScheme(
    primary = Lavender,
    onPrimary = IndigoDeep,
    primaryContainer = IndigoSoft,
    onPrimaryContainer = LavenderPale,
    secondary = LavenderLight,
    onSecondary = IndigoDeep,
    secondaryContainer = Indigo,
    onSecondaryContainer = LavenderPale,
    tertiary = Color(0xFFFFB86B),
    background = Color(0xFF13112E),
    onBackground = Color(0xFFE7E5F5),
    surface = Color(0xFF13112E),
    onSurface = Color(0xFFE7E5F5),
    surfaceVariant = Color(0xFF2A2752),
    onSurfaceVariant = Color(0xFFC6C3E0),
    surfaceContainer = Color(0xFF1E1B42),
    surfaceContainerHigh = Color(0xFF26234D),
    outline = Color(0xFF6F6B99),
)

private val LightColors = lightColorScheme(
    primary = Indigo,
    onPrimary = Color.White,
    primaryContainer = LavenderPale,
    onPrimaryContainer = IndigoDeep,
    secondary = Lavender,
    onSecondary = Color.White,
    secondaryContainer = LavenderPale,
    onSecondaryContainer = Indigo,
    tertiary = Color(0xFFB86200),
    background = Color(0xFFFBFAFF),
    surface = Color(0xFFFBFAFF),
    surfaceVariant = Color(0xFFE6E3F5),
    onSurfaceVariant = Color(0xFF47445F),
    surfaceContainer = Color(0xFFF1EFFB),
    surfaceContainerHigh = Color(0xFFEAE7F8),
    outline = Color(0xFF787594),
)

@Composable
fun PodcastPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = Typography(),
        content = content,
    )
}
