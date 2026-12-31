package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.books.BookText
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.ForYou
import app.podcastplayer.core.music.Gap
import app.podcastplayer.core.music.GapEvery
import app.podcastplayer.core.music.GenreFamily
import app.podcastplayer.core.music.GenreGroup
import app.podcastplayer.core.music.Genres
import app.podcastplayer.core.music.ImportedList
import app.podcastplayer.core.music.ListedSong
import app.podcastplayer.core.music.EqPreset
import app.podcastplayer.core.music.Mix
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.MusicFiles
import app.podcastplayer.core.music.MusicText
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Popularity
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongFacet
import app.podcastplayer.core.music.SongGroup
import app.podcastplayer.core.music.SongOption
import app.podcastplayer.core.music.SongRule
import app.podcastplayer.core.music.SongSort
import app.podcastplayer.core.music.Songs
import app.podcastplayer.core.sync.SyncEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Border = Color(0xFFE6E3F5)
private val Red = Color(0xFFB3261E)

enum class MusicTab(val label: String) { FOR_YOU("For you"), PLAYLISTS("Playlists"), SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists"), GENRES("Genres"), PHONE("On the phone") }

internal fun songs(n: Int) = "%,d %s".format(n, if (n == 1) "song" else "songs")

/** What the music screens work with, and the page as it was left. */
class MusicDesk(val music: Music, val words: SongWords, val parts: SongParts, val fame: SongFame, val player: MusicPlayer, val between: BetweenPodcasts, private val turn: Turn, val sender: MusicSender, val sample: SongSample, val syncSoon: () -> Unit) {
    /** The keys, the tray and the player bar belong to the music until something else is started. */
    val inFront: Boolean get() = player.now.value.song != null && turn.sound == Turn.Who.MUSIC

    /** There's a way to reach the phone (Dropbox is connected). */
    var linked by mutableStateOf(false)
    var query by mutableStateOf("")
    var playlist by mutableStateOf<String?>(null)
    /** The picked album, artist and genre, by id or name. */
    var album by mutableStateOf<String?>(null)
    var artist by mutableStateOf<String?>(null)
    var genre by mutableStateOf<String?>(null)
    /** The big group of genres that's opened. */
    var genreGroup by mutableStateOf<String?>(null)
    /** What a Spotify list has and your music doesn't is shown, instead of the playlist's songs. */
    var missingShown by mutableStateOf(false)
    /** The songs that are picked, and where a pick with Shift starts. */
    var chosen by mutableStateOf<Set<String>>(emptySet())
    var anchor: String? = null
    var queueShown by mutableStateOf(false)
    /** The EQ, and what's between two songs. */
    var soundShown by mutableStateOf(false)
    var lyricsShown by mutableStateOf(false)
    var foldersShown by mutableStateOf(false)
    var betweenShown by mutableStateOf(false)
    /** Making a playlist by beat; and the songs that are there twice. */
    var beatShown by mutableStateOf(false)
    var twiceShown by mutableStateOf(false)
    var removedShown by mutableStateOf(false)
    /** How to connect ListenBrainz. */
    var codeShown by mutableStateOf(false)
    /** The mix on "For you" whose songs are shown. */
    var mix by mutableStateOf<Mix.Kind?>(null)
    /** The mixes, and what they were made from. */
    var mixes by mutableStateOf<Pair<Any, List<Mix>>?>(null)
    /** The list of a playlist that's sorted by a column for now; null is its own order. */
    var listOrder by mutableStateOf<SongRule?>(null)
    /** The playlist that fills itself whose filters are being changed on the Songs page. */
    var editing by mutableStateOf<String?>(null)
    /** Songs waiting for a playlist to be picked. */
    var adding by mutableStateOf<List<String>?>(null)
    /** Asked for a name: a title, the name to start with, and what's done with it. */
    var naming by mutableStateOf<Triple<String, String, (String) -> Unit>?>(null)
    /** What was just done, and how to undo it. */
    var said by mutableStateOf<Pair<String, (() -> Unit)?>?>(null)
    val songList = LazyListState()
    val playlistList = LazyListState()

    fun tab(t: MusicTab) { chosen = emptySet(); queueShown = false; soundShown = false; lyricsShown = false; twiceShown = false; removedShown = false; Prefs.change { if (t == MusicTab.FOR_YOU) it.copy(musicForYou = true) else it.copy(musicTab = t, musicForYou = false) } }

    fun star(ids: List<String>, stars: Int) {
        val was = ids.associateWith { music.data.value.given[it] ?: 0 }.filterValues { it != stars }
        if (was.isEmpty()) return
        music.star(was.mapValues { stars })
        syncSoon()
        if (was.size > 1) say(if (stars > 0) "${songs(was.size)} got ${if (stars == 1) "1 star" else "$stars stars"}" else "${songs(was.size)} lost their stars") { music.star(was); syncSoon() }
    }

    fun say(what: String, undo: (() -> Unit)? = null) { said = what to undo }

    fun forYou(d: MusicData) = ForYou(d.songs.filter { it.id !in d.away }, d.plays, d.never, System.currentTimeMillis(), java.time.LocalDate.now().toEpochDay())

    fun moreLike(s: Song) {
        val list = forYou(music.data.value).moreLike(s)
        if (list.size < 3) { say("There's nothing much like \"${s.title}\" in your music"); return }
        player.play(list.map { it.id }, s.id, shuffle = false)
        say("Playing \"${s.title}\" and ${songs(list.size - 1)} like it")
    }

    fun want(s: NewSong, want: Boolean) {
        val was = music.data.value.wants[s.key]?.want
        if (sample.key.value == s.key) sample.stop()
        fame.want(s, want)
        say(if (want) "\"${s.title}\" is on your list" else "\"${s.title}\" won't be suggested again") { fame.want(s, was) }
    }

    fun afterPodcast(ids: List<String>) {
        val e = between.current()
        if (e == null) { say("There's no podcast playing, and none in Up Next."); return }
        between.add(e.key, ids)
        say("${songs(ids.size).replaceFirstChar { it.uppercase() }} will play after \"${e.title}\"")
    }

    fun send(ids: List<String>, on: Boolean) {
        val was = music.data.value.wishes
        music.sendSongs(ids, on)
        sender.prepare()
        syncSoon()
        val d = music.data.value
        val stay = if (on) emptyList() else ids.filter { it in d.wanted }
        say(
            when {
                on -> "${songs(ids.size).replaceFirstChar { it.uppercase() }} will go to the phone over your home Wi-Fi"
                stay.isNotEmpty() -> "Still there for a playlist that's kept on the phone"
                else -> "${songs(ids.size).replaceFirstChar { it.uppercase() }} will leave the phone"
            },
        ) { ids.groupBy { was["song:$it"]?.onPhone == true }.forEach { (before, some) -> music.sendSongs(some, before) }; syncSoon() }
    }

    fun sendList(p: Playlist, on: Boolean) {
        music.sendList(p.id, on)
        sender.prepare()
        syncSoon()
    }

    /** "Send to phone" and the like, for a menu; null without a phone. */
    fun sendItem(ids: List<String>, d: MusicData): Pair<String, () -> Unit>? = when {
        !linked || ids.isEmpty() -> null
        ids.all { it in d.wanted } -> "Take off the phone" to { send(ids, false) }
        else -> ids.filter { it !in d.wanted }.let { rest -> (if (rest.size < ids.size) "Send the other ${rest.size} to the phone" else "Send to the phone") to { send(rest, true) } }
    }

    /** Sends the parts of these songs to the phone as well, or takes them off it. [keys]: the songs or the playlist it's asked for. */
    fun partsItem(ids: List<String>, d: MusicData, keys: List<String>): Pair<String, () -> Unit>? = when {
        !linked || ids.isEmpty() -> null
        ids.all { it in d.partsWanted } -> "Take the parts off the phone" to { music.sendParts(keys, false); syncSoon() }
        else -> "Vocals and drums apart on the phone" to {
            music.sendParts(keys, true); parts.wake(); syncSoon()
            say("The parts of ${songs(ids.size)} go to the phone, about ${ids.sumOf { d.byId[it]?.durationMs ?: 0 } / 60_000 * MB_A_MINUTE} MB") { music.sendParts(keys, false); syncSoon() }
        }
    }

    fun addTo(p: Playlist, ids: List<String>) {
        val new = ids.filter { it !in p.songs }
        music.changePlaylist(p.id) { it.with(new) }
        say(if (new.isEmpty()) "Already in ${p.name}" else "${songs(new.size)} added to ${p.name}", if (new.isEmpty()) null else { { music.changePlaylist(p.id) { it.without(new.toSet()) } } })
    }

    fun removePlaylist(p: Playlist) {
        val d = music.data.value
        val at = d.playlists.indexOfFirst { it.id == p.id }
        music.removePlaylist(p.id)
        say("${p.name} removed. The songs themselves stay.") { music.putBack(p, at, d.between); playlist = p.id }
    }

    fun newPlaylist(ids: List<String> = emptyList()) {
        naming = Triple("New playlist", "", { name ->
            playlist = music.newPlaylist(name, ids)
            if (ids.isEmpty()) tab(MusicTab.PLAYLISTS) else say("${songs(ids.size)} added to ${music.data.value.playlist(playlist)?.name}")
        })
    }

    /** What a right click on a song offers. With several picked it's for all of them. */
    fun menu(s: Song, d: MusicData, inList: Playlist? = null, playHere: (() -> Unit)? = null): List<ContextMenuItem> {
        val ids = if (s.id in chosen && chosen.size > 1) (inList?.let(d::songs) ?: d.songs).filter { it.id in chosen }.map { it.id } else listOf(s.id)
        val many = ids.size > 1
        return buildList {
            add(ContextMenuItem(if (many) "Play these ${ids.size}" else "Play") { if (many || playHere == null) player.play(ids) else playHere() })
            add(ContextMenuItem("Play next") { player.playNext(ids) })
            add(ContextMenuItem("Add to the end of what's playing") { player.addToQueue(ids) })
            add(ContextMenuItem("Add to a playlist") { adding = ids })
            add(ContextMenuItem("Play after the current podcast") { afterPodcast(ids) })
            sendItem(ids, d)?.let { (label, act) -> add(ContextMenuItem(label, act)) }
            partsItem(ids, d, ids.map(MusicFiles::songKey))?.let { (label, act) -> add(ContextMenuItem(label, act)) }
            addAll(starItems(ids.map { d.given[it] ?: 0 }.distinct().singleOrNull()) { star(ids, it) })
            val never = ids.all { it in d.never }
            add(ContextMenuItem(if (never) "Allow in random mixes" else "Never in random mixes") { music.setNever(ids, !never) })
            if (inList != null && !inList.fillsItself) {
                if (listOrder == null) {
                    add(ContextMenuItem("Move up") { music.changePlaylist(inList.id) { it.moved(ids.toSet(), -1) } })
                    add(ContextMenuItem("Move down") { music.changePlaylist(inList.id) { it.moved(ids.toSet(), 1) } })
                    add(ContextMenuItem("Move to the top") { music.changePlaylist(inList.id) { it.moved(ids.toSet(), -100_000) } })
                }
                add(ContextMenuItem("Take out of ${inList.name}") { takeOut(inList, ids) })
            }
            if (!many) {
                add(ContextMenuItem("Play more like this") { moreLike(s) })
                if (s.album.isNotBlank()) add(ContextMenuItem("Go to the album") { query = ""; album = s.albumId; tab(MusicTab.ALBUMS) })
                if (s.under.isNotBlank()) add(ContextMenuItem("More by ${s.under}") { query = ""; artist = BookText.plain(s.under); tab(MusicTab.ARTISTS) })
                add(ContextMenuItem("Open its folder") { runCatching { music.file(s.id)?.parentFile?.let { java.awt.Desktop.getDesktop().open(it) } } })
            }
            add(ContextMenuItem(if (many) "Remove these ${ids.size} from my music" else "Remove from my music") { takeOff(ids) })
        }
    }

    /** Off the list of music. The files stay where they are. */
    fun takeOff(ids: List<String>) {
        music.remove(ids)
        player.drop(ids.toSet())
        chosen = emptySet()
        syncSoon()
        say("${songs(ids.size)} removed. The files stay.") { putBack(ids) }
    }

    fun putBack(ids: List<String>) { music.remove(ids, on = false); syncSoon() }

    fun takeOut(p: Playlist, ids: List<String>) {
        val was = p.songs
        music.changePlaylist(p.id) { it.without(ids.toSet()) }
        chosen = emptySet()
        say("${songs(ids.size)} taken out of ${p.name}") { music.changePlaylist(p.id) { it.copy(songs = was) } }
    }
}

// ---------- Pictures ----------

@Composable
internal fun SongCover(music: Music, song: Song?, made: Int, modifier: Modifier, small: Boolean = true, round: Int = 8) {
    var img by remember(song?.albumId, small) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(song?.albumId, small, made) { if (img == null && song != null) img = BookCovers.load(music.cover(song, small)) }
    val i = img
    val shape = RoundedCornerShape(round.dp)
    if (i != null) Image(i, null, modifier.clip(shape), contentScale = ContentScale.Crop)
    else Box(modifier.clip(shape).background(tile(song?.albumId ?: "")), contentAlignment = Alignment.Center) { Text("♪", color = Color.White.copy(alpha = 0.85f), fontSize = 18.sp) }
}

/** A playlist's picture: four of its albums, or one when there aren't four. */
@Composable
internal fun Mosaic(music: Music, list: List<Song>, name: String, made: Int, modifier: Modifier) {
    val four = remember(list, made) { list.asSequence().distinctBy { it.albumId }.take(60).filter { music.cover(it).exists() }.take(4).toList() }
    val shape = RoundedCornerShape(10.dp)
    when {
        four.size == 4 -> Column(modifier.clip(shape)) {
            four.chunked(2).forEach { two -> Row(Modifier.weight(1f)) { two.forEach { key(it.albumId) { SongCover(music, it, made, Modifier.weight(1f).fillMaxHeight(), round = 0) } } } }
        }
        four.isNotEmpty() -> key(four[0].albumId) { SongCover(music, four[0], made, modifier, small = false, round = 10) }
        else -> Box(modifier.clip(shape).background(tile(name)), contentAlignment = Alignment.Center) { Text("♪", color = Color.White.copy(alpha = 0.85f), fontSize = 34.sp) }
    }
}

// ---------- The page ----------

/** The Music page: playlists, songs, albums, artists and genres, with the picked one on the right. */
@Composable
fun MusicPage(desk: MusicDesk) {
    val music = desk.music
    val d by music.data.collectAsState()
    val now by desk.player.now.collectAsState()
    val prefs by Prefs.flow.collectAsState()
    val scope = rememberCoroutineScope()
    val tab = if (prefs.musicForYou) MusicTab.FOR_YOU else prefs.musicTab
    var newMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { music.lookAgain() }
    LaunchedEffect(desk.said) { if (desk.said != null) { delay(12_000); desk.said = null } }

    val nowMs = remember(d.songs, d.plays, tab) { System.currentTimeMillis() }
    val rule = prefs.musicView.copy(words = desk.query)
    val playlist = d.playlist(desk.playlist) ?: d.playlists.firstOrNull()
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = 16.dp, top = 20.dp)) {
            PageTop("Music", desk.query, { desk.query = it; if (tab == MusicTab.FOR_YOU && it.isNotBlank()) desk.tab(MusicTab.PLAYLISTS) }, if (tab == MusicTab.PLAYLISTS || tab == MusicTab.FOR_YOU) "Search songs, artists and albums" else "Search ${tab.label.lowercase()}", widest = 340.dp) {
                OutlinedButton(onClick = { desk.foldersShown = !desk.foldersShown; desk.betweenShown = false }) { Text("Music folders", maxLines = 1, softWrap = false) }
                Box {
                    OutlinedButton(onClick = { newMenu = true }) { Text("New playlist ▾", maxLines = 1, softWrap = false) }
                    DropdownMenu(newMenu, onDismissRequest = { newMenu = false }) {
                        DropdownMenuItem(text = { Text("Pick the songs myself") }, onClick = { newMenu = false; desk.newPlaylist() })
                        DropdownMenuItem(text = { Text("One that fills itself, by filters") }, onClick = { newMenu = false; desk.tab(MusicTab.SONGS); desk.say("Tick filters on the right, then \"Save as a playlist\".") })
                        DropdownMenuItem(text = { Text("By beat, for a walk or a run") }, onClick = { newMenu = false; desk.beatShown = true; desk.twiceShown = false; desk.removedShown = false; desk.foldersShown = false; desk.betweenShown = false })
                        DropdownMenuItem(text = { Text("Import a Spotify list (.csv)") }, onClick = {
                            newMenu = false
                            scope.launch {
                                val f = FileWindows.file("Spotify list, saved with Exportify", FileKind.CSV) ?: return@launch
                                val got = withContext(Dispatchers.IO) { runCatching { music.importList(f) }.getOrNull() }
                                if (got != null) { desk.query = ""; desk.playlist = got.id; desk.listOrder = null; desk.missingShown = got.found == 0; desk.tab(MusicTab.PLAYLISTS) }
                                desk.say(
                                    when {
                                        got == null -> "${f.name} isn't a list of songs. Exportify makes the right kind."
                                        got.missing == 0 -> "You have all ${"%,d".format(got.found)}"
                                        // Short: there's little room beside the tabs.
                                        else -> "You have ${"%,d".format(got.found)} of ${"%,d".format(got.found + got.missing)}"
                                    },
                                )
                            }
                        })
                        DropdownMenuItem(text = { Text("Load a playlist file (.m3u)") }, onClick = {
                            newMenu = false
                            scope.launch {
                                val f = FileWindows.file("Playlist file", FileKind.PLAYLIST) ?: return@launch
                                val got = withContext(Dispatchers.IO) { runCatching { music.loadPlaylist(f) }.getOrNull() }
                                if (got?.id != null) { desk.playlist = got.id; desk.tab(MusicTab.PLAYLISTS) }
                                desk.say(
                                    when {
                                        got == null -> "Couldn't read ${f.name}."
                                        got.id == null -> "None of its songs are in your music folders."
                                        got.missing > 0 -> "${songs(got.found)} loaded. ${got.missing} ${if (got.missing == 1) "isn't" else "aren't"} in your music folders."
                                        else -> "${songs(got.found)} loaded."
                                    },
                                )
                            }
                        })
                    }
                }
            }
            val from = prefs.musicFolders.size
            Text(
                d.scanning ?: if (from == 0) "No music folder yet" else "${songs(d.songs.size)} from $from ${if (from == 1) "folder" else "folders"} · new files show up by themselves" + (d.counting?.let { " · counting beats, $it" } ?: ""),
                color = Quiet, fontSize = 13.sp,
            )
            val twice by produceState(0, d.files, d.hidden, d.apart, d.byId.keys) { value = withContext(Dispatchers.Default) { d.twice.size } }
            fun open(twice: Boolean, removed: Boolean) { desk.twiceShown = twice; desk.removedShown = removed; desk.beatShown = false; desk.foldersShown = false; desk.betweenShown = false }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (twice > 0 || d.hidden.isNotEmpty()) Text(
                    if (twice > 0) "${songs(twice)} you have more than once" else "Hidden copies ${"%,d".format(d.hidden.size)}", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { open(twice = !desk.twiceShown, removed = false) }.padding(vertical = 2.dp),
                )
                if (d.removed.isNotEmpty()) Text(
                    "Removed ${"%,d".format(d.removed.size)}", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { open(twice = false, removed = !desk.removedShown) }.padding(vertical = 2.dp),
                )
            }
            if (desk.beatShown) BeatPanel(desk, d) { desk.beatShown = false }
            if (desk.foldersShown || from == 0) MusicFolders(desk, d, prefs) { desk.foldersShown = false }
            if (desk.betweenShown) BetweenPanel(desk, d, prefs) { desk.betweenShown = false }
            Row(Modifier.padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicTab.entries.filter { it != MusicTab.PHONE || desk.linked || tab == it }.forEach { t -> Pill(t.label + if (t == MusicTab.PHONE && d.onPhone.isNotEmpty()) " ${"%,d".format(d.onPhone.size)}" else "", t == tab) { desk.tab(t) } }
                val note = desk.said
                Text(note?.first.orEmpty(), color = Indigo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                note?.second?.let { undo -> Text("Undo", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { undo(); desk.said = null }) }
                Pill("♪ Between podcasts" + if (d.between.on) ": on" else "", desk.betweenShown) { desk.betweenShown = !desk.betweenShown; desk.foldersShown = false }
            }
            if (desk.twiceShown) { TwicePage(desk, d, Modifier.weight(1f)) { desk.twiceShown = false }; return@Column }
            if (desk.removedShown) { RemovedPage(desk, d, Modifier.weight(1f)) { desk.removedShown = false }; return@Column }
            if (tab == MusicTab.SONGS && d.songs.isNotEmpty()) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val only = rule.picked[SongFacet.STARRED].orEmpty().isNotEmpty()
                val fame = rule.picked[SongFacet.KNOWN].orEmpty()
                fun known(k: Popularity.Known) = Prefs.change { p -> p.copy(musicView = p.musicView.let { it.copy(picked = if (fame == setOf(k.name)) it.picked - SongFacet.KNOWN else it.picked + (SongFacet.KNOWN to setOf(k.name))) }) }
                fun show(starred: Boolean) = Prefs.change { p -> p.copy(musicView = p.musicView.let { it.copy(picked = if (starred) it.picked + (SongFacet.STARRED to setOf(SongRule.STARRED)) else it.picked - SongFacet.STARRED) }) }
                Pill("All", !only && fame.isEmpty()) { Prefs.change { p -> p.copy(musicView = p.musicView.let { it.copy(picked = it.picked - SongFacet.STARRED - SongFacet.KNOWN) }) } }
                Pill("★ Starred ${"%,d".format(d.starred.count { it in d.byId })}", only) { show(!only) }
                if (remember(d.songs) { d.songs.any { it.listeners != null } }) Popularity.Known.entries.forEach { k -> Pill(k.label, k.name in fame) { known(k) } }
            }
            // A search on the playlists looks through all the music: a playlist is found by its songs, not kept from them.
            val found = desk.query.isNotBlank()
            val shown = when (tab) {
                MusicTab.SONGS -> remember(d.songs, d.plays, rule) { rule.apply(d.songs, d.plays, nowMs) }
                MusicTab.PLAYLISTS -> {
                    val own = remember(playlist, d.byId, d.plays) { playlist?.let(d::songs).orEmpty() }
                    val order = desk.listOrder
                    remember(own, found, desk.query, d.songs, order) { if (found) SongRule(words = desk.query).apply(d.songs, d.plays, nowMs) else order?.sorted(own, d.plays) ?: own }
                }
                MusicTab.PHONE -> remember(d.songs, d.wanted, d.onPhone, desk.query, rule.sort, rule.down) { SongRule(words = desk.query, sort = rule.sort, down = rule.down).apply(d.songs.filter { it.id in d.wanted || it.id in d.onPhone }, d.plays, nowMs) }
                else -> emptyList()
            }
            Box(Modifier.weight(1f)) {
                when (tab) {
                    MusicTab.FOR_YOU -> ForYouBody(desk, d, prefs)
                    MusicTab.SONGS -> {
                        LaunchedEffect(rule) { desk.songList.scrollToItem(0) }
                        LazyColumn(Modifier.fillMaxSize(), state = desk.songList) {
                            item(key = "head") { Head(SongCol.songs(desk.linked), rule) { s -> Prefs.change { it.copy(musicView = it.musicView.sortBy(s)) } } }
                            songRows(desk, d, now, shown, SongCol.songs(desk.linked))
                        }
                        if (shown.isEmpty() && d.songs.isNotEmpty()) Text(
                            if (d.starred.isEmpty() && !rule.picked[SongFacet.STARRED].isNullOrEmpty()) "No stars yet. Click one of the ☆ in front of a song." else "No songs fit.",
                            color = Quiet, modifier = Modifier.padding(top = 50.dp),
                        )
                    }
                    MusicTab.PHONE -> LazyColumn(Modifier.fillMaxSize()) {
                        item(key = "about") {
                            Text(
                                when {
                                    !desk.linked -> "Connect Dropbox in Settings first: that's how the PC and the phone find each other."
                                    shown.isEmpty() && desk.query.isBlank() -> "Nothing yet. Switch on \"Keep on the phone\" for a playlist, or right click a song, album or artist and send it."
                                    else -> phoneSummary(d)
                                },
                                color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp),
                            )
                            val space by PhoneSpace.state.collectAsState()
                            var spaceShown by remember { mutableStateOf(false) }
                            space?.let { s ->
                                TextButton(onClick = { spaceShown = true }, contentPadding = PaddingValues(0.dp)) { Text("Space on the phone: ${PhoneSpace.size(s.used)} used, ${PhoneSpace.size(s.free)} free", fontSize = 13.sp) }
                                if (spaceShown) PhoneSpaceDialog(s) { spaceShown = false }
                            }
                        }
                        if (shown.isNotEmpty()) {
                            item(key = "head") { Head(SongCol.list(true), rule) { s -> Prefs.change { it.copy(musicView = it.musicView.sortBy(s)) } } }
                            songRows(desk, d, now, shown, SongCol.list(true))
                        }
                    }
                    MusicTab.PLAYLISTS -> PlaylistsBody(desk, d, now, playlist, shown, found)
                    MusicTab.ALBUMS -> {
                        val albums = remember(d.songs) { Songs.albums(d.songs) }
                        val words = BookText.plain(desk.query)
                        val some = remember(albums, words) { albums.filter { words in BookText.plain(it.title + " " + it.artist) } }
                        Tiles(some, { it.id }) { a -> GroupTile(desk, d, a.title, listOfNotNull(a.artist.ifBlank { null }, a.year?.toString()).joinToString(" · "), a.songs, picked = desk.album == a.id, album = true) { desk.album = a.id; desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false } }
                    }
                    MusicTab.ARTISTS -> {
                        val groups = remember(d.songs) { Songs.artists(d.songs) }
                        val words = BookText.plain(desk.query)
                        val some = remember(groups, words) { groups.filter { words in BookText.plain(it.name) } }
                        Tiles(some, { BookText.plain(it.name) }) { g ->
                            val id = BookText.plain(g.name)
                            GroupTile(desk, d, artistName(g), listOfNotNull(g.albums.takeIf { it > 0 }?.let { "$it ${if (it == 1) "album" else "albums"}" }, songs(g.songs.size)).joinToString(" · "), g.songs, picked = desk.artist == id, album = false) { desk.artist = id; desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false }
                        }
                    }
                    MusicTab.GENRES -> GenresBody(desk, d)
                }
            }
            if (desk.chosen.isNotEmpty()) ChosenSongs(desk, d, shown, playlist.takeIf { tab == MusicTab.PLAYLISTS && desk.query.isBlank() })
        }
        when {
            desk.soundShown -> SoundPane(desk, prefs)
            desk.lyricsShown && now.song != null -> now.song?.let { LyricsPane(desk, it, now) }
            desk.queueShown && now.song != null -> QueuePane(desk, d, now)
            desk.twiceShown || desk.removedShown || desk.beatShown -> {}
            tab == MusicTab.SONGS -> if (d.songs.isNotEmpty()) SongFilters(desk, d, rule, nowMs)
            tab == MusicTab.PLAYLISTS -> if (playlist != null) key(playlist.id) { PlaylistPane(desk, d, playlist) }
            tab == MusicTab.ALBUMS -> remember(d.songs, desk.album) { Songs.albums(d.songs.filter { it.albumId == desk.album }).firstOrNull() }?.let { a ->
                key(a.id) { GroupPane(desk, d, now, a.title, listOfNotNull(a.artist.ifBlank { null }, a.year?.toString()), a.songs, album = true) }
            }
            tab == MusicTab.PHONE -> {}
            tab == MusicTab.FOR_YOU -> mixesOf(desk, d)?.firstOrNull { it.kind == desk.mix }?.let { m ->
                key(m.kind) { GroupPane(desk, d, now, m.kind.title, listOf(m.kind.about.replaceFirstChar { it.uppercase() }), m.songs, album = false, mix = true) }
            }
            tab == MusicTab.ARTISTS -> remember(d.songs, desk.artist) { Songs.artists(d.songs).firstOrNull { BookText.plain(it.name) == desk.artist } }?.let { g ->
                key(desk.artist) { GroupPane(desk, d, now, artistName(g), emptyList(), g.songs, album = false) }
            }
            else -> remember(d.songs, desk.genre) { genreSongs(d.songs, desk.genre) }?.let { (name, about, list) ->
                key(desk.genre) { GroupPane(desk, d, now, name, listOfNotNull(about), list, album = false) }
            }
        }
    }
    MusicDialogs(desk, d)
}

private fun artistName(g: SongGroup) = g.name.ifBlank { "Unknown artist" }

/** The questions the music screens ask, wherever they're asked from. */
@Composable
private fun MusicDialogs(desk: MusicDesk, d: MusicData) {
    desk.naming?.let { (title, start, done) ->
        // The suggested name is picked: typing puts another in its place.
        var name by remember(title, start) { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
        val focus = remember { FocusRequester() }
        fun ok() { if (name.text.isNotBlank()) { desk.naming = null; done(name.text.trim()) } }
        AlertDialog(
            containerColor = Color.White, onDismissRequest = { desk.naming = null }, title = { Text(title) },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Name") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { ok() }), modifier = Modifier.fillMaxWidth().focusRequester(focus).typing())
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            confirmButton = { Button(onClick = { ok() }, enabled = name.text.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { desk.naming = null }) { Text("Cancel") } },
        )
    }
    desk.adding?.let { ids ->
        val lists = d.playlists.filter { !it.fillsItself }
        AlertDialog(
            containerColor = Color.White, onDismissRequest = { desk.adding = null }, title = { Text("Add ${if (ids.size == 1) "\"${d.byId[ids[0]]?.title}\"" else songs(ids.size)} to", fontSize = 18.sp) },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(lists, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { desk.adding = null; desk.addTo(p, ids); desk.chosen = emptySet() }.padding(10.dp)) {
                            Text(p.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(songs(p.songs.size), color = Quiet, fontSize = 13.sp)
                        }
                    }
                    item { Text("New playlist", color = Accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { desk.adding = null; desk.newPlaylist(ids); desk.chosen = emptySet() }.padding(10.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { desk.adding = null }) { Text("Cancel") } },
        )
    }
}

// ---------- The phone ----------

/** "On phone", "Waiting", or null if it's only here. */
private fun phoneLabel(id: String, d: MusicData): String? = when {
    id in d.wanted -> if (id in d.onPhone) "On phone" else "Waiting"
    id in d.onPhone -> "Leaving"
    else -> null
}

/** What songs take on the phone: as they were sent, or about what a copy will be. */
private fun phoneBytes(list: List<Song>, d: MusicData): Long = list.sumOf { s -> d.sent[s.id]?.bytes ?: minOf(s.bytes, s.durationMs * 33) }

private fun phoneSize(list: List<Song>, d: MusicData): String = phoneBytes(list, d).let { if (it >= 1_000_000_000) "%.1f GB".format(it / 1e9) else "${(it / 1_000_000).coerceAtLeast(1)} MB" }

private fun phoneSummary(d: MusicData): String {
    val waiting = d.wanted.count { it !in d.onPhone }
    val there = "${songs(d.onPhone.size)} on the phone" + if (d.phoneBytes > 0) ", " + (if (d.phoneBytes >= 1_000_000_000) "%.1f GB".format(d.phoneBytes / 1e9) else "${d.phoneBytes / 1_000_000} MB") else ""
    return "$there." + if (waiting > 0) " ${songs(waiting)} waiting: they go while the phone is on your home Wi-Fi. If Windows asks, allow private networks." else ""
}

// ---------- Tables ----------

private enum class SongCol(val sort: SongSort?, val weight: Float) {
    TITLE(SongSort.TITLE, 2.3f), ARTIST(SongSort.ARTIST, 1.8f), ALBUM(SongSort.ALBUM, 1.8f), GENRE(SongSort.GENRE, 1.1f), YEAR(SongSort.YEAR, 0.7f), LENGTH(SongSort.LENGTH, 0.85f), FAME(SongSort.POPULARITY, 1.25f), BPM(SongSort.BPM, 0.6f), PLAYS(SongSort.PLAYS, 0.6f), PHONE(null, 0.8f);

    companion object {
        fun songs(phone: Boolean) = entries.filter { it != PHONE || phone }
        val MISSING = listOf(TITLE, ARTIST, ALBUM, LENGTH)
        fun list(phone: Boolean) = listOf(TITLE, ARTIST, ALBUM, LENGTH, FAME, BPM, PLAYS) + listOfNotNull(PHONE.takeIf { phone })
    }
}

@Composable
private fun Head(cols: List<SongCol>, order: SongRule?, stars: Boolean = true, onSort: (SongSort) -> Unit) = Column {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (stars) (order?.sort == SongSort.STARS).let { on ->
            Text("Stars" + if (on) (if (order?.down == true) " ↓" else " ↑") else "", color = if (on) Indigo else Quiet, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                modifier = Modifier.width(85.dp).clickable { onSort(SongSort.STARS) }.padding(vertical = 4.dp))
        }
        Spacer(Modifier.width(56.dp))
        cols.forEach { c ->
            val on = c.sort != null && order?.sort == c.sort
            Text(
                (c.sort?.label ?: "Phone") + if (on) (if (order.down) " ↓" else " ↑") else "", color = if (on) Indigo else Quiet, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                modifier = Modifier.weight(c.weight).clickable(enabled = c.sort != null) { c.sort?.let(onSort) }.padding(vertical = 4.dp),
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Border))
}

/** One line for each song. A click picks it (Ctrl and Shift for more), two clicks play it and what's under it. */
private fun LazyListScope.songRows(desk: MusicDesk, d: MusicData, now: MusicNow, list: List<Song>, cols: List<SongCol>, inList: Playlist? = null) =
    items(list, key = { it.id }) { s ->
        val play = { desk.player.play(list.map { it.id }, s.id) }
        ContextMenuArea(items = { desk.menu(s, d, inList, play) }) { SongLine(desk, d, now, s, list, cols, play) }
    }

@Composable
private fun SongLine(desk: MusicDesk, d: MusicData, now: MusicNow, s: Song, list: List<Song>, cols: List<SongCol>, onPlay: () -> Unit) {
    val on = now.song?.id == s.id
    val keys = LocalWindowInfo.current
    val hover = remember { MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    var clickedAt by remember { mutableStateOf(0L) }
    fun click() {
        val m = keys.keyboardModifiers
        val t = System.currentTimeMillis()
        when {
            m.isShiftPressed && desk.anchor != null -> {
                val a = list.indexOfFirst { it.id == desk.anchor }
                val b = list.indexOfFirst { it.id == s.id }
                if (a >= 0) desk.chosen = desk.chosen + list.subList(minOf(a, b), maxOf(a, b) + 1).map { it.id } else desk.chosen = setOf(s.id)
            }
            m.isCtrlPressed || m.isMetaPressed -> { desk.chosen = if (s.id in desk.chosen) desk.chosen - s.id else desk.chosen + s.id; desk.anchor = s.id }
            t - clickedAt < 450 -> { desk.chosen = emptySet(); onPlay() }
            else -> { desk.chosen = if (desk.chosen == setOf(s.id)) emptySet() else setOf(s.id); desk.anchor = s.id }
        }
        clickedAt = t
    }
    Column(Modifier.hoverable(hover).background(if (s.id in desk.chosen) Soft else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().clickable { click() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Stars(d.given[s.id] ?: 0) { desk.star(listOf(s.id), it) }
            Box(Modifier.padding(start = 6.dp).size(36.dp).clickable { if (on) desk.player.toggle() else onPlay() }) {
                SongCover(desk.music, s, d.coversMade, Modifier.size(36.dp), round = 6)
                if (over || on) Box(Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x992E2A6B)), contentAlignment = Alignment.Center) { Text(if (on && now.playing) "❚❚" else "▶", color = Color.White, fontSize = 12.sp) }
            }
            Spacer(Modifier.width(14.dp))
            cols.forEach { c ->
                val text = when (c) {
                    SongCol.TITLE -> s.title
                    SongCol.ARTIST -> s.artist
                    SongCol.ALBUM -> s.album
                    SongCol.GENRE -> s.genres.joinToString(", ")
                    SongCol.YEAR -> s.year?.toString().orEmpty()
                    SongCol.LENGTH -> clock(s.durationMs)
                    SongCol.FAME -> ""
                    SongCol.BPM -> s.bpm?.roundToInt()?.toString().orEmpty()
                    SongCol.PLAYS -> "${d.plays[s.id]?.count ?: 0}"
                    SongCol.PHONE -> phoneLabel(s.id, d).orEmpty()
                }
                Row(Modifier.weight(c.weight).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (c == SongCol.FAME) { FameBar(s.popularity); return@Row }
                    Text(
                        text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (c == SongCol.TITLE) FontWeight.Medium else FontWeight.Normal,
                        color = if (s.id in d.away) Quiet else if (on && c == SongCol.TITLE) Accent else Color.Unspecified, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (c == SongCol.TITLE && s.id in d.never) Text("not in mixes", color = Quiet, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.6f)))
    }
}

/** What can be done with the picked songs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChosenSongs(desk: MusicDesk, d: MusicData, shown: List<Song>, inList: Playlist?) {
    // In the order they're on the page.
    val list = shown.filter { it.id in desk.chosen }
    val ids = list.map { it.id }
    if (list.isEmpty()) return
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (list.size == 1) "\"${list[0].title}\" picked" else "${songs(list.size)} picked · ${hm(list.sumOf { it.durationMs })}", fontWeight = FontWeight.SemiBold, color = Indigo, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 6.dp))
        Button(onClick = { desk.adding = ids }) { Text("Add to playlist") }
        OutlinedButton(onClick = { desk.player.play(ids, shuffle = false); desk.chosen = emptySet() }) { Text("Play") }
        OutlinedButton(onClick = { desk.player.playNext(ids); desk.chosen = emptySet() }) { Text("Play next") }
        OutlinedButton(onClick = { desk.afterPodcast(ids); desk.chosen = emptySet() }) { Text("After the podcast") }
        Stars(ids.map { d.given[it] ?: 0 }.distinct().singleOrNull() ?: 0, 19, Modifier.align(Alignment.CenterVertically)) { desk.star(ids, it) }
        desk.sendItem(ids, d)?.let { (label, act) -> OutlinedButton(onClick = { act(); desk.chosen = emptySet() }) { Text(label) } }
        if (inList != null && !inList.fillsItself) {
            if (desk.listOrder == null) {
                OutlinedButton(onClick = { desk.music.changePlaylist(inList.id) { it.moved(ids.toSet(), -1) } }) { Text("↑") }
                OutlinedButton(onClick = { desk.music.changePlaylist(inList.id) { it.moved(ids.toSet(), 1) } }) { Text("↓") }
            }
            OutlinedButton(onClick = { desk.takeOut(inList, ids) }) { Text("Take out") }
        }
        OutlinedButton(onClick = { desk.takeOff(ids) }) { Text("Remove from my music") }
        if (list.size < shown.size) TextButton(onClick = { desk.chosen = shown.mapTo(HashSet()) { it.id } }) { Text("Pick all ${"%,d".format(shown.size)}") }
        TextButton(onClick = { desk.chosen = emptySet() }) { Text("Pick none") }
    }
}

// ---------- Playlists ----------

@Composable
private fun PlaylistsBody(desk: MusicDesk, d: MusicData, now: MusicNow, picked: Playlist?, shown: List<Song>, found: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val list = picked?.let { d.imports[it.id] }.takeIf { !found }
    val lacking = remember(list, d.byId) { list?.missing(d.byId).orEmpty() }
    var order by remember(picked?.id) { mutableStateOf<SongRule?>(null) }
    var have by remember(picked?.id) { mutableStateOf<ListedSong?>(null) }
    val across = (maxWidth / 176.dp).toInt().coerceIn(2, 8)
    LazyColumn(Modifier.fillMaxSize(), state = desk.playlistList) {
        if (!found) items(d.playlists.chunked(across)) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p -> key(p.id) { PlaylistTile(desk, d, p, p.id == picked?.id, Modifier.weight(1f)) } }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (d.playlists.isEmpty() && !found && d.songs.isNotEmpty()) item { Text("No playlists yet. \"New playlist\" makes one, or pick songs on the Songs page and add them to one.", color = Quiet, modifier = Modifier.padding(vertical = 16.dp)) }
        if (found || picked != null) {
            item(key = "title") {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (found) "Found in all your music" else picked!!.name, fontWeight = FontWeight.SemiBold, color = Indigo, fontSize = 16.sp)
                    if (!found && desk.listOrder != null) Text("Its own order", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { desk.listOrder = null })
                    if (list != null) {
                        Pill("In your music ${"%,d".format(shown.size)}", !desk.missingShown) { desk.missingShown = false }
                        Pill("Don't have ${"%,d".format(lacking.size)}", desk.missingShown) { desk.missingShown = true; desk.chosen = emptySet() }
                    }
                }
            }
            if (list != null && desk.missingShown) { missingSongs(desk, picked!!, list, lacking, order, { order = it }) { have = it }; return@LazyColumn }
            if (shown.isNotEmpty()) item(key = "head") { Head(SongCol.list(desk.linked), desk.listOrder.takeIf { !found }) { s -> if (!found) desk.listOrder = desk.listOrder?.sortBy(s) ?: SongRule(sort = s, down = s.downFirst) } }
            else item(key = "none") {
                Text(
                    if (found) "No songs fit." else if (picked!!.fillsItself) "No songs fit its filters now." else if (list != null) "None of the songs on this list are in your music yet. They come in here by themselves when you add the files." else "Nothing in it yet. Pick songs on the Songs page, then \"Add to playlist\".",
                    color = Quiet, modifier = Modifier.padding(vertical = 10.dp),
                )
            }
            songRows(desk, d, now, shown, SongCol.list(desk.linked), picked.takeIf { !found })
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
    have?.let { s -> PickOne(d, "Which song is \"${s.title}\"?", s.title, onClose = { have = null }) { mine -> have = null; desk.music.haveIt(picked!!.id, s.key, mine.id); desk.say("${mine.title} is in ${picked.name} now") } }
}

/** What's on a Spotify list and not in your music. */
private fun LazyListScope.missingSongs(desk: MusicDesk, p: Playlist, list: ImportedList, lacking: List<ListedSong>, order: SongRule?, onOrder: (SongRule) -> Unit, onHave: (ListedSong) -> Unit) {
    val hidden = list.songs.filter { it.hidden }
    item(key = "missing about") {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (lacking.isEmpty()) "You have every song on this list." else "On the Spotify list, but not in your music folders. When you add the files, they go into the playlist by themselves.",
                color = Quiet, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            if (hidden.isNotEmpty()) Text("Show ${hidden.size} you left out", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { desk.music.hideMissing(p.id, hidden.mapTo(HashSet()) { it.key }, false) })
            if (lacking.isNotEmpty()) Text("Copy this list", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable {
                desk.say(if (copyText(lacking.joinToString("\n") { it.said })) "${songs(lacking.size)} copied, one on each line" else "Couldn't copy: another program has the clipboard. Try again.")
            })
        }
    }
    if (lacking.isEmpty()) return
    item(key = "missing head") { Head(SongCol.MISSING, order, stars = false) { s -> onOrder(order?.sortBy(s) ?: SongRule(sort = s, down = s.downFirst)) } }
    val sorted = when (order?.sort) {
        SongSort.TITLE -> lacking.sortedBy { BookText.plain(it.title) }
        SongSort.ARTIST -> lacking.sortedBy { MusicText.order(it.artist) }
        SongSort.ALBUM -> lacking.sortedBy { MusicText.order(it.album) }
        SongSort.LENGTH -> lacking.sortedBy { it.durationMs }
        else -> lacking
    }.let { if (order?.down == true) it.reversed() else it }
    items(sorted, key = { "missing " + it.key }) { s ->
        val menu = listOfNotNull(
            s.spotify?.let { url -> "Open in Spotify" to { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }; Unit } },
            "Copy artist and title" to { desk.say(if (copyText(s.said)) "Copied: ${s.said}" else "Couldn't copy: another program has the clipboard. Try again.") },
            "I have it, under another name" to { onHave(s) },
            "I don't want it" to { desk.music.hideMissing(p.id, setOf(s.key), true); desk.say("${s.title} left out") { desk.music.hideMissing(p.id, setOf(s.key), false) } },
        )
        ContextMenuArea(items = { menu.map { (label, act) -> ContextMenuItem(label, act) } }) {
            var more by remember { mutableStateOf(false) }
            Column {
                Row(Modifier.fillMaxWidth().clickable { more = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(start = 6.dp, end = 14.dp).size(36.dp).border(1.dp, Border, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        Text("⋯", color = Quiet)
                        DropdownMenu(more, onDismissRequest = { more = false }) { menu.forEach { (label, act) -> DropdownMenuItem(text = { Text(label) }, onClick = { more = false; act() }) } }
                    }
                    SongCol.MISSING.forEach { c ->
                        val text = when (c) { SongCol.TITLE -> s.title; SongCol.ARTIST -> s.artist; SongCol.ALBUM -> s.album; else -> if (s.durationMs > 0) clock(s.durationMs) else "" }
                        Text(text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (c == SongCol.TITLE) FontWeight.Medium else FontWeight.Normal, color = if (c == SongCol.TITLE) Color.Unspecified else Quiet, modifier = Modifier.weight(c.weight).padding(end = 8.dp))
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.6f)))
            }
        }
    }
    item(key = "missing end") { Spacer(Modifier.height(12.dp)) }
}

private val ListedSong.said: String get() = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" - ")
/** Its page at Spotify, which opens their app where that's installed. */
private val ListedSong.spotify: String? get() = key.removePrefix("spotify:track:").takeIf { it != key && it.isNotEmpty() && it.all(Char::isLetterOrDigit) }?.let { "https://open.spotify.com/track/$it" }

/** Finds one song of yours. */
@Composable
private fun PickOne(d: MusicData, title: String, start: String, onClose: () -> Unit, onPick: (Song) -> Unit) {
    var words by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val list = remember(words.text, d.songs) { SongRule(words = words.text).apply(d.songs, d.plays, 0).take(300) }
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose, title = { Text(title, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                val focus = remember { FocusRequester() }
                OutlinedTextField(words, { words = it }, singleLine = true, placeholder = { Text("Search songs, artists and albums") }, modifier = Modifier.fillMaxWidth().focusRequester(focus).typing())
                LaunchedEffect(Unit) { focus.requestFocus() }
                LazyColumn(Modifier.padding(top = 8.dp).height(300.dp)) {
                    if (list.isEmpty()) item { Text("No songs found. Try only the artist, or one word of the title.", color = Quiet, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                    items(list, key = { it.id }) { s ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(s.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(s.artist, s.album).filter { it.isNotBlank() }.joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(clock(s.durationMs), color = Quiet, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun PlaylistTile(desk: MusicDesk, d: MusicData, p: Playlist, picked: Boolean, modifier: Modifier) {
    val list = remember(p, d.byId, d.plays) { d.songs(p) }
    Box(modifier) { ContextMenuArea(items = { playlistMenu(desk, d, p, list).map { (label, act) -> ContextMenuItem(label, act) } }) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (picked) Soft else Color.Transparent).clickable { desk.playlist = p.id; desk.listOrder = null; desk.missingShown = false; desk.chosen = emptySet(); desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false }.padding(8.dp)) {
            Box {
                Mosaic(desk.music, list, p.name, d.coversMade, Modifier.fillMaxWidth().aspectRatio(1f))
                if (list.isNotEmpty()) PlayDot(false) { desk.player.play(list.map { it.id }) }
            }
            Text(p.name, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(if (p.fillsItself) "Fills itself · ${"%,d".format(list.size)}" else d.missing(p.id).size.let { no -> if (no > 0) "%,d of %,d songs".format(list.size, list.size + no) else songs(list.size) }, color = Quiet, fontSize = 12.sp, maxLines = 1)
            val marks = listOfNotNull("On the phone".takeIf { d.shared.keeps(p.id) }, "Between podcasts".takeIf { d.between.uses(p.id) })
            if (marks.isNotEmpty()) Text(marks.joinToString(" · "), color = Accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } }
}

private fun playlistMenu(desk: MusicDesk, d: MusicData, p: Playlist, list: List<Song>): List<Pair<String, () -> Unit>> = buildList {
    val ids = list.map { it.id }
    if (ids.isNotEmpty()) {
        add("Play next" to { desk.player.playNext(ids) })
        add("Add its songs to another playlist" to { desk.adding = ids })
        desk.partsItem(ids, d, listOf(MusicFiles.listKey(p.id)))?.let(::add)
    }
    add("Rename" to { desk.naming = Triple("Rename the playlist", p.name) { name -> desk.music.changePlaylist(p.id) { it.copy(name = name) } } })
    p.rule?.let { r ->
        add("Change its filters" to {
            Prefs.change { it.copy(musicView = r.copy(words = "")) }
            desk.query = r.words
            desk.tab(MusicTab.SONGS)
            desk.editing = p.id
        })
        if (ids.isNotEmpty()) add("Keep it as it is now, as a list of its own" to { desk.playlist = desk.music.newPlaylist(p.name, ids) })
    }
    add("Remove the playlist" to { desk.removePlaylist(p) })
}

@Composable
private fun PlaylistPane(desk: MusicDesk, d: MusicData, p: Playlist) = Pane {
    val list = remember(p, d.byId, d.plays) { d.songs(p) }
    var more by remember { mutableStateOf(false) }
    Row {
        Mosaic(desk.music, list, p.name, d.coversMade, Modifier.size(120.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(p.name, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("${songs(list.size)} · ${hm(list.sumOf { it.durationMs })}", color = Quiet, fontSize = 13.sp)
            Text(p.rule?.let { "Fills itself: ${it.label}" } ?: d.imports[p.id]?.let { l -> "From a Spotify list. Import \"${l.from}\" again to update it." } ?: "You made this playlist", color = Quiet, fontSize = 13.sp)
            val off = p.songs.count { it !in d.byId }
            if (off > 0) Text("$off more not in your folders now", color = Quiet, fontSize = 12.sp)
        }
    }
    PlayRow(desk, list.map { it.id }) {
        Box {
            TextButton(onClick = { more = true }) { Text("⋯") }
            DropdownMenu(more, onDismissRequest = { more = false }) { playlistMenu(desk, d, p, list).forEach { (label, act) -> DropdownMenuItem(text = { Text(label) }, onClick = { more = false; act() }) } }
        }
    }
    if (desk.linked) {
        val keep = d.shared.keeps(p.id)
        val there = list.count { it.id in d.onPhone }
        Column(Modifier.fillMaxWidth().padding(top = 14.dp).background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep on the phone", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(keep, onCheckedChange = { desk.sendList(p, it) })
            }
            Text(
                if (keep) "$there of ${list.size} songs are there. Songs you add follow by themselves over your home Wi-Fi, and ones you take out leave the phone."
                else "About ${phoneSize(list, d)} on the phone. Lossless files go as smaller copies.",
                color = Quiet, fontSize = 13.sp,
            )
        }
    }
    val b = d.between
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Play between podcasts", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(b.uses(p.id), onCheckedChange = { on -> desk.music.setBetween(b.use(p.id, on)) })
        }
        Text(if (b.uses(p.id)) b.label + "." else if (b.on && !b.inOrder && b.from.isEmpty()) "The mix is made from all your music now. Switch this on for songs from here only." else "Songs from this playlist play when an episode ends, before the next one.", color = Quiet, fontSize = 13.sp)
        Text("Change", color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.clickable { desk.betweenShown = true; desk.foldersShown = false }.padding(vertical = 4.dp))
    }
}

// ---------- Albums, artists, genres ----------

/** The big groups of genres, or what's in the one that's opened. */
@Composable
private fun GenresBody(desk: MusicDesk, d: MusicData) {
    val groups = remember(d.songs) { Genres.groups(d.songs) }
    val open = groups.firstOrNull { it.key == desk.genreGroup && it.genres.size > 1 }
    val words = BookText.plain(desk.query)
    @Composable fun Group(g: GenreGroup) = GroupTile(desk, d, g.label, songs(g.songs.size) + if (g.genres.size > 1) " · ${g.genres.size} genres" else "", g.songs, picked = desk.genre == g.key, album = false) {
        desk.genre = g.key; desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false
        if (g.genres.size > 1) { desk.query = ""; desk.genreGroup = g.key }
    }
    @Composable fun Genre(g: SongGroup, family: GenreFamily) = GroupTile(desk, d, Genres.label(g.name, family), songs(g.songs.size), g.songs, picked = desk.genre == Genres.plain(g.name), album = false) { desk.genre = Genres.plain(g.name); desk.queueShown = false; desk.soundShown = false; desk.lyricsShown = false }
    when {
        // A search looks through all of them, however deep.
        words.isNotEmpty() -> {
            val some = remember(groups, words) { groups.filter { words in BookText.plain(it.label) } to groups.filter { it.genres.size > 1 }.flatMap { g -> g.genres.filter { words in Genres.plain(it.name) }.map { it to g.family!! } } }
            Tiles(some.first + some.second, { x -> if (x is GenreGroup) x.key else Genres.plain((x as Pair<*, *>).first.let { it as SongGroup }.name) }) { x ->
                if (x is GenreGroup) Group(x) else (x as Pair<*, *>).let { (g, f) -> Genre(g as SongGroup, f as GenreFamily) }
            }
        }
        open == null -> Tiles(groups, { it.key }) { Group(it) }
        else -> Column {
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("‹ All genres", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { desk.genreGroup = null }.padding(horizontal = 6.dp, vertical = 6.dp))
                Text(open.label, color = Indigo, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { desk.genre = open.key }.padding(horizontal = 6.dp, vertical = 6.dp))
                Text("${songs(open.songs.size)} · ${open.genres.size} genres", color = Quiet, fontSize = 13.sp)
            }
            Tiles(open.genres, { Genres.plain(it.name) }) { Genre(it, open.family!!) }
        }
    }
}

/** The name, what's said under it, and the songs of a genre or a big group of them. */
private fun genreSongs(songs: List<Song>, key: String?): Triple<String, String?, List<Song>>? {
    if (key == null) return null
    val groups = Genres.groups(songs)
    groups.firstOrNull { it.key == key }?.let { g -> return Triple(g.label, if (g.genres.size > 1) g.genres.joinToString(", ") { it.name } else null, g.songs) }
    for (g in groups) g.genres.firstOrNull { Genres.plain(it.name) == key }?.let { return Triple(it.name, "In ${g.family!!.label}", it.songs) }
    return null
}

@Composable
private fun <T> Tiles(list: List<T>, id: (T) -> String, tile: @Composable (T) -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(list, key = id) { tile(it) } }

@Composable
private fun GroupTile(desk: MusicDesk, d: MusicData, name: String, about: String, list: List<Song>, picked: Boolean, album: Boolean, onClick: () -> Unit) =
    ContextMenuArea(items = { groupMenu(desk, d, list).map { (label, act) -> ContextMenuItem(label, act) } }) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (picked) Soft else Color.Transparent).clickable(onClick = onClick).padding(8.dp)) {
            Box {
                if (album) SongCover(desk.music, list.first(), d.coversMade, Modifier.fillMaxWidth().aspectRatio(1f), small = false, round = 10)
                else Mosaic(desk.music, list, name, d.coversMade, Modifier.fillMaxWidth().aspectRatio(1f))
                PlayDot(false) { desk.player.play(list.map { it.id }) }
            }
            Text(name, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(about, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

private fun groupMenu(desk: MusicDesk, d: MusicData, list: List<Song>): List<Pair<String, () -> Unit>> {
    val ids = list.map { it.id }
    return listOfNotNull(
        "Play" to { desk.player.play(ids) },
        "Play next" to { desk.player.playNext(ids) },
        "Add to the end of what's playing" to { desk.player.addToQueue(ids) },
        "Add to a playlist" to { desk.adding = ids },
        desk.sendItem(ids, d),
        "Never in random mixes" to { desk.music.setNever(ids, true); desk.say("${songs(ids.size)} left out of random mixes") { desk.music.setNever(ids, false) } },
        "Remove from my music" to { desk.takeOff(ids) },
    )
}

@Composable
private fun GroupPane(desk: MusicDesk, d: MusicData, now: MusicNow, name: String, about: List<String>, list: List<Song>, album: Boolean, /** Songs from all over: each has its artist. */ mix: Boolean = false) = Pane(scroll = false) {
    var more by remember { mutableStateOf(false) }
    Row {
        if (album) SongCover(desk.music, list.first(), d.coversMade, Modifier.size(120.dp), small = false, round = 10) else Mosaic(desk.music, list, name, d.coversMade, Modifier.size(120.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(name, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            about.forEach { Text(it, color = Quiet, fontSize = 13.sp, maxLines = if (mix) 3 else 2, overflow = TextOverflow.Ellipsis) }
            Text("${songs(list.size)} · ${hm(list.sumOf { it.durationMs })}", color = Quiet, fontSize = 13.sp)
        }
    }
    PlayRow(desk, list.map { it.id }) {
        Box {
            TextButton(onClick = { more = true }) { Text("⋯") }
            DropdownMenu(more, onDismissRequest = { more = false }) { groupMenu(desk, d, list).drop(1).forEach { (label, act) -> DropdownMenuItem(text = { Text(label) }, onClick = { more = false; act() }) } }
        }
    }
    val ids = remember(list) { list.map { it.id } }
    LazyColumn(Modifier.padding(top = 10.dp).weight(1f)) {
        itemsIndexed(list, key = { _, s -> s.id }) { i, s ->
            Column {
                if (!album && !mix && s.album.isNotBlank() && (i == 0 || list[i - 1].albumId != s.albumId)) Text(listOfNotNull(s.album, s.year?.toString()).joinToString(" · "), color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                val play = { desk.player.play(ids, s.id) }
                ContextMenuArea(items = { desk.menu(s, d, playHere = play) }) {
                    ShortLine(if (mix) "${i + 1}" else if (s.track > 0) "${s.track}" else "♪", s.title, clock(s.durationMs), on = now.song?.id == s.id, about = s.artist.takeIf { mix || album && about.firstOrNull() != it }) { if (now.song?.id == s.id) desk.player.toggle() else play() }
                }
            }
        }
    }
}

@Composable
private fun ShortLine(lead: String, title: String, end: String, on: Boolean, about: String? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) Soft else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (on) "▶" else lead, color = if (on) Accent else Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.width(26.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (on) Accent else Color.Unspecified, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            if (!about.isNullOrBlank()) Text(about, color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(end, color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
    }

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PlayDot(on: Boolean, onClick: () -> Unit) = Box(
    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(34.dp).background(Indigo, CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center,
) { Text(if (on) "❚❚" else "▶", color = Color.White, fontSize = 13.sp) }

@Composable
private fun PlayRow(desk: MusicDesk, ids: List<String>, more: @Composable RowScope.() -> Unit) = Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Button(onClick = { desk.player.play(ids, shuffle = false) }, enabled = ids.isNotEmpty()) { Text("▶ Play") }
    OutlinedButton(onClick = { desk.player.play(ids, shuffle = true) }, enabled = ids.isNotEmpty()) { Text("Shuffle") }
    more()
}

@Composable
internal fun Pane(width: Int = 330, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.width(width.dp).fillMaxHeight().background(Color.White).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(16.dp), content = content)

// ---------- The sound ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoundPane(desk: MusicDesk, prefs: PlayerPrefs) = Pane(width = 300) {
    val eq = prefs.musicEq
    fun change(to: MusicEq) = Prefs.change { it.copy(musicEq = to) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Sound", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { desk.soundShown = false }) { Text("Close") }
    }
    val playing by desk.player.now.collectAsState()
    playing.song?.let { PartsPanel(desk, it) }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("EQ", fontWeight = FontWeight.SemiBold)
            Text("For all music on this PC", color = Quiet, fontSize = 13.sp)
        }
        Switch(eq.on, onCheckedChange = { on -> change(eq.copy(on = on)) })
    }
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EqPreset.entries.forEach { p -> Pill(p.label, eq.on && eq.preset == p) { change(eq.copy(on = true, preset = p)) } }
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        eq.bands.forEachIndexed { i, db -> Band(MusicEq.name(i), db, eq.on, Modifier.weight(1f)) { v -> Prefs.change { it.copy(musicEq = it.musicEq.with(i, v)) } } }
    }
    Text("Low sounds are on the left, high ones on the right.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    Box(Modifier.padding(vertical = 16.dp).fillMaxWidth().height(1.dp).background(Border))
    Text("From one song to the next", fontWeight = FontWeight.SemiBold)
    FlowRow(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Join.entries.forEach { j -> Pill(j.label, prefs.musicJoin == j) { Prefs.change { it.copy(musicJoin = j) } } }
    }
    Text("No gap joins songs the way the album does. Blend fades one into the other over 5 seconds, but not inside an album that runs on. Short pause leaves 2 seconds of quiet.", color = Quiet, fontSize = 13.sp)
}

/** An upright slider for one band, in whole dB. */
@Composable
private fun Band(name: String, db: Float, on: Boolean, modifier: Modifier, onChange: (Float) -> Unit) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    val v = db.roundToInt()
    val now by rememberUpdatedState(onChange)
    Text(if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0", color = Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false)
    Canvas(
        Modifier.padding(vertical = 4.dp).fillMaxWidth().height(130.dp)
            .semantics { contentDescription = "$name Hz"; stateDescription = "$v dB" }
            .pointerInput(Unit) {
                fun at(y: Float) { val r = 9.dp.toPx(); now((((1 - (y - r) / (size.height - 2 * r)) * 2 - 1) * MusicEq.MOST).coerceIn(-MusicEq.MOST, MusicEq.MOST).roundToInt().toFloat()) }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    at(down.position.y)
                    drag(down.id) { it.consume(); at(it.position.y) }
                }
            },
    ) {
        val r = 9.dp.toPx()
        val x = size.width / 2
        val y = r + (1 - (db / MusicEq.MOST + 1) / 2) * (size.height - 2 * r)
        drawLine(Color(0xFFDAD6EE), Offset(x, r), Offset(x, size.height - r), 4.dp.toPx(), StrokeCap.Round)
        drawCircle(if (on) Accent else Color(0xFFA9A5C4), r, Offset(x, y))
    }
    Text(name, color = Quiet, fontSize = 12.sp, maxLines = 1, softWrap = false)
}

// ---------- What's playing next ----------

@Composable
private fun QueuePane(desk: MusicDesk, d: MusicData, now: MusicNow) = Pane(scroll = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Playing next", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { desk.queueShown = false }) { Text("Close") }
    }
    val left = now.queue.drop(now.index)
    Text("${songs((left.size - 1).coerceAtLeast(0))} to come · ${hm(left.sumOf { d.byId[it]?.durationMs ?: 0 } - now.positionMs)}" + (now.then?.takeIf { it.isNotBlank() }?.let { ", then \"$it\"" } ?: ""), color = Quiet, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    LazyColumn(Modifier.padding(top = 8.dp).weight(1f)) {
        itemsIndexed(left) { i, id ->
            val s = d.byId[id] ?: return@itemsIndexed
            val at = now.index + i
            ContextMenuArea(items = { (if (i > 0) listOf(ContextMenuItem("Take out of the queue") { desk.player.dequeue(at) }) else emptyList()) + desk.menu(s, d).drop(1) }) {
                ShortLine("${i}", s.title, clock(s.durationMs), on = i == 0, about = s.artist) { if (i == 0) desk.player.toggle() else desk.player.jump(at) }
            }
        }
    }
    if (left.size > 2) TextButton(onClick = { val ids = left; desk.newPlaylist(ids) }) { Text("Save as a playlist") }
}

// ---------- Filters ----------

@Composable
private fun SongFilters(desk: MusicDesk, d: MusicData, rule: SongRule, nowMs: Long) = Column(
    Modifier.width(230.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
) {
    fun change(to: SongRule) = Prefs.change { it.copy(musicView = to.copy(words = "")) }
    val options = remember(d.songs, d.plays, rule) { rule.options(d.songs, d.plays, nowMs) }
    val editing = d.playlist(desk.editing)?.takeIf { it.fillsItself }
    var whole by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(emptySet<String>()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Filters", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (rule.filtering || rule.limit != null) Text("Clear all", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { change(rule.copy(picked = emptyMap(), limit = null)); desk.query = "" })
    }
    // The stars first: they're what one looks for most.
    options.entries.sortedBy { it.key != SongFacet.STARRED }.forEach { (f, list) ->
        if (list.isEmpty()) return@forEach
        Text(f.label, color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        val inside = list.filter { it.under != null }.groupBy { it.under }
        val tops = list.filter { it.under == null }
        val few = if (whole || tops.size <= 9) tops else tops.filterIndexed { i, o -> i < 8 || o.on || inside[o.key].orEmpty().any { it.on } }
        few.forEach { o ->
            val within = inside[o.key].orEmpty()
            // A ticked genre is never out of sight.
            val open = o.key in opened || within.any { it.on }
            FilterRow(o, open.takeIf { within.isNotEmpty() }, onOpen = { opened = if (open) opened - o.key else opened + o.key }) { change(rule.toggle(f, o.key)) }
            if (open) within.forEach { i -> Box(Modifier.padding(start = 22.dp)) { FilterRow(i.copy(on = i.on || o.on)) { change(rule.toggle(f, i.key)) } } }
        }
        if (few.size < tops.size) Text("${tops.size - few.size} more", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { whole = true }.padding(vertical = 3.dp))
    }
    Text("At most", color = Indigo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    Picker(rule.limit?.let { songs(it) } ?: "Every song that fits", listOf<Int?>(null, 25, 50, 100, 200).map { n -> n to (n?.let { songs(it) } ?: "Every song that fits") }) { change(rule.copy(limit = it)) }
    if (rule.limit != null) Text("From the top of the list, in the order it has now.", color = Quiet, fontSize = 12.sp)
    Spacer(Modifier.height(14.dp))
    if (editing != null) {
        Button(onClick = {
            desk.music.changePlaylist(editing.id) { it.copy(rule = rule) }
            desk.editing = null; desk.query = ""; desk.playlist = editing.id
            desk.tab(MusicTab.PLAYLISTS)
            desk.say("${editing.name} changed") { desk.music.changePlaylist(editing.id) { it.copy(rule = editing.rule) } }
        }) { Text("Save ${editing.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        TextButton(onClick = { desk.editing = null }) { Text("Leave it as it was") }
    } else if (rule.filtering || rule.limit != null) {
        OutlinedButton(onClick = {
            desk.naming = Triple("Save as a playlist", rule.label.takeIf { it.length < 40 }.orEmpty()) { name -> desk.playlist = desk.music.newPlaylist(name, rule = rule); desk.query = ""; desk.tab(MusicTab.PLAYLISTS) }
        }) { Text("Save as a playlist") }
        Text("It fills itself: songs that fit later are added by themselves.", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun FilterRow(o: SongOption, /** Null when there's nothing in it. */ open: Boolean? = null, onOpen: () -> Unit = {}, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    Tick(o.on)
    Row(Modifier.weight(1f).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(o.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (open != null) Text(if (open) "▾" else "▸", color = Accent, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpen).padding(horizontal = 8.dp))
    }
    Text("%,d".format(o.count), color = Quiet, fontSize = 12.sp)
}

// ---------- Folders, and what's between podcasts ----------

@Composable
internal fun PanelBox(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(top = 12.dp).background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Border, RoundedCornerShape(12.dp)).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
)

@Composable
private fun MusicFolders(desk: MusicDesk, d: MusicData, prefs: PlayerPrefs, onClose: () -> Unit) = PanelBox {
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    Text("Music folders", fontWeight = FontWeight.SemiBold, color = Indigo)
    Text("On this PC or a network drive, with everything in the folders inside them: MP3, M4A, FLAC, OGG, Opus, WAV, WMA and more. The files are only read, never changed, and they aren't taken for audiobooks.", color = Quiet, fontSize = 13.sp)
    prefs.musicFolders.forEach { f ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(songs(d.folders[f] ?: 0), color = Quiet, fontSize = 12.sp)
            }
            if (f in d.missing) Text("not there now, its songs stay listed", color = Red, fontSize = 12.sp)
            TextButton(onClick = { desk.music.removeFolder(f) }) { Text("Remove") }
        }
    }
    if (d.locked > 0) Text("${songs(d.locked)} bought from iTunes with copy protection (.m4p) can't be played here.", color = Quiet, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { choosing = true; scope.launch { try { FileWindows.folder("Folder with music")?.let(desk.music::addFolder) } finally { choosing = false } } }, enabled = !choosing) { Text("Add a folder") }
        if (prefs.musicFolders.isNotEmpty()) {
            OutlinedButton(onClick = { desk.music.rescan() }) { Text("Check now") }
            TextButton(onClick = onClose) { Text("Close") }
        }
    }
}

private val AMOUNTS = listOf<Pair<Int, Int?>>(1 to null, 2 to null, 3 to null, 5 to null, 2 to 5, 2 to 10, 2 to 20)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BetweenPanel(desk: MusicDesk, d: MusicData, prefs: PlayerPrefs, onClose: () -> Unit) = PanelBox {
    val b = d.between
    fun change(to: Between) = desk.music.setBetween(to)
    val gap = Arrangement.spacedBy(6.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Music between podcasts", fontWeight = FontWeight.SemiBold, color = Indigo, modifier = Modifier.weight(1f))
        Switch(b.on, onCheckedChange = { on -> change(b.copy(on = on, list = b.list ?: d.playlists.firstOrNull()?.id)) })
    }
    Text("When an episode ends, a few songs play and then the next episode starts. Up Next shows which songs come, and there you can change them for one episode.", color = Quiet, fontSize = 13.sp)
    if (b.on) {
        FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
            Pill("Random mix", !b.inOrder) { change(b.copy(inOrder = false)) }
            Pill("A playlist in its order", b.inOrder) { change(b.copy(inOrder = true, list = b.list ?: b.from.firstOrNull() ?: d.playlists.firstOrNull()?.id)) }
        }
        Text(if (b.inOrder) "Which playlist. It goes on where it stopped the last time." else "Songs from. None comes again until the others have had a turn.", color = Quiet, fontSize = 13.sp)
        FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
            if (!b.inOrder) Pill("All my music", b.from.isEmpty()) { change(b.copy(from = emptySet())) }
            d.playlists.forEach { p ->
                if (b.inOrder) Pill(p.name, b.list == p.id) { change(b.copy(list = p.id)) }
                else Pill(p.name, p.id in b.from) { change(b.copy(from = if (p.id in b.from) b.from - p.id else b.from + p.id)) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("How much", fontSize = 13.sp)
            Picker(b.amount.replaceFirstChar { it.uppercase() }, AMOUNTS.map { it to b.copy(songs = it.first, minutes = it.second).amount.replaceFirstChar { c -> c.uppercase() } }) { change(b.copy(songs = it.first, minutes = it.second)) }
            Text("How often", fontSize = 13.sp, modifier = Modifier.padding(start = 10.dp))
            Picker(b.every.label, GapEvery.entries.map { it to it.label }) { change(b.copy(every = it)) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(prefs.musicLevel, onCheckedChange = { on -> Prefs.change { it.copy(musicLevel = on) } })
        Text("Play all music at about the same loudness as podcasts", fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("Close") }
    }
}

/** On Up Next, over the list: what's set for between the episodes. */
@Composable
fun BetweenLine(desk: MusicDesk, onChange: () -> Unit) {
    val d by desk.music.data.collectAsState()
    if (d.songs.isEmpty()) return
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("♪ " + if (d.between.on) "Music between episodes: ${d.between.label.replaceFirstChar { it.lowercase() }}" else "No music between episodes", color = Quiet, fontSize = 13.sp)
        Text(if (d.between.on) "Change" else "Set up", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onChange))
    }
}

/** On Up Next, under an episode: the songs that play after it. */
@Composable
fun GapRow(desk: MusicDesk, e: SyncEpisode, gap: Gap) {
    val d by desk.music.data.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val list = gap.songs.mapNotNull { d.byId[it] }
    Row(Modifier.fillMaxWidth().padding(start = 74.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).background(Soft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (list.isEmpty()) "♪ No music here" else "♪ ${clock(list.sumOf { it.durationMs })} · " + list.joinToString(", ") { it.title + if (it.artist.isBlank()) "" else " (${it.artist})" },
                color = Indigo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            @Composable fun Act(label: String, act: () -> Unit) = Text(label, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.clickable(onClick = act).padding(horizontal = 6.dp, vertical = 6.dp))
            if (!gap.byHand && !d.between.inOrder) Act("Others") { desk.between.others(e.key) }
            Act("Choose") { picking = true }
            if (gap.byHand) Act(if (d.between.on) "As usual" else "Remove") { desk.between.asUsual(e.key) }
            else Act("None") { desk.between.set(e.key, emptyList()) }
        }
    }
    if (picking) PickSongs(desk, d, e, gap.songs) { picking = false }
}

/** Chooses the songs that play after an episode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PickSongs(desk: MusicDesk, d: MusicData, e: SyncEpisode, now: List<String>, onClose: () -> Unit) {
    var words by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(now) }
    val list = remember(words, d.songs) { SongRule(words = words).apply(d.songs, d.plays, System.currentTimeMillis()).take(300) }
    AlertDialog(
        containerColor = Color.White, onDismissRequest = onClose, title = { Text("Songs after \"${e.title}\"", fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                // What's picked, in the order it will play.
                if (picked.isNotEmpty()) FlowRow(Modifier.padding(bottom = 8.dp).heightIn(max = 110.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    picked.mapNotNull { d.byId[it] }.forEachIndexed { i, s -> Pill("${i + 1}  ${s.title}  ✕", false) { picked = picked - s.id } }
                }
                val focus = remember { FocusRequester() }
                OutlinedTextField(words, { words = it }, singleLine = true, placeholder = { Text("Search songs, artists and albums") }, modifier = Modifier.fillMaxWidth().focusRequester(focus).typing())
                LaunchedEffect(Unit) { focus.requestFocus() }
                val state = rememberLazyListState()
                LaunchedEffect(words) { state.scrollToItem(0) }
                LazyColumn(Modifier.padding(top = 8.dp).height(340.dp), state = state) {
                    items(list, key = { it.id }) { s ->
                        Row(Modifier.fillMaxWidth().clickable { picked = if (s.id in picked) picked - s.id else picked + s.id }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Tick(s.id in picked)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(s.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(s.artist, s.album).filter { it.isNotBlank() }.joinToString(" · "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(clock(s.durationMs), color = Quiet, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { desk.between.set(e.key, picked); onClose() }) { Text(if (picked.isEmpty()) "No music here" else "Play these ${picked.size}") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

// ---------- The player bar ----------

@Composable
fun MusicBar(desk: MusicDesk, now: MusicNow, auto: AutoPause, onSound: () -> Unit, onLyrics: () -> Unit, onQueue: () -> Unit) {
    val s = now.song ?: return
    val player = desk.player
    val d by desk.music.data.collectAsState()
    var dragging by remember(s.id) { mutableStateOf<Float?>(null) }
    val length = s.durationMs.coerceAtLeast(1)
    val pos = dragging?.let { (it * length).toLong() } ?: now.positionMs
    val between = now.then != null
    Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { player.previous() }) { Text("|◀") }
        Box(Modifier.size(48.dp).background(Indigo, CircleShape).clickable { player.toggle() }, contentAlignment = Alignment.Center) { Text(if (now.playing) "❚❚" else "▶", color = Color.White, fontSize = 18.sp) }
        TextButton(onClick = { player.next() }) { Text("▶|") }
        Spacer(Modifier.width(8.dp))
        SongCover(desk.music, s, d.coversMade, Modifier.size(48.dp))
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Text(listOf(s.title, s.artist).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Slider(
                value = (pos.toFloat() / length).coerceIn(0f, 1f), onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { player.seekTo((it * length).toLong()) }; dragging = null }, modifier = Modifier.height(24.dp),
            )
            Row {
                Text(clock(pos), color = Quiet, fontSize = 12.sp)
                val place = "Song ${now.index + 1} of ${"%,d".format(now.queue.size)}" + (if (between) " between podcasts" else "") + (now.then?.takeIf { it.isNotBlank() }?.let { ", then \"$it\"" } ?: "")
                Text(now.error ?: place, color = if (now.error != null) Red else Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                Text("−${clock(length - pos)}", color = Quiet, fontSize = 12.sp)
            }
        }
        Stars(d.given[s.id] ?: 0, 19) { desk.star(listOf(s.id), it) }
        if (between) OutlinedButton(onClick = { player.toPodcast() }) { Text(if (now.then.isNullOrBlank()) "Enough music" else "On to the podcast") }
        else {
            BarChoice("Shuffle" + if (now.shuffle) " on" else "", now.shuffle) { player.setShuffle(!now.shuffle) }
            BarChoice(now.repeat.label, now.repeat != Repeat.OFF) { player.setRepeat(Repeat.entries[(now.repeat.ordinal + 1) % Repeat.entries.size]) }
        }
        AutoPauseButton(auto)
        BarChoice("Sound", desk.soundShown, onSound)
        BarChoice("Lyrics", desk.lyricsShown, onLyrics)
        BarChoice("Queue", desk.queueShown, onQueue)
        PlayOnButton(small = true)
        VolumeControl()
        MiniButton()
        if (!between) TextButton(onClick = { player.close() }) { Text("✕") }
    }
}
