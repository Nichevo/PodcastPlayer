package app.podcastplayer.books.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The podcast app's colours, so the two look like one family.
private val Indigo = Color(0xFF2E2A6B)
private val IndigoDeep = Color(0xFF1C1946)
private val Lavender = Color(0xFF8F86FF)
private val LavenderPale = Color(0xFFEDEBFF)

private val Dark = darkColorScheme(
    primary = Lavender, onPrimary = IndigoDeep, primaryContainer = Color(0xFF443F8F), onPrimaryContainer = LavenderPale,
    secondary = Color(0xFFC9C3FF), onSecondary = IndigoDeep, secondaryContainer = Color(0xFF3A3578), onSecondaryContainer = LavenderPale, tertiary = Color(0xFFFFB86B),
    background = Color(0xFF13112E), onBackground = Color(0xFFE7E5F5), surface = Color(0xFF13112E), onSurface = Color(0xFFE7E5F5),
    surfaceVariant = Color(0xFF2A2752), onSurfaceVariant = Color(0xFFC6C3E0), surfaceContainerLow = Color(0xFF1A1739), surfaceContainer = Color(0xFF1E1B42), surfaceContainerHigh = Color(0xFF26234D), surfaceContainerHighest = Color(0xFF2E2B59),
    outline = Color(0xFF6F6B99), outlineVariant = Color(0xFF353160),
)

private val Light = lightColorScheme(
    primary = Indigo, onPrimary = Color.White, primaryContainer = LavenderPale, onPrimaryContainer = IndigoDeep,
    secondary = Color(0xFF5A52C9), onSecondary = Color.White, secondaryContainer = Color(0xFFDAD5FB), onSecondaryContainer = Indigo, tertiary = Color(0xFFB86200),
    background = Color(0xFFFBFAFF), onBackground = Color(0xFF1C1B2E), surface = Color(0xFFFBFAFF), onSurface = Color(0xFF1C1B2E),
    surfaceVariant = Color(0xFFE6E3F5), onSurfaceVariant = Color(0xFF47445F), surfaceContainerLow = Color(0xFFF6F4FD), surfaceContainer = Color(0xFFF1EFFB), surfaceContainerHigh = Color(0xFFEAE7F8), surfaceContainerHighest = Color(0xFFE4E1F5),
    outline = Color(0xFF787594), outlineVariant = Color(0xFFE0DDF0),
)

/** The green of "you have it" and the amber of "not found", as a background and the text on it. */
data class Tone(val back: Color, val text: Color)

val goodTone: Tone @Composable get() = if (isSystemInDarkTheme()) Tone(Color(0xFF17392C), Color(0xFF8FE0B4)) else Tone(Color(0xFFE1F4EA), Color(0xFF1C6B47))
val askTone: Tone @Composable get() = if (isSystemInDarkTheme()) Tone(Color(0xFF43310F), Color(0xFFFFCB80)) else Tone(Color(0xFFFFF0D9), Color(0xFF8A4D00))

@Composable
fun BooksTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
