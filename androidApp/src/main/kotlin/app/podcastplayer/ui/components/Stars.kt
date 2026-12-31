package app.podcastplayer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val StarGold = Color(0xFFDF9B00)

/** Five stars to tap: the third gives three, and the one it has now takes them all off. */
@Composable
internal fun StarRow(stars: Int, modifier: Modifier = Modifier, size: Dp = 28.dp, onStars: (Int) -> Unit) = Row(modifier) {
    (1..5).forEach { n ->
        Box(
            Modifier.size(size + 12.dp, 48.dp).clickable(remember { MutableInteractionSource() }, ripple(bounded = false, radius = size), role = Role.Button) { onStars(if (n == stars) 0 else n) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (n <= stars) Icons.Filled.Star else Icons.Filled.StarBorder, if (n == stars) "Take the stars off" else if (n == 1) "Give 1 star" else "Give $n stars",
                Modifier.size(size), tint = if (n <= stars) StarGold else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** In a list: a star and how many there are. Nothing when there are none. */
@Composable
internal fun StarCount(stars: Int, size: Dp = 16.dp) {
    if (stars > 0) Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Star, if (stars == 1) "1 star" else "$stars stars", Modifier.size(size), tint = StarGold)
        Text("$stars", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
