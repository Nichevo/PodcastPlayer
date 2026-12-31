package app.podcastplayer.ui.screens

import app.podcastplayer.ui.components.StarCount
import app.podcastplayer.ui.components.StarRow
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.music.Songs
import app.podcastplayer.core.util.Durations
import app.podcastplayer.music.MusicActions
import app.podcastplayer.music.PhoneMusic
import app.podcastplayer.music.songs
import app.podcastplayer.playback.PlayerUiState
import app.podcastplayer.ui.components.Artwork
import app.podcastplayer.ui.components.Format
import app.podcastplayer.ui.components.SelectionAction
import app.podcastplayer.ui.components.SelectionTopBar

private enum class MusicView(val label: String) { FOR_YOU("For you"), PLAYLISTS("Playlists"), SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists") }

/** Where the music's screens lead. */
class MusicPlaces(
    val album: (String) -> Unit = {},
    val artist: (String) -> Unit = {},
    val playlist: (String) -> Unit = {},
    val between: () -> Unit = {},
    val stats: () -> Unit = {},
    val space: () -> Unit = {},
    val settings: () -> Unit = {},
)

private fun time(list: List<Song>) = Durations.short(list.sumOf { it.durationMs } / 1000)

/** What a song takes here, or about what it will: large files come as smaller copies. */
private fun bytes(list: List<Song>, d: PhoneMusic): Long = list.sumOf { s -> d.ready[s.id]?.bytes ?: minOf(s.bytes, s.durationMs * 33) }

@Composable
internal fun MusicArt(url: String?, size: androidx.compose.ui.unit.Dp, corner: androidx.compose.ui.unit.Dp = 8.dp) = Artwork(url, size, corner = corner, icon = Icons.Filled.MusicNote)

/** The Music tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    d: PhoneMusic,
    player: PlayerUiState,
    /** The phone shares with the PC app (Settings, Backup & export). */
    synced: Boolean,
    cover: (String) -> String?,
    act: MusicActions,
    go: MusicPlaces,
) {
    var viewName by rememberSaveable { mutableStateOf(MusicView.PLAYLISTS.name) }
    var all by rememberSaveable { mutableStateOf(false) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    /** What's ticked under the stars, as in [SongRule]. */
    var stars by rememberSaveable { mutableStateOf(listOf<String>()) }
    /** Well or lesser known, the same way. */
    var known by rememberSaveable { mutableStateOf(listOf<String>()) }
    var sortName by rememberSaveable { mutableStateOf(SongSort.TITLE.name) }
    var down by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var sortOpen by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val sheets = rememberSongSheets(d, cover, act, go)
    // A search looks through the songs, wherever it's started from the playlists.
    val view = MusicView.valueOf(viewName).let { if ((it == MusicView.PLAYLISTS || it == MusicView.FOR_YOU) && query.isNotBlank()) MusicView.SONGS else it }
    val pool = if (all) d.songs else d.here
    val sort = SongSort.valueOf(sortName)
    val shown = remember(pool, d.plays, genre, stars, known, sort, down, query, view) {
        if (view != MusicView.SONGS) emptyList()
        else SongRule(words = query, picked = pickedOf(genre, stars, known), sort = sort, down = down).apply(pool, d.plays, System.currentTimeMillis())
    }

    Column(Modifier.fillMaxSize()) {
        if (picked.isEmpty()) TopAppBar(
            title = { Text("Music") },
            actions = {
                if (view == MusicView.SONGS) Box {
                    IconButton(onClick = { sortOpen = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort songs") }
                    DropdownMenu(sortOpen, { sortOpen = false }) {
                        SongSort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(if (s == sort) "✓  ${s.label}${if (down) " ↓" else " ↑"}" else s.label) },
                                onClick = { if (s == sort) down = !down else { sortName = s.name; down = s.downFirst }; sortOpen = false },
                            )
                        }
                    }
                }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, if (searching) "Close search" else "Search music") }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text("Music between podcasts") }, leadingIcon = { Icon(Icons.Filled.MusicNote, null) }, onClick = { more = false; go.between() })
                        DropdownMenuItem(text = { Text("New playlist") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) }, onClick = { more = false; naming = true })
                        DropdownMenuItem(text = { Text("Space used") }, leadingIcon = { Icon(Icons.Filled.Storage, null) }, onClick = { more = false; go.space() })
                        DropdownMenuItem(text = { Text("Music stats") }, leadingIcon = { Icon(Icons.Filled.BarChart, null) }, onClick = { more = false; go.stats() })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Filled.Settings, null) }, onClick = { more = false; go.settings() })
                    }
                }
            },
        ) else PickedBar(picked, shown, d, act, sheets) { picked = it }
        if (!d.loaded) return@Column
        if (d.songs.isEmpty()) {
            if (synced) EmptyState("No music yet", "Add your music folders on the Music page of PodcastPlayer on your PC. The songs show up here, and you choose which ones to send to the phone.")
            else EmptyState("Your music comes from your PC", "Connect Dropbox and turn on \"Sync with the PC player\" in Settings, Backup & export. Then the music of PodcastPlayer on your PC shows up here.")
            return@Column
        }
        if (searching) OutlinedTextField(
            query, { query = it }, placeholder = { Text("Song, artist or album") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicView.entries.forEach { v -> FilterChip(selected = v == view, onClick = { if (v == MusicView.PLAYLISTS || v == MusicView.FOR_YOU) { query = ""; searching = false }; viewName = v.name; picked = emptySet() }, label = { Text(v.label) }) }
        }
        ComingCard(d, act)
        if (view != MusicView.PLAYLISTS && view != MusicView.FOR_YOU) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            listOf("On this phone ${"%,d".format(d.here.size)}", "All ${"%,d".format(d.songs.size)}").forEachIndexed { i, t ->
                SegmentedButton(selected = all == (i == 1), onClick = { all = i == 1 }, shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(t, maxLines = 1) }
            }
        }
        when (view) {
            MusicView.FOR_YOU -> ForYouView(d, cover, act)
            MusicView.PLAYLISTS -> Playlists(d, player, cover, act, go)
            MusicView.SONGS -> {
                val ids = remember(shown) { shown.map { it.id } }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayButtons(shown.any { it.id in d.files }, { act.play(ids) }, { act.play(ids, shuffle = true) })
                    GenreButton(pool, d, genre) { genre = it }
                    TicksButton(SongFacet.STARRED, "Stars", pool, d, pickedOf(genre, stars, known)) { stars = it }
                    if (remember(pool) { pool.any { it.listeners != null } }) TicksButton(SongFacet.KNOWN, "Popularity", pool, d, pickedOf(genre, stars, known)) { known = it }
                }
                if (shown.isEmpty()) Quiet(if (query.isBlank() && genre == null && stars.isEmpty() && known.isEmpty()) "No songs on this phone yet. Under All, the arrow gets a song from the PC." else "No songs found.")
                LazyColumn(Modifier.fillMaxSize()) { songRows(shown, d, player, cover, picked, { picked = it }, { act.play(ids, it) }, act, sheets::open) }
            }
            MusicView.ALBUMS -> {
                val words = BookText.plain(query)
                val albums = remember(pool, words) { Songs.albums(pool).filter { words in BookText.plain(it.title + " " + it.artist) } }
                if (albums.isEmpty()) Quiet("No albums here.")
                LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp)) {
                    items(albums, key = { it.id }) { a ->
                        Column(Modifier.clickable { go.album(a.id) }.padding(6.dp)) {
                            BoxWithConstraints { MusicArt(cover(a.id), maxWidth, 12.dp) }
                            Text(a.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            Text(listOfNotNull(a.artist.ifBlank { null }, a.year?.toString()).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            MusicView.ARTISTS -> {
                val words = BookText.plain(query)
                val artists = remember(pool, words) { Songs.artists(pool).filter { words in BookText.plain(it.name) } }
                if (artists.isEmpty()) Quiet("No artists here.")
                LazyColumn(Modifier.fillMaxSize()) {
                    items(artists, key = { BookText.plain(it.name) }) { g ->
                        Row(Modifier.fillMaxWidth().clickable { go.artist(g.name) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            MusicArt(remember(g, d.pictures) { g.songs.firstNotNullOfOrNull { cover(it.albumId) } }, 52.dp, 26.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(g.name.ifBlank { "Unknown artist" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(g.albums.takeIf { it > 0 }?.let { "$it ${if (it == 1) "album" else "albums"}" }, songs(g.songs.size)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    sheets.Show()
    if (naming) NameDialog("New playlist", "", onDone = { naming = false; go.playlist(act.newPlaylist(it, emptyList())) }, onDismiss = { naming = false })
}

@Composable
private fun Quiet(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp))

@Composable
private fun PlayButtons(enabled: Boolean, onPlay: () -> Unit, onShuffle: () -> Unit) {
    Button(onClick = onPlay, enabled = enabled) { Icon(Icons.Filled.PlayArrow, null); Text(" Play") }
    FilledTonalButton(onClick = onShuffle, enabled = enabled) { Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp)); Text("  Shuffle") }
}

@Composable
private fun GenreButton(pool: List<Song>, d: PhoneMusic, genre: String?, onGenre: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var inside by remember { mutableStateOf<String?>(null) }
    val options = remember(pool, genre) { SongRule(picked = genre?.let { mapOf(SongFacet.GENRE to setOf(it)) }.orEmpty()).options(pool, d.plays, 0).getValue(SongFacet.GENRE) }
    Box {
        FilterChip(
            selected = genre != null, onClick = { open = true }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            label = { Text(options.firstOrNull { it.on }?.label ?: "Genre") },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("All genres") }, onClick = { onGenre(null); open = false })
            // The big groups; the arrow shows the genres in one.
            val within = options.mapNotNullTo(HashSet()) { it.under }
            options.filter { it.under == null || it.under == inside }.forEach { o ->
                DropdownMenuItem(
                    text = { Text("${o.label}  ${o.count}", Modifier.padding(start = if (o.under != null) 16.dp else 0.dp)) }, onClick = { onGenre(o.key); open = false },
                    trailingIcon = if (o.key !in within) null else { { IconButton(onClick = { inside = if (inside == o.key) null else o.key }) { Icon(if (inside == o.key) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown, "Genres in ${o.label}") } } },
                )
            }
        }
    }
}

private fun pickedOf(genre: String?, stars: List<String>, known: List<String>) = buildMap {
    if (genre != null) put(SongFacet.GENRE, setOf(genre))
    if (stars.isNotEmpty()) put(SongFacet.STARRED, stars.toSet())
    if (known.isNotEmpty()) put(SongFacet.KNOWN, known.toSet())
}

/** Songs with so many stars, or that well known. The menu stays open: more than one thing can be ticked. */
@Composable
private fun TicksButton(f: SongFacet, name: String, pool: List<Song>, d: PhoneMusic, picked: Map<SongFacet, Set<String>>, onPicked: (List<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val rule = SongRule(picked = picked)
    val on = picked[f].orEmpty()
    val options = remember(pool, d.plays, picked) { rule.options(pool, d.plays, 0).getValue(f) }
    if (options.isEmpty()) return
    Box {
        FilterChip(
            selected = on.isNotEmpty(), onClick = { open = true }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            label = { Text(when { on.isEmpty() -> name; f != SongFacet.STARRED -> options.filter { it.on }.joinToString(", ") { it.label }; SongRule.STARRED in on -> "Any stars"; else -> on.sortedDescending().joinToString(", ") + " ★" }) },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("All songs") }, onClick = { onPicked(emptyList()); open = false })
            options.forEach { o ->
                DropdownMenuItem(text = { Text("${if (o.on) "✓  " else ""}${o.label}  ${o.count}") }, onClick = { onPicked(rule.toggle(f, o.key).picked[f].orEmpty().toList()) })
            }
        }
    }
}

/** Songs on their way, or what they're waiting for. */
@Composable
private fun ComingCard(d: PhoneMusic, act: MusicActions) {
    if (d.missing.isEmpty()) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (d.coming != null) "Coming from the PC, ${songs(d.missing.size)} to go" else "${songs(d.missing.size)} waiting to come from the PC", style = MaterialTheme.typography.titleSmall)
                Text(d.coming?.let { d.byId[it]?.title } ?: d.waiting ?: "They come over your home Wi-Fi.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (d.coming != null) CircularProgressIndicator(Modifier.padding(10.dp).size(20.dp), strokeWidth = 2.dp) else TextButton(onClick = act::tryNow) { Text("Try now") }
        }
    }
}

@Composable
private fun Playlists(d: PhoneMusic, player: PlayerUiState, cover: (String) -> String?, act: MusicActions, go: MusicPlaces) {
    val lists = remember(d.shared.playlists, d.byId, d.plays, d.files) { d.playlists.map { p -> Triple(p, d.songs(p), d.played(p)) } }
    val (here, away) = lists.partition { (p, all, on) -> on.isNotEmpty() || d.shared.keeps(p.id) || all.isEmpty() }
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "buttons") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = d.here.isNotEmpty(), onClick = { act.play(d.here.map { it.id }, shuffle = true) }) { Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp)); Text("  Shuffle all ${"%,d".format(d.here.size)}") }
                FilledTonalButton(onClick = go.between) { Text(if (d.between.on) "Between podcasts: on" else "Between podcasts") }
            }
        }
        // The music waits while podcasts play.
        val song = d.byId[d.queue.current]
        if (!player.music && song != null && song.id in d.files) item(key = "carry on") {
            Row(Modifier.fillMaxWidth().clickable(onClick = act::carryOn).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MusicArt(cover(song.albumId), 52.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Carry on with the music", style = MaterialTheme.typography.bodyLarge)
                    Text("${song.title} · song ${d.queue.index + 1} of ${d.queue.ids.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Filled.PlayArrow, "Carry on", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(12.dp))
            }
        }
        if (lists.isEmpty()) item { Quiet("No playlists yet. Make one on the PC, or here in the ⋮ menu.") }
        @OptIn(ExperimentalFoundationApi::class)
        fun rows(list: List<Triple<Playlist, List<Song>, List<Song>>>, onPhone: Boolean) = items(list, key = { it.first.id }) { (p, all, on) ->
            Row(Modifier.fillMaxWidth().clickable { go.playlist(p.id) }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MusicArt(remember(all, d.pictures) { all.firstNotNullOfOrNull { cover(it.albumId) } }, 52.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            if (onPhone && on.size < all.size) "${on.size} of ${songs(all.size)} here" else songs(all.size),
                            if (!onPhone) Format.bytes(bytes(all, d)) else if (on.isNotEmpty()) time(on) else null,
                            "fills itself".takeIf { p.fillsItself },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onPhone) IconButton(enabled = on.isNotEmpty(), onClick = { act.play(on.map { it.id }) }) { Icon(Icons.Filled.PlayArrow, "Play ${p.name}") }
                else IconButton(onClick = { act.keep(p.id, true) }) { Icon(Icons.Filled.Download, "Get ${p.name} from the PC") }
            }
        }
        rows(here, true)
        if (away.isNotEmpty()) {
            item(key = "pc") { Text("On the PC", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
            rows(away, false)
        }
        item(key = "space") { Quiet("${songs(d.here.size)} on this phone · ${Format.bytes(d.usedBytes)}") }
    }
}

@Composable
private fun PickedBar(picked: Set<String>, shown: List<Song>, d: PhoneMusic, act: MusicActions, sheets: SongSheets, onPicked: (Set<String>) -> Unit) {
    // In the order shown.
    val ids = shown.map { it.id }.filter { it in picked }
    fun act(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: () -> Unit) = SelectionAction(label, icon) { run(); onPicked(emptySet()) }
    val gone = ids.isNotEmpty() && ids.all { it in d.wanted }
    SelectionTopBar(
        picked.size, { onPicked(emptySet()) },
        listOf(
            act("Add to a playlist", Icons.AutoMirrored.Filled.QueueMusic) { sheets.addTo(ids) },
            act("Play next", Icons.Filled.VerticalAlignTop) { act.playNext(ids) },
            act("Play after this podcast", Icons.AutoMirrored.Filled.PlaylistAdd) { act.afterPodcast(ids) },
            act(if (gone) "Take off this phone" else "Get from the PC", if (gone) Icons.Filled.RemoveCircleOutline else Icons.Filled.Download) { act.send(ids, !gone) },
            act("Give stars", Icons.Filled.Star) { sheets.rate(ids) },
            SelectionAction("Select all shown", Icons.Filled.DoneAll) { onPicked(shown.mapTo(HashSet()) { it.id }) },
        ),
    )
}

private fun LazyListScope.songRows(
    list: List<Song>, d: PhoneMusic, player: PlayerUiState, cover: (String) -> String?, picked: Set<String>, onPicked: (Set<String>) -> Unit,
    onPlay: (String) -> Unit, act: MusicActions, onMenu: (Song) -> Unit, numbers: Boolean = false,
) = items(list, key = { it.id }) { s ->
    SongRow(
        s, d, playing = player.songId == s.id, picked = s.id in picked, cover = if (numbers) null else cover(s.albumId), number = s.track.takeIf { numbers },
        onClick = { if (picked.isNotEmpty()) onPicked(if (s.id in picked) picked - s.id else picked + s.id) else if (s.id in d.files) onPlay(s.id) else onMenu(s) },
        onLongClick = { onPicked(if (s.id in picked) picked - s.id else picked + s.id) },
        onGet = { act.send(listOf(s.id), true) }, onMenu = { onMenu(s) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(s: Song, d: PhoneMusic, playing: Boolean, picked: Boolean, cover: String?, number: Int?, onClick: () -> Unit, onLongClick: () -> Unit, onGet: () -> Unit, onMenu: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val here = s.id in d.files
    Row(
        Modifier.fillMaxWidth().background(if (picked) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Text(if (number > 0) "$number" else "", color = quiet, modifier = Modifier.width(32.dp)) else MusicArt(cover, 48.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(s.title, style = MaterialTheme.typography.bodyLarge, color = if (playing) MaterialTheme.colorScheme.primary else if (here) MaterialTheme.colorScheme.onSurface else quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(s.artist.ifBlank { null }, Durations.clock(s.durationMs / 1000)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StarCount(d.given[s.id] ?: 0)
        if (playing) Icon(Icons.Filled.GraphicEq, "Playing", tint = MaterialTheme.colorScheme.primary)
        when {
            picked -> Icon(Icons.Filled.CheckCircle, "Picked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(12.dp))
            here -> IconButton(onClick = onMenu) { Icon(Icons.Filled.MoreVert, "More for ${s.title}") }
            s.id == d.coming -> CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
            s.id in d.wanted -> IconButton(onClick = onMenu) { Icon(Icons.Filled.Schedule, "Waiting to come from the PC", tint = quiet) }
            else -> IconButton(onClick = onGet) { Icon(Icons.Filled.Download, "Get ${s.title} from the PC", tint = quiet) }
        }
    }
}

/** The menu of a song and the list of playlists to add to, for any screen with songs. */
class SongSheets internal constructor(private val d: () -> PhoneMusic, private val cover: (String) -> String?, private val act: MusicActions, private val go: MusicPlaces) {
    private var song by mutableStateOf<Song?>(null)
    private var adding by mutableStateOf<List<String>?>(null)
    private var rating by mutableStateOf<List<String>?>(null)
    /** Set on a playlist's own page. */
    internal var playlist by mutableStateOf<Playlist?>(null)

    fun open(s: Song) { song = s }
    fun addTo(ids: List<String>) { adding = ids }
    fun rate(ids: List<String>) { rating = ids }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Show() {
        val d = d()
        song?.let { s ->
            ModalBottomSheet(onDismissRequest = { song = null }) {
                Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        MusicArt(cover(s.albumId), 52.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOf(s.artist, s.album, Durations.clock(s.durationMs / 1000)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    StarRow(d.given[s.id] ?: 0, Modifier.padding(horizontal = 14.dp)) { act.star(listOf(s.id), it) }
                    @Composable
                    fun Item(label: String, run: () -> Unit) = Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable { song = null; run() }.padding(horizontal = 20.dp, vertical = 13.dp))
                    val id = listOf(s.id)
                    val here = s.id in d.files
                    val never = s.id in d.never
                    if (here) {
                        Item("Play next") { act.playNext(id) }
                        Item("Add to the end of the queue") { act.playLast(id) }
                        Item("Play after this podcast") { act.afterPodcast(id) }
                    }
                    if (here) Item("Play more like this") { act.moreLike(s) }
                    Item("Add to a playlist") { adding = id }
                    playlist?.takeIf { !it.fillsItself }?.let { p ->
                        if (p.songs.firstOrNull() != s.id) Item("Move up in ${p.name}") { act.changePlaylist(p.id) { it.moved(setOf(s.id), -1) } }
                        if (p.songs.lastOrNull() != s.id) Item("Move down in ${p.name}") { act.changePlaylist(p.id) { it.moved(setOf(s.id), 1) } }
                        Item("Remove from ${p.name}") { act.changePlaylist(p.id) { it.without(setOf(s.id)) } }
                    }
                    Item(if (never) "Allow in random mixes" else "Never in random mixes") { act.setNever(id, !never) }
                    if (here && s.id !in d.partsWanted) Item("Get its vocals and drums apart, ${partsSize(s)}") { act.parts(id, true) }
                    if (s.id in d.partsWanted) Item("Take its vocals and drums off this phone") { act.parts(id, false) }
                    if (s.album.isNotBlank()) Item("Go to the album") { go.album(s.albumId) }
                    if (s.under.isNotBlank()) Item("Go to the artist") { go.artist(s.under) }
                    if (s.id in d.wanted || here) Item(if (here) "Take off this phone" else "Don't get it from the PC") { act.send(id, false) } else Item("Get it from the PC") { act.send(id, true) }
                }
            }
        }
        rating?.let { ids ->
            val now = ids.map { d.given[it] ?: 0 }.distinct().singleOrNull() ?: 0
            AlertDialog(
                onDismissRequest = { rating = null },
                title = { Text(if (ids.size == 1) "Stars for this song" else "Stars for ${ids.size} songs") },
                text = { StarRow(now) { act.star(ids, it); rating = null } },
                confirmButton = { TextButton(onClick = { rating = null }) { Text("Close") } },
                dismissButton = { if (ids.any { it in d.given }) TextButton(onClick = { act.star(ids, 0); rating = null }) { Text("No stars") } },
            )
        }
        adding?.let { ids ->
            var name by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { adding = null },
                title = { Text("Add ${if (ids.size == 1) "it" else songs(ids.size)} to a playlist") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(d.playlists.filter { !it.fillsItself }, key = { it.id }) { p ->
                            Text(p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable { adding = null; act.addTo(p, ids) }.padding(vertical = 12.dp))
                        }
                        item { OutlinedTextField(name, { name = it }, label = { Text("New playlist") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                    }
                },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { adding = null; act.newPlaylist(name, ids) }) { Text("Make it") } },
                dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun rememberSongSheets(d: PhoneMusic, cover: (String) -> String?, act: MusicActions, go: MusicPlaces): SongSheets {
    val now = androidx.compose.runtime.rememberUpdatedState(d)
    val art = androidx.compose.runtime.rememberUpdatedState(cover)
    return remember { SongSheets({ now.value }, { art.value(it) }, act, go) }
}

/** A playlist, an album or an artist. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongListScreen(
    d: PhoneMusic,
    player: PlayerUiState,
    cover: (String) -> String?,
    act: MusicActions,
    go: MusicPlaces,
    onBack: () -> Unit,
    playlistId: String? = null,
    albumId: String? = null,
    artist: String? = null,
) {
    val playlist = playlistId?.let(d::playlist)
    val list = remember(d.byId, d.plays, playlist, albumId, artist) {
        when {
            playlist != null -> d.songs(playlist)
            albumId != null -> d.songs.filter { it.albumId == albumId }.sortedWith(Songs.ALBUM_ORDER)
            artist != null -> BookText.plain(artist).let { a -> Songs.artists(d.songs.filter { BookText.plain(it.under) == a }).flatMap { it.songs } }
            else -> emptyList()
        }
    }
    val album = remember(list) { if (albumId != null) Songs.albums(list).firstOrNull() else null }
    val on = remember(list, d.files) { list.filter { it.id in d.files } }
    val ids = remember(on) { on.map { it.id } }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val sheets = rememberSongSheets(d, cover, act, go)
    sheets.playlist = playlist
    Column(Modifier.fillMaxSize()) {
        if (picked.isEmpty()) TopAppBar(
            title = { Text(playlist?.name ?: album?.title ?: artist.orEmpty().ifBlank { "Music" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { BackButton(onBack) },
            actions = {
                if (playlist != null) Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(if (d.between.uses(playlist.id)) "Not between podcasts" else "Play between podcasts") }, onClick = { menu = false; act.setBetween { it.use(playlist.id, !it.uses(playlist.id)) } })
                        DropdownMenuItem(text = { Text("Play after this podcast") }, enabled = ids.isNotEmpty(), onClick = { menu = false; act.afterPodcast(ids) })
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; naming = true })
                        DropdownMenuItem(text = { Text("Delete playlist") }, onClick = { menu = false; deleting = true })
                    }
                }
            },
        ) else PickedBar(picked, list, d, act, sheets) { picked = it }
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "head") {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MusicArt(remember(list, d.pictures) { list.firstNotNullOfOrNull { cover(it.albumId) } }, 96.dp, 12.dp)
                        Column(Modifier.padding(start = 14.dp)) {
                            val about = when {
                                playlist != null -> playlist.rule?.let { "Fills itself: ${it.label}" }
                                album != null -> listOfNotNull(album.artist.ifBlank { null }, album.year?.toString()).joinToString(" · ")
                                else -> null
                            }
                            if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text("${songs(list.size)} · ${time(list)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (on.size == list.size && list.isNotEmpty()) "All on this phone, ${Format.bytes(on.sumOf { d.files[it.id]?.length() ?: 0 })}" else "${on.size} on this phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PlayButtons(on.isNotEmpty(), { act.play(ids) }, { act.play(ids, shuffle = true) }) }
                    val keep = playlist?.let { d.shared.keeps(it.id) } ?: (list.isNotEmpty() && list.all { it.id in d.wanted })
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (playlist != null) "Keep on this phone" else "On this phone", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (keep && playlist != null) "Songs you add come by themselves, and ones you take out leave." else if (keep && on.size < list.size) "${songs(list.size - on.size)} still to come from the PC." else if (keep) "They came from the PC." else "About ${Format.bytes(bytes(list, d))} from the PC, over your home Wi-Fi.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(keep, enabled = list.isNotEmpty() || playlist != null, onCheckedChange = { on -> if (playlist != null) act.keep(playlist.id, on) else act.send(list.map { it.id }, on) })
                        }
                    }
                    Spacer(Modifier.size(2.dp))
                }
            }
            if (list.isEmpty()) item { Quiet(if (playlist != null) "Nothing in it yet. Hold a song on the Songs page, tap others, and add them here." else "No songs here.") }
            songRows(list, d, player, cover, picked, { picked = it }, { act.play(ids, it) }, act, sheets::open, numbers = albumId != null)
        }
    }
    sheets.Show()
    if (playlist != null && naming) NameDialog("Rename playlist", playlist.name, onDone = { n -> naming = false; act.changePlaylist(playlist.id) { it.copy(name = n.trim()) } }, onDismiss = { naming = false })
    if (playlist != null && deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete ${playlist.name}?") },
        text = { Text("It goes on the PC too. The songs stay on the PC, and leave the phone if nothing else needs them.") },
        confirmButton = { TextButton(onClick = { deleting = false; onBack(); act.deletePlaylist(playlist.id) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}
