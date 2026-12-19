package app.podcastplayer.pc.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcastplayer.core.sync.SyncEpisode

/** Settings › Videos: sign in to YouTube in the video window, and read Watch Later and subscriptions. */
@Composable
fun YouTubeAccount(youtube: YouTube, prefs: PlayerPrefs) {
    val lists by youtube.lists.collectAsState()
    val busy by youtube.busy.collectAsState()
    Spacer(Modifier.height(4.dp))
    Text("Your YouTube account", fontWeight = FontWeight.SemiBold)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(prefs.youtubeAccount, onCheckedChange = { v -> Prefs.change { it.copy(youtubeAccount = v) } })
        Text("Use my account: videos play as me, and Watch Later and my subscriptions show on the Videos page", fontSize = 13.sp)
    }
    if (!prefs.youtubeAccount) return
    Text(
        when {
            busy -> "Reading your lists…"
            lists.signedIn -> "Signed in. ${lists.watchLater.size} in Watch Later, ${lists.channels.size} subscribed channels seen, ${lists.history.size} in your watch history" +
                (if (lists.checkedAt > 0) " · checked ${ago(lists.checkedAt)}" else "")
            else -> "Press Sign in: a browser window opens (the video window's own profile, separate from your usual browser). " +
                "Once you've signed in there, your lists are read by themselves within a few seconds."
        },
        color = Quiet, fontSize = 13.sp,
    )
    lists.error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!lists.signedIn) Button(onClick = { youtube.signIn() }) { Text("Sign in to YouTube") }
        else OutlinedButton(onClick = { youtube.signIn() }) { Text("Open YouTube window") }
        OutlinedButton(enabled = !busy, onClick = { youtube.refresh() }) { Text("Read my lists") }
        if (lists.signedIn) TextButton(onClick = { youtube.signOut() }) { Text("Sign out", color = Quiet) }
    }
    Text(
        "Your lists are read every six hours. Subscribed channels also help match shows to their YouTube videos. Saving videos never uses your account.",
        color = Quiet, fontSize = 12.sp,
    )
}

/** Watch Later or recent uploads from subscriptions, on the Videos page. */
@Composable
fun YouTubeList(youtube: YouTube, videos: Videos, all: List<YtVideo>, onWatch: (SyncEpisode) -> Unit, isHistory: Boolean = false) {
    val lists by youtube.lists.collectAsState()
    var hideWatched by remember { mutableStateOf(true) }
    val watched = lists.watchedIds
    val items = if (isHistory || !hideWatched) all else all.filter { it.id !in watched && !videos.isWatched(YouTube.episode(it).key) }
    val prefs by Prefs.flow.collectAsState()
    val data by videos.data.collectAsState()
    Spacer(Modifier.height(8.dp))
    if (!prefs.youtubeAccount || !lists.signedIn) {
        Text("Sign in to YouTube in Settings › Videos to see your Watch Later list and subscriptions here.", color = Quiet, fontSize = 13.sp)
        lists.error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp) }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${items.size} videos · checked ${ago(lists.checkedAt)}", color = Quiet, fontSize = 13.sp)
        TextButton(onClick = { youtube.refresh() }) { Text("Check now") }
        if (!isHistory) {
            Spacer(Modifier.width(8.dp))
            Toggle("Hide ones I've watched", hideWatched) { hideWatched = !hideWatched }
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(items, key = { it.id }) { v ->
            val e = YouTube.episode(v)
            val listed = e.key in data.list
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onWatch(videos.addYouTube(v, keep = false)) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkBox(e.artworkUrl, 52.dp, Lavender)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(v.channel.ifBlank { null }, v.durationMs?.let { hm(it) },
                            if (videos.isWatched(e.key) || (!isHistory && v.id in watched)) "watched" else videos.positionOf(e.key).takeIf { it > 0 }?.let { "stopped at ${clock(it)}" }).joinToString(" · "),
                        color = Quiet, fontSize = 12.sp,
                    )
                }
                TextButton(onClick = { onWatch(videos.addYouTube(v, keep = false)) }) { Text("▶ Watch") }
                if (!listed) TextButton(onClick = { videos.addYouTube(v, keep = true) }) { Text("Save + transcribe") }
                else Text("In My videos", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
            }
        }
    }
}
