package app.podcastplayer.music

import android.util.Log
import app.podcastplayer.PodcastApp
import app.podcastplayer.core.music.Between
import app.podcastplayer.core.music.MusicEq
import app.podcastplayer.core.music.NewSong
import app.podcastplayer.core.music.PartsMix
import app.podcastplayer.core.music.Playlist
import app.podcastplayer.core.music.Repeat
import app.podcastplayer.core.music.Song
import app.podcastplayer.core.music.SongQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun songs(n: Int) = if (n == 1) "1 song" else "${"%,d".format(n)} songs"

/** What the music's screens can do. */
class MusicActions(private val app: PodcastApp, private val say: (String) -> Unit) {
    val music = app.music
    val between = app.between
    private val player get() = app.player

    private fun here(ids: List<String>) = ids.filter { it in music.data.value.files }

    /** Plays [ids] as the music's queue, from [start] or shuffled. */
    fun play(ids: List<String>, start: String? = null, shuffle: Boolean = false) {
        if (here(ids).isEmpty()) return say("None of these songs are on the phone yet")
        music.line(ids, start, shuffle)
        player.playMusic()
    }

    /** Goes on with the queue where it was. */
    fun carryOn() = player.playMusic()

    fun playNext(ids: List<String>) = add(ids, next = true)
    fun playLast(ids: List<String>) = add(ids, next = false)

    private fun add(ids: List<String>, next: Boolean) {
        val add = here(ids)
        when {
            add.isEmpty() -> return say("Not on the phone yet")
            player.state.value.music -> { queue { it.with(add, next) }; say(if (next) "Plays after this song" else "Added to the end of the music's queue") }
            else -> { if (music.data.value.queue.ids.isEmpty()) music.line(add) else music.changeQueue { it.with(add, next) }; say("Added to the music's queue") }
        }
    }

    private fun queue(block: (SongQueue) -> SongQueue) { music.changeQueue(block); player.musicQueueChanged() }

    fun shuffle(on: Boolean) = queue { it.shuffle(on) }
    fun repeat() = queue { it.copy(repeat = when (it.repeat) { Repeat.OFF -> Repeat.ALL; Repeat.ALL -> Repeat.ONE; Repeat.ONE -> Repeat.OFF }) }
    fun drop(id: String) = queue { it.without(id) }

    /** For the episode that's playing, or the first in Up Next. */
    fun afterPodcast(ids: List<String>) {
        val add = here(ids)
        if (add.isEmpty()) return say("Not on the phone yet")
        app.appScope.launch {
            val id = between.current.value ?: app.repository.db.queue().ids().firstOrNull() ?: return@launch say("Up Next is empty")
            between.add(id.toString(), add)
            say("Plays after \"${app.repository.db.episodes().get(id)?.title.orEmpty()}\"")
        }
    }

    fun addTo(p: Playlist, ids: List<String>) {
        music.changePlaylist(p.id) { it.with(ids) }
        say("Added to ${p.name}")
        share()
    }

    fun newPlaylist(name: String, ids: List<String>): String = music.newPlaylist(name, ids).also { say("Made ${name.trim()}"); share() }

    fun changePlaylist(id: String, block: (Playlist) -> Playlist) { music.changePlaylist(id, block); share() }

    fun deletePlaylist(id: String) { music.deletePlaylist(id); share() }

    fun setNever(ids: List<String>, never: Boolean) {
        music.setNever(ids, never)
        say(if (never) "Left out of random mixes" else "Can be in random mixes again")
        share()
    }

    fun star(ids: List<String>, stars: Int) {
        music.star(ids, stars)
        if (ids.size > 1) say(if (stars > 0) "${songs(ids.size)} have ${if (stars == 1) "1 star" else "$stars stars"} now" else "The stars are off")
        share()
    }

    /** A mix that starts with [s] and goes on with songs like it. */
    fun moreLike(s: Song) {
        app.appScope.launch(Dispatchers.Default) {
            val d = music.data.value
            val list = d.forYou(System.currentTimeMillis(), 0).moreLike(s, d.here).filter { it.id in d.files }
            withContext(Dispatchers.Main) {
                if (list.size < 3) return@withContext say("There's nothing much like it on this phone")
                play(list.map { it.id })
                say("${songs(list.size)} like \"${s.title}\"")
            }
        }
    }

    /** Half a minute of a song that isn't in the music. */
    val sample = SongSample(app) { say("The 30 seconds couldn't be played") }

    fun want(s: NewSong, want: Boolean?) {
        if (want != null) sample.stop(s)
        music.want(s, want)
        say(when (want) { true -> "\"${s.title}\" is on your list"; false -> "It won't be suggested again"; null -> "Taken off your list" })
        share()
    }

    fun setEq(block: (MusicEq) -> MusicEq) = music.setEq(block)

    fun mix(id: String, mix: PartsMix) { music.mix(id, mix); share() }

    /** Asks the PC for a song's vocals, drums, bass and the rest apart, or takes them off. */
    fun parts(ids: List<String>, on: Boolean) {
        music.sendParts(ids, on)
        fetch(on)
    }

    fun setBetween(block: (Between) -> Between) = music.setBetween(block)

    /** Asks the PC for songs, or takes them off. */
    fun send(ids: List<String>, on: Boolean) {
        music.send(ids, on)
        val stay = if (on) 0 else ids.count { it in music.data.value.wanted }
        say(if (on) "${songs(ids.size).replaceFirstChar { it.uppercase() }} will come from the PC" else if (stay > 0) "Still here for a playlist that's kept on this phone" else "Taken off this phone")
        fetch(on)
    }

    fun keep(playlist: String, on: Boolean) {
        music.keep(playlist, on)
        fetch(on)
    }

    private fun fetch(on: Boolean) {
        share()
        if (on) MusicReceiver.start(app, again = true)
    }

    fun tryNow() {
        app.appScope.launch { refresh(); MusicReceiver.start(app, again = true) }
    }

    /** Without a connection everything stays as it was. */
    suspend fun refresh() {
        try {
            app.syncMusic()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Music", "Couldn't sync", e)
        }
    }

    private fun share() { app.appScope.launch { delay(1_500); refresh() } }
}
