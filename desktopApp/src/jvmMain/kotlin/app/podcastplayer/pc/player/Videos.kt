package app.podcastplayer.pc.player

import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.core.sync.SyncFiles
import app.podcastplayer.core.video.SearchResult
import app.podcastplayer.core.video.VideoFinder
import app.podcastplayer.core.video.VideoSource
import app.podcastplayer.pc.AppFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException

/** What the PC knows about one episode's video. */
@Serializable
data class VideoEntry(
    val key: String,
    /** Null once looked for and not found. */
    val source: VideoSource? = null,
    val checkedAt: Long = 0,
    /** Name of the saved file in the video folder. */
    val file: String? = null,
    val error: String? = null,
    val failedAt: Long = 0,
    /** Which version of the lookup checked it: older lookups are redone at once. */
    val v: Int = 0,
)

/** One sitting with a YouTube video that isn't a podcast episode, for History. */
@Serializable
data class VideoWatch(
    val key: String,
    val title: String,
    val channel: String = "",
    val thumb: String? = null,
    val startedAt: Long,
    val endedAt: Long,
    val fromMs: Long,
    val toMs: Long,
    val durationMs: Long? = null,
    val finished: Boolean = false,
)

/** A show's YouTube channel, once looked for (null id: none found). */
@Serializable
data class ShowChannel(val channelId: String? = null, val checkedAt: Long = 0)

@Serializable
data class VideoData(
    val entries: Map<String, VideoEntry> = emptyMap(),
    val channels: Map<String, ShowChannel> = emptyMap(),
    /** Episodes picked for the Videos page by hand, in order. */
    val list: List<String> = emptyList(),
    /** Episodes kept as SyncEpisode, for the ones picked from outside the library. */
    val episodes: Map<String, SyncEpisode> = emptyMap(),
    /** Where you got to in YouTube videos that aren't podcast episodes (those don't go to the phone). */
    val positions: Map<String, Long> = emptyMap(),
    val watched: Set<String> = emptySet(),
    /** Per video: transcribe it (true) or just save it (false); missing = the Settings default. */
    val transcribe: Map<String, Boolean> = emptyMap(),
    /** Videos whose file is kept for good (never deleted by the PC). */
    val kept: Set<String> = emptySet(),
    /** Videos whose file you deleted: not saved again (they stream instead). */
    val noSave: Set<String> = emptySet(),
    /** Sittings with YouTube videos, oldest first (the last 2000). */
    val watchLog: List<VideoWatch> = emptyList(),
)

/**
 * Video versions of episodes, PC only: finds them ([VideoFinder]), saves them ahead (the top of
 * Up Next and the Videos list) so watching starts at once with no buffering, and hands saved ones
 * to the helper to transcribe. Files live in `video\`; transcripts in `video-results\`.
 */
class Videos(private val lib: Library) {
    private val file = File(AppFiles.dir, "videos.json")
    private val _data = MutableStateFlow(load())
    val data: StateFlow<VideoData> = _data
    private val _working = MutableStateFlow<Pair<String, String>?>(null)
    /** The episode being looked up or saved, and what's happening ("Saving 42%"). */
    val working: StateFlow<Pair<String, String>?> = _working
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** The signed-in YouTube account's cookies, for videos YouTube won't hand over without a sign-in. */
    @Volatile var accountCookies: (() -> File?)? = null
    private val channelFeeds = HashMap<String, Pair<Long, List<app.podcastplayer.core.video.ChannelVideo>>>()

    val folder: File get() = File(AppFiles.dir, "video").apply { mkdirs() }
    val resultsFolder: File get() = File(AppFiles.dir, "video-results").apply { mkdirs() }

    private fun load(): VideoData =
        runCatching { SyncFiles.json.decodeFromString(VideoData.serializer(), file.readText()) }.getOrDefault(VideoData())

    @Synchronized
    private fun change(block: (VideoData) -> VideoData) {
        val next = block(_data.value)
        if (next == _data.value) return
        _data.value = next
        runCatching { AppFiles.writeAtomic(file, SyncFiles.json.encodeToString(VideoData.serializer(), next)) }
    }

    fun soon() { wake.trySend(Unit) }

    fun entry(key: String): VideoEntry? = _data.value.entries[key]

    /** The saved video file, if there is one. */
    fun saved(key: String): File? = entry(key)?.file?.let { File(folder, it) }?.takeIf { it.exists() && it.length() > 0 }

    /** The video's own transcript (made from the saved file), if there is one. */
    fun transcriptFile(key: String): File = File(resultsFolder, "$key.json")

    /** Adds an episode to the Videos list (and saves its video soon). */
    fun add(e: SyncEpisode) {
        change { d -> (if (e.key in d.list) d else d.copy(list = d.list + e.key, episodes = d.episodes + (e.key to e))).asked(e.key) }
        soon()
    }

    /**
     * Someone asked for this video to be saved. That goes over an earlier "delete the file", and one
     * that's been watched already is kept: tidied away as "watched", it was never saved at all.
     */
    private fun VideoData.asked(key: String) = copy(noSave = noSave - key, kept = if (watchedAll(key)) kept + key else kept)

    fun remove(key: String) = change { d -> d.copy(list = d.list - key) }

    fun isListed(key: String) = key in _data.value.list

    /** Looks again (and tries saving again) for an episode. A video picked by hand stays the one: only the saving is tried again. */
    fun retry(key: String) {
        change { d ->
            val en = d.entries[key]
            d.copy(entries = if (en?.source?.foundBy in PICKED) d.entries + (key to en!!.copy(error = null, failedAt = 0)) else d.entries - key)
        }
        soon()
    }

    /** Episodes the Videos page shows: the hand-picked list, then Up Next episodes that have a video. */
    fun page(): List<SyncEpisode> {
        val d = _data.value
        val picked = d.list.mapNotNull { lib.episode(it) ?: d.episodes[it] }
        val upNext = lib.data.value.queue().filter { d.entries[it.key]?.source != null && it.key !in d.list }
        return picked + upNext
    }

    /** Saved videos without a transcript yet, for the helper: (episode, file, where the result goes). */
    fun transcribeJobs(): List<Triple<SyncEpisode, File, File>> =
        wanted().mapNotNull { e ->
            if (!wantsTranscript(e.key)) return@mapNotNull null
            val f = saved(e.key) ?: return@mapNotNull null
            val out = transcriptFile(e.key)
            if (out.exists()) null else Triple(e, f, out)
        }

    /** What should have its video saved: the Videos list and the top of Up Next. */
    private fun wanted(): List<SyncEpisode> {
        val d = _data.value
        val picked = d.list.mapNotNull { lib.episode(it) ?: d.episodes[it] }
        return (picked + lib.data.value.queue().take(UP_NEXT_SAVE)).distinctBy { it.key }
    }

    /** Keys of the videos that will be saved by themselves, sooner or later. */
    fun toSave(): Set<String> = wanted().map { it.key }.filter { it !in _data.value.noSave && !doneWith(it) }.toSet()

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        launch { lib.data.map { it.upNext.take(UP_NEXT_SAVE) }.distinctUntilChanged().collect { soon() } }
        launch { Prefs.flow.map { it.videoSaveAhead }.distinctUntilChanged().collect { soon() } }
        while (isActive) {
            runCatching { prune() }
            val now = System.currentTimeMillis()
            val todo = wanted()
            // 1. Look for videos not looked for lately.
            val look = todo.firstOrNull { e ->
                // A look that failed (no connection) is tried again sooner than one that found nothing.
                entry(e.key)?.let { it.source == null && (it.v < LOOKUP_VERSION || now - it.checkedAt > (if (it.error != null) RETRY_MS else RECHECK_MS)) } ?: true
            }
            if (look != null) {
                _working.value = look.key to "Looking for the video"
                val found = runCatching { find(look) }
                val src = found.getOrNull()
                val why = found.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
                change { d -> d.copy(entries = d.entries + (look.key to (d.entries[look.key] ?: VideoEntry(look.key)).copy(source = src, checkedAt = now, error = why, v = LOOKUP_VERSION))) }
                _working.value = null
                continue
            }
            // 2. Save the ones found.
            val save = todo.firstOrNull { e ->
                val en = entry(e.key)
                en?.source != null && saved(e.key) == null && now - en.failedAt > RETRY_MS && e.key !in _data.value.noSave && !doneWith(e.key)
            }
            if (save != null) {
                val src = entry(save.key)?.source ?: continue
                val result = runCatching { download(save, src) }
                _working.value = null
                change { d ->
                    // Its link may have been changed, or its file deleted, while it was being saved.
                    val en = d.entries[save.key]?.takeIf { it.source == src && save.key !in d.noSave } ?: return@change d
                    val why = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
                    d.copy(entries = d.entries + (save.key to en.copy(file = result.getOrNull(), error = why, failedAt = if (why == null) 0 else System.currentTimeMillis())))
                }
                result.getOrNull()?.let { name -> if (entry(save.key)?.file != name) File(folder, name).delete() }
                continue
            }
            withTimeoutOrNull(10 * 60_000L) { wake.receive() }
        }
    }

    /** For saved videos: "Transcribed", "Waiting to transcribe" or "Not transcribing". */
    fun transcriptState(key: String): String? = when {
        saved(key) == null -> null
        transcriptFile(key).exists() -> "Transcribed"
        !wantsTranscript(key) -> "Not transcribing"
        else -> "Waiting to transcribe"
    }

    /** Watched to the end: a YouTube-only video, or a podcast episode marked played. */
    private fun watchedAll(key: String): Boolean = key in _data.value.watched || lib.episode(key)?.played == true

    fun isKept(key: String) = key in _data.value.kept

    /** Keep a video's file for good, or let the PC tidy it up again. */
    fun keep(key: String, on: Boolean) = change { d -> d.copy(kept = if (on) d.kept + key else d.kept - key, noSave = if (on) d.noSave - key else d.noSave) }

    /** Deletes a video's file but keeps its transcript; it streams from now on. With [again], it's saved again. */
    fun deleteFile(key: String) {
        deleteFiles(key)
        change { d -> d.copy(entries = d.entries.mapValues { (k, v) -> if (k == key) v.copy(file = null) else v }, noSave = d.noSave + key, kept = d.kept - key) }
    }

    private fun deleteFiles(key: String) { folder.listFiles { f -> f.name.substringBefore('.') == key }?.forEach { it.delete() } }

    fun saveAgain(key: String) {
        change { d -> d.asked(key) }
        soon()
    }

    fun isNoSave(key: String) = key in _data.value.noSave

    /** Space used by saved videos. */
    fun storageBytes(): Long = folder.listFiles().orEmpty().sumOf { it.length() }

    /** Deletes every saved video file that isn't kept (transcripts stay). Returns how many. */
    fun freeUpSpace(): Int {
        val d = _data.value
        val busy = _working.value?.first
        val keys = folder.listFiles().orEmpty().map { it.name.substringBefore('.') }.filter { it !in d.kept && it != busy }.toSet()
        keys.forEach { deleteFile(it) }
        return keys.size
    }

    fun wantsTranscript(key: String): Boolean = _data.value.transcribe[key] ?: Prefs.value.videoTranscribe

    fun setTranscribe(key: String, on: Boolean) {
        change { d -> d.copy(transcribe = d.transcribe + (key to on)) }
        soon()
    }

    /** Progress of the video being saved (0..1), with its key. */
    fun saving(): Pair<String, Float>? = _working.value?.let { (k, what) ->
        Regex("""Saving the video (\d+)%""").find(what)?.groupValues?.get(1)?.toFloatOrNull()?.let { k to it / 100f }
    }

    /** A video from the YouTube account (Watch Later, subscriptions): watch it, and with [keep] add it to the Videos list. */
    fun addYouTube(v: YtVideo, keep: Boolean, transcribe: Boolean? = null): SyncEpisode {
        transcribe?.let { t -> change { d -> d.copy(transcribe = d.transcribe + (YouTube.episode(v).key to t)) } }
        val e = YouTube.episode(v)
        change { d ->
            val en = d.entries[e.key] ?: VideoEntry(e.key, source = YouTube.source(v), checkedAt = System.currentTimeMillis(), v = LOOKUP_VERSION)
            val next = d.copy(entries = d.entries + (e.key to en), episodes = d.episodes + (e.key to (d.episodes[e.key] ?: e)),
                list = if (keep && e.key !in d.list) d.list + e.key else d.list)
            if (keep) next.asked(e.key) else next
        }
        if (keep) soon()
        return e
    }

    /** Where a YouTube-only video was left. */
    fun positionOf(key: String): Long = _data.value.positions[key] ?: 0

    fun isWatched(key: String) = key in _data.value.watched

    private var lastWrite = 0L
    /** What each video window said last: playing, ended. */
    private val lastReport = HashMap<String, Pair<Boolean, Boolean>>()

    /**
     * Where a YouTube-only video is, from the video window (every couple of seconds while it
     * plays). Also keeps its sittings for History: reports within two minutes of the last one join it.
     */
    @Synchronized
    fun saveYouTubePosition(key: String, positionMs: Long, ended: Boolean, playing: Boolean) {
        val now = System.currentTimeMillis()
        val changedState = lastReport.put(key, playing to ended) != (playing to ended)
        // Writing the file every report would be a lot: only on changes, or every 15 s. A window left
        // open at the end has nothing to add (its sitting went on growing in History).
        if (!changedState && (ended || now - lastWrite < 15_000)) return
        lastWrite = now
        change { d ->
            val e = d.episodes[key]
            val last = d.watchLog.lastOrNull()
            val log = when {
                !(playing || ended || changedState) -> d.watchLog
                last != null && last.key == key && now - last.endedAt <= 2 * 60_000L ->
                    d.watchLog.dropLast(1) + last.copy(endedAt = now, toMs = positionMs, finished = last.finished || ended)
                playing || ended -> (d.watchLog + VideoWatch(
                    key = key, title = e?.title.orEmpty(), channel = e?.podcastTitle.orEmpty(), thumb = e?.artworkUrl,
                    startedAt = now, endedAt = now, fromMs = positionMs, toMs = positionMs, durationMs = e?.durationMs, finished = ended,
                )).takeLast(2000)
                else -> d.watchLog
            }
            if (ended) d.copy(positions = d.positions - key, watched = d.watched + key, watchLog = log)
            else d.copy(positions = d.positions + (key to positionMs), watchLog = log)
        }
    }

    /**
     * Channels you subscribe to on YouTube, used as shows' channels: a show without a channel yet
     * gets the subscribed channel with the same name, and its episodes are looked up again.
     */
    fun useChannels(channels: Map<String, String>) {
        val shows = lib.data.value.podcasts
        val now = System.currentTimeMillis()
        val found = shows.mapNotNull { p ->
            if (_data.value.channels[p.feedUrl]?.channelId != null) return@mapNotNull null
            channels.entries.firstOrNull { VideoFinder.sameShow(p.title, it.value) }?.let { p.feedUrl to it.key }
        }
        if (found.isEmpty()) return
        val feeds = found.map { it.first }.toSet()
        val eps = _data.value.episodes + lib.data.value.episodes
        change { d ->
            d.copy(
                channels = d.channels + found.associate { (feed, id) -> feed to ShowChannel(id, now) },
                entries = d.entries.mapValues { (k, v) -> if (v.source == null && eps[k]?.feedUrl in feeds) v.copy(v = 0) else v },
            )
        }
        soon()
    }

    /** Sets the video by hand: a YouTube link or a video file's address. */
    fun setLink(e: SyncEpisode, link: String) {
        val url = link.trim()
        val src = VideoFinder.youtubeIds(url).firstOrNull()?.let { VideoSource.youtube(it, e.title, "you") }
            ?: url.takeIf { it.startsWith("http") }?.let { VideoSource(VideoSource.KIND_FILE, it, title = e.title, foundBy = "you") }
            ?: return
        // Another video: the file and the transcript there are the old one's.
        val other = entry(e.key)?.source?.let { it.url != src.url } == true
        if (other) { deleteFiles(e.key); transcriptFile(e.key).delete() }
        change { d ->
            val was = d.entries[e.key] ?: VideoEntry(e.key)
            val en = was.copy(source = src, checkedAt = System.currentTimeMillis(), file = if (other) null else was.file, error = null, failedAt = 0)
            d.copy(entries = d.entries + (e.key to en), list = if (e.key in d.list) d.list else d.list + e.key, episodes = d.episodes + (e.key to e)).asked(e.key)
        }
        soon()
    }

    /** The episode's video: in the feed, linked in the notes, on the show's YouTube channel, or by a YouTube search. */
    private fun find(e: SyncEpisode): VideoSource? {
        if (YouTube.isYouTubeOnly(e)) return VideoSource.youtube(e.guid, e.title, "account")
        val feed = Net.feed(e.feedUrl)
        val fe = feed.episodes.firstOrNull { it.guid == e.guid }
        if (fe != null) {
            VideoFinder.fromFeed(fe)?.let { return it }
            VideoFinder.fromNotes(fe)?.let { return it }
            val channel = runCatching { channelOf(e.feedUrl, feed) }.getOrNull()
            if (channel != null) {
                val now = System.currentTimeMillis()
                val uploads = runCatching {
                    channelFeeds[channel]?.takeIf { now - it.first < 60 * 60_000 }?.second
                        ?: VideoFinder.parseChannelFeed(Net.bytes(VideoFinder.channelFeedUrl(channel)).toString(Charsets.UTF_8))
                            .also { channelFeeds[channel] = now to it }
                }.getOrDefault(emptyList())
                VideoFinder.match(fe, uploads)?.let { return VideoSource.youtube(it.id, it.title, "channel") }
            }
        }
        return search(e)
    }

    /** Last resort: a YouTube search for the show and episode title, checked by title and length. */
    private fun search(e: SyncEpisode): VideoSource? {
        VideoTools.ensure()
        // Windows splits a program's argument at a double quote, so quotes are left out of the search.
        val query = "ytsearch8:${e.podcastTitle} ${e.title}".replace(Regex("[\"“”]"), " ").take(200)
        val out = VideoTools.run(VideoTools.baseArgs() + listOf("--flat-playlist", "-J", query), 120)
        val root = Json.parseToJsonElement(out.substring(out.indexOf('{'))).jsonObject
        val results = root["entries"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.length == 11 } ?: return@mapNotNull null
            SearchResult(
                id, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                o["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).toLong() },
                o["channel"]?.jsonPrimitive?.contentOrNull,
            )
        }
        return VideoFinder.matchSearch(e.title, e.durationMs, results)?.let { VideoSource.youtube(it.id, it.title, "search") }
    }

    /** The show's YouTube channel, from links in the feed; looked up once a week. */
    private fun channelOf(feedUrl: String, feed: ParsedPodcast): String? {
        val known = _data.value.channels[feedUrl]
        if (known != null && System.currentTimeMillis() - known.checkedAt < CHANNEL_RECHECK_MS) return known.channelId
        val texts = listOf(feed.description, feed.link) + feed.episodes.take(10).map { it.showNotesHtml }
        val id = VideoFinder.channelIds(*texts.toTypedArray()).firstOrNull()
            ?: VideoFinder.handles(*texts.toTypedArray()).firstOrNull()?.let { h ->
                runCatching { VideoFinder.channelIdFromPage(Net.bytes("https://www.youtube.com/$h", 4L * 1024 * 1024).toString(Charsets.UTF_8)) }.getOrNull()
            }
        change { d -> d.copy(channels = d.channels + (feedUrl to ShowChannel(id, System.currentTimeMillis()))) }
        return id
    }

    private fun ytDlpSave(e: SyncEpisode, src: VideoSource, cookies: File?) {
        val cmd = VideoTools.baseArgs() + cookies?.let { listOf("--cookies", it.absolutePath) }.orEmpty() + listOf(
            // H.264 up to 1080p plays everywhere; anything else as a fallback.
            "-f", Prefs.value.videoMaxHeight.let { h -> "bv*[height<=$h][vcodec^=avc1]+ba[ext=m4a]/b[height<=$h][ext=mp4]/bv*[height<=$h]+ba/b" },
            "--merge-output-format", "mp4",
            "-o", File(folder, "${fileName(e, src)}.%(ext)s").absolutePath,
            src.url,
        )
        val p = VideoTools.start(cmd)
        var error: String? = null
        p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line ->
                if (line.startsWith("ERROR:")) error = line.substringAfter("ERROR:").trim()
                Regex("""\[download]\s+([\d.]+)%""").find(line)?.let { m -> _working.value = e.key to "Saving the video ${m.groupValues[1].substringBefore('.')}%" }
            }
        }
        if (p.waitFor() != 0) throw VideoTools.YtDlpError(error ?: "yt-dlp failed")
    }

    /**
     * A saved file's name without its ending: the episode, then which video it is. With the episode
     * alone, yt-dlp took the old file for the new one after its link was changed.
     */
    private fun fileName(e: SyncEpisode, src: VideoSource) = listOfNotNull(e.key, src.youtubeId).joinToString(".")

    /** Saves the video into the video folder; returns the file's name. */
    private fun download(e: SyncEpisode, src: VideoSource): String {
        _working.value = e.key to "Saving the video"
        if (src.kind == VideoSource.KIND_FILE) {
            val ext = src.url.substringBefore('?').substringAfterLast('.', "mp4").lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,4}")) } ?: "mp4"
            val name = "${e.key}.$ext"
            Net.download(src.url, File(folder, name))
            return name
        }
        VideoTools.ensure()
        // Saved without the account first. When YouTube asks for a sign-in ("confirm you're not
        // a bot"), try again as the signed-in account, if there is one.
        try {
            ytDlpSave(e, src, cookies = null)
        } catch (err: VideoTools.YtDlpError) {
            if (!err.needsSignIn) throw err
            val cookies = accountCookies?.invoke()
                ?: throw IOException("YouTube asked to confirm you're not a bot. Sign in to YouTube in Settings › Videos to save it as you.")
            try {
                ytDlpSave(e, src, cookies)
            } catch (again: VideoTools.YtDlpError) {
                if (again.needsSignIn) throw IOException("YouTube asked to confirm you're not a bot, even signed in. Try again later, or watch it online.")
                throw again
            }
        }
        return folder.listFiles { f -> f.nameWithoutExtension == fileName(e, src) && f.extension in setOf("mp4", "webm", "mkv") }?.firstOrNull()?.name
            ?: throw IOException("The saved video wasn't found")
    }

    /**
     * Watched (and transcribed if wanted), with "delete after watching" on: the file is deleted and
     * not saved again. Saving skipped this check, so a watched video in the list was deleted and
     * downloaded again over and over.
     */
    private fun doneWith(key: String): Boolean =
        key !in _data.value.kept && Prefs.value.videoDeleteWatched && watchedAll(key) && (transcriptFile(key).exists() || !wantsTranscript(key))

    /** Deletes saved videos that are no longer wanted and were last touched over two days ago. */
    private fun prune() {
        val d0 = _data.value
        val keep = wanted().map { it.key }.toSet() + lib.data.value.upNext.take(UP_NEXT_KEEP)
        val cutoff = System.currentTimeMillis() - 2 * 24 * 60 * 60_000L
        folder.listFiles().orEmpty().forEach { f ->
            val key = f.name.substringBefore('.')
            val old = f.lastModified() < cutoff
            val inUse = d0.entries[key]?.file
            val done = when {
                // A download that was cut off: carried on from if it's tried again soon.
                f.name.endsWith(".part") -> old
                // An earlier link's video, or a piece left over from saving this one.
                inUse != null && inUse != f.name -> true
                key in d0.kept -> false
                // Watched (and transcribed if wanted): the file goes, the transcript stays.
                else -> doneWith(key) || (key !in keep && old)
            }
            if (done) f.delete()
        }
        change { d -> d.copy(entries = d.entries.mapValues { (k, v) -> if (v.file != null && !File(folder, v.file).exists()) v.copy(file = null) else v }) }
    }

    companion object {
        /** How many at the top of Up Next get their video saved ahead. */
        val UP_NEXT_SAVE: Int get() = Prefs.value.videoSaveAhead
        private const val LOOKUP_VERSION = 2
        /** Sources that somebody chose, rather than the PC's best guess. */
        private val PICKED = setOf("you", "account")
        private val UP_NEXT_KEEP: Int get() = UP_NEXT_SAVE + 3
        private const val RECHECK_MS = 6 * 60 * 60_000L
        private const val CHANNEL_RECHECK_MS = 7 * 24 * 60 * 60_000L
        private const val RETRY_MS = 60 * 60_000L
    }
}
