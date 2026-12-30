package app.podcastplayer.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwipeRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

enum class PodcastsPage(val label: String) { NEW("New"), SHOWS("Shows"), PLAYLISTS("Playlists") }

/** The top of the Podcasts tab, shared by its pages. The pages have row swipes, so the toggle is tapped. */
class PodcastsHome(
    private val page: PodcastsPage,
    /** How many episodes New shows; null while loading. */
    private val newCount: Int?,
    private val onPage: (PodcastsPage) -> Unit,
    private val onAdd: () -> Unit,
    private val onSearch: () -> Unit,
    private val onDiscover: () -> Unit,
    private val onRefresh: () -> Unit,
    private val onStats: () -> Unit,
    private val onClips: () -> Unit,
    private val onTidy: () -> Unit,
    private val onSwipes: () -> Unit,
    private val onSettings: () -> Unit,
) {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Bar(sort: @Composable () -> Unit = {}) {
        var open by remember { mutableStateOf(false) }
        TopAppBar(
            title = { Text("Podcasts") },
            actions = {
                IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Add a podcast") }
                sort()
                IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, "Search transcripts") }
                Box {
                    IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(open, { open = false }) {
                        @Composable
                        fun Item(label: String, icon: ImageVector, run: () -> Unit) = DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { open = false; run() })
                        Item("Discover", Icons.Filled.Explore, onDiscover)
                        Item("Refresh feeds", Icons.Filled.Refresh, onRefresh)
                        Item("Listening stats", Icons.Filled.BarChart, onStats)
                        Item("Clips", Icons.Filled.ContentCut, onClips)
                        Item("Shows you never play", Icons.Filled.CleaningServices, onTidy)
                        Item("Swipe actions…", Icons.Filled.SwipeRight, onSwipes)
                        HorizontalDivider()
                        Item("Settings", Icons.Filled.Settings, onSettings)
                    }
                }
            },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Toggle() = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
        PodcastsPage.entries.forEachIndexed { i, p ->
            SegmentedButton(p == page, { onPage(p) }, SegmentedButtonDefaults.itemShape(i, PodcastsPage.entries.size), icon = {}) {
                Text(if (p == PodcastsPage.NEW && newCount != null && newCount > 0) "New $newCount" else p.label, maxLines = 1)
            }
        }
    }
}
