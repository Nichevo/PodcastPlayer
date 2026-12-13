package app.podcastplayer.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One action in a multi-select top bar. [label] is used both as the icon's description and as the overflow menu text. */
class SelectionAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Width of one Material icon button. */
private val ActionWidth = 48.dp

/** Space kept for the "N selected" title so it never gets squeezed. */
private val TitleMinWidth = 104.dp

/** Pure layout rule, kept separate so it is easy to reason about: how many actions fit as icons in [barWidth]. */
internal fun visibleActionCount(barWidth: Dp, total: Int): Int {
    // Navigation icon (48) + its padding (~4 each side) + the title's minimum width.
    val free = barWidth - ActionWidth - 8.dp - TitleMinWidth
    val fitsAll = (free / ActionWidth).toInt()
    if (total <= fitsAll) return total
    // Not everything fits: one slot goes to the overflow button.
    return (fitsAll - 1).coerceIn(0, total)
}

/**
 * Top app bar for multi-select mode. Actions are given most-used first; as many as fit the current
 * width are shown as icons and the rest go into an overflow menu, so the title always stays on one line
 * (narrow screens like a foldable's cover display get fewer icons, wide screens get all of them).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(
    count: Int,
    onClear: () -> Unit,
    actions: List<SelectionAction>,
) {
    BoxWithConstraints {
        val visible = visibleActionCount(maxWidth, actions.size)
        val shown = actions.take(visible)
        val overflow = actions.drop(visible)
        var menu by remember { mutableStateOf(false) }
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            title = { Text("$count selected", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear selection") } },
            actions = {
                shown.forEach { a -> IconButton(onClick = a.onClick) { Icon(a.icon, a.label) } }
                if (overflow.isNotEmpty()) {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More actions") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        overflow.forEach { a ->
                            DropdownMenuItem(
                                text = { Text(a.label) },
                                leadingIcon = { Icon(a.icon, null) },
                                onClick = { menu = false; a.onClick() },
                            )
                        }
                    }
                }
            },
        )
    }
}
