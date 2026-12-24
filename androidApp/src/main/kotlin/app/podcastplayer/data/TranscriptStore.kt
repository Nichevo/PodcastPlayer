package app.podcastplayer.data

import androidx.sqlite.db.SimpleSQLiteQuery
import app.podcastplayer.core.ads.AdDetector
import app.podcastplayer.core.ads.AdMemory
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.pc.PcAiAds
import app.podcastplayer.core.feed.TranscriptLink
import app.podcastplayer.core.transcript.TranscriptParsers
import app.podcastplayer.core.transcript.TranscriptSearch
import app.podcastplayer.core.transcript.TranscriptSegment
import app.podcastplayer.core.transcript.TranscriptSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Transcripts (from the feed or transcribed on the phone), their full-text index,
 * and the ad breaks found in them.
 */
class TranscriptStore(private val db: AppDatabase, private val repo: Repository) {
    private val json = Json { ignoreUnknownKeys = true }

    fun links(e: EpisodeEntity): List<TranscriptLink> =
        e.transcriptsJson?.let { runCatching { json.decodeFromString(ListSerializer(TranscriptLink.serializer()), it) }.getOrNull() }
            .orEmpty()

    fun hasFeedTranscript(e: EpisodeEntity): Boolean = TranscriptParsers.bestLink(links(e)) != null

    /**
     * Downloads and stores the publisher's transcript. Returns true if one was saved.
     * Failures are recorded so the episode can fall back to on-device transcription.
     */
    suspend fun fetchFromFeed(episodeId: Long): Boolean = withContext(Dispatchers.IO) {
        val e = db.episodes().get(episodeId) ?: return@withContext false
        val link = TranscriptParsers.bestLink(links(e), preferredLanguage = null) ?: return@withContext false
        val format = TranscriptParsers.formatOf(link) ?: return@withContext false
        try {
            val segments = TranscriptParsers.parse(Http.getText(link.url), format)
            if (segments.isEmpty()) throw IllegalStateException("The transcript file was empty")
            save(episodeId, segments, TranscriptSource.FEED, format.name.lowercase())
            true
        } catch (ex: Exception) {
            val prev = db.transcripts().get(episodeId)
            if (prev?.status != TranscriptStatus.DONE) {
                db.transcripts().upsert(
                    TranscriptEntity(episodeId, TranscriptStatus.FAILED, TranscriptSource.FEED, format.name.lowercase(), error = ex.message ?: ex.toString())
                )
            }
            false
        }
    }

    /** Replaces an episode's transcript, rebuilds its search entries and re-runs ad detection. */
    suspend fun save(episodeId: Long, segments: List<TranscriptSegment>, source: String, detail: String?) = withContext(Dispatchers.IO) {
        val sql = db.openHelper.writableDatabase
        db.runInTransaction(Runnable {
            sql.execSQL("DELETE FROM transcript_fts WHERE docid IN (SELECT id FROM transcript_segments WHERE episodeId = ?)", arrayOf(episodeId))
            sql.execSQL("DELETE FROM transcript_segments WHERE episodeId = ?", arrayOf(episodeId))
            val insertSeg = sql.compileStatement(
                "INSERT INTO transcript_segments (episodeId, position, startMs, endMs, text, speaker) VALUES (?, ?, ?, ?, ?, ?)"
            )
            val insertFts = sql.compileStatement("INSERT INTO transcript_fts (docid, text) VALUES (?, ?)")
            segments.forEachIndexed { i, s ->
                insertSeg.clearBindings()
                insertSeg.bindLong(1, episodeId)
                insertSeg.bindLong(2, i.toLong())
                insertSeg.bindLong(3, s.startMs)
                insertSeg.bindLong(4, s.endMs)
                insertSeg.bindString(5, s.text)
                val speaker = s.speaker
                if (speaker != null) insertSeg.bindString(6, speaker) else insertSeg.bindNull(6)
                val rowId = insertSeg.executeInsert()
                insertFts.clearBindings()
                insertFts.bindLong(1, rowId)
                insertFts.bindString(2, s.text)
                insertFts.executeInsert()
            }
            insertSeg.close()
            insertFts.close()
        })
        db.transcripts().upsert(
            TranscriptEntity(
                episodeId = episodeId,
                status = TranscriptStatus.DONE,
                source = source,
                detail = detail,
                timed = segments.any { it.timed },
                progress = 1f,
                segmentCount = segments.size,
            )
        )
        detectAds(episodeId)
    }

    /** The episode was downloaded again as a different file: its transcript's times no longer fit. */
    suspend fun fileReplaced(episodeId: Long) {
        val t = db.transcripts().get(episodeId) ?: return
        if (t.status != TranscriptStatus.DONE || !TranscriptSource.matchesFile(t.source)) return
        db.transcripts().setSource(episodeId, TranscriptSource.OTHER_COPY)
        // Found in the old file, so in the wrong places now; the new file's are looked for once it's transcribed.
        db.ads().clear(episodeId)
    }

    /** [keepAway]: the listener doesn't want it, so it isn't made again, or taken from the PC, until they ask. */
    suspend fun delete(episodeId: Long, keepAway: Boolean = false) = withContext(Dispatchers.IO) {
        val sql = db.openHelper.writableDatabase
        db.runInTransaction(Runnable {
            sql.execSQL("DELETE FROM transcript_fts WHERE docid IN (SELECT id FROM transcript_segments WHERE episodeId = ?)", arrayOf(episodeId))
            sql.execSQL("DELETE FROM transcript_segments WHERE episodeId = ?", arrayOf(episodeId))
        })
        if (keepAway) db.transcripts().upsert(TranscriptEntity(episodeId, TranscriptStatus.DELETED))
        else db.transcripts().delete(episodeId)
        db.ads().clear(episodeId)
    }

    suspend fun segments(episodeId: Long): List<TranscriptSegment> =
        db.transcripts().segments(episodeId).map { it.toModel() }

    /**
     * Finds ad breaks from the transcript and from chapters the publisher titled as ads.
     * Transcript ads are only trusted for on-device transcripts: a publisher's transcript
     * usually doesn't include dynamically inserted ads, so its times don't match the file.
     */
    suspend fun detectAds(episodeId: Long) = withContext(Dispatchers.Default) {
        val settings = repo.settings.current()
        val e = db.episodes().get(episodeId) ?: return@withContext
        val t = db.transcripts().get(episodeId)
        val fileTranscript = t?.status == TranscriptStatus.DONE && TranscriptSource.matchesFile(t.source)
        val checkedByPc = fileTranscript && PcAiAds.checked(t?.detail)
        val ai = if (checkedByPc) ads(episodeId).filter { it.source == AdDetector.SOURCE_AI } else emptyList()
        // Marking is off (and hides them), but the PC's model only looks once: keep what it found for when it's on again.
        if (!settings.detectAds) return@withContext writeAds(episodeId, ai)
        val fromChapters = AdDetector.fromChapters(repo.chapters(e), e.durationSec?.times(1000))
        val memory = if (adMemoryFile(e.podcastId).exists()) adMemory(e.podcastId) else seedAdMemory(e.podcastId, except = episodeId)
        if (checkedByPc) {
            // The PC's language model already read this transcript: keep its ads over the rules,
            // plus any stretch that repeats one of this show's past ads word for word.
            val known = memory.find(segments(episodeId)).filter { k -> ai.none { it.startMs < k.endMs && k.startMs < it.endMs } }
            return@withContext writeAds(episodeId, withChapterAds((ai + known).sortedBy { it.startMs }, fromChapters))
        }
        val lines = if (fileTranscript) segments(episodeId) else emptyList()
        val fromTranscript = if (fileTranscript) AdDetector.detect(lines) else emptyList()
        val all = AdDetector.combine(fromTranscript, memory.find(lines), fromChapters)
        writeAds(episodeId, all)
        if (fileTranscript) learnAds(e.podcastId, memory, lines, all)
    }

    /** Ads found by the PC's language model (the transcript must be saved with PcAiAds.detail first). */
    suspend fun saveAiAds(episodeId: Long, ai: List<AdSegment>) = withContext(Dispatchers.Default) {
        val settings = repo.settings.current()
        val e = db.episodes().get(episodeId) ?: return@withContext
        if (!settings.detectAds) return@withContext writeAds(episodeId, ai)
        writeAds(episodeId, withChapterAds(ai, AdDetector.fromChapters(repo.chapters(e), e.durationSec?.times(1000))))
        // What the model found teaches the show's ad memory, so later episodes are spotted on the phone.
        learnAds(e.podcastId, adMemory(e.podcastId), segments(episodeId), ai)
    }

    // ---------- Each show's past ads ----------

    private val adMemoryLock = Any()

    private fun adMemoryFile(podcastId: Long) = java.io.File(java.io.File(repo.filesDir, "ad-memory").apply { mkdirs() }, "$podcastId.bin")

    /** What this show's past ads sounded like (see [AdMemory]); empty if nothing is learned yet. */
    fun adMemory(podcastId: Long): AdMemory = synchronized(adMemoryLock) {
        val f = adMemoryFile(podcastId)
        if (!f.exists()) return AdMemory()
        runCatching {
            java.io.DataInputStream(f.inputStream().buffered()).use { input ->
                val n = input.readInt()
                AdMemory(List(n) { input.readLong() })
            }
        }.getOrElse { AdMemory() }
    }

    private fun learnAds(podcastId: Long, memory: AdMemory, lines: List<TranscriptSegment>, ads: List<AdSegment>) {
        if (lines.isEmpty() || !memory.learn(lines, ads)) return
        save(podcastId, memory)
    }

    private fun save(podcastId: Long, memory: AdMemory) {
        synchronized(adMemoryLock) {
            val f = adMemoryFile(podcastId)
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            java.io.DataOutputStream(tmp.outputStream().buffered()).use { out ->
                val all = memory.fingerprints()
                out.writeInt(all.size)
                all.forEach { out.writeLong(it) }
            }
            tmp.renameTo(f)
        }
    }

    /** The last hand skip, so several taps of "skip forward" in a row count as one stretch. */
    @Volatile private var lastSkip: Triple<Long, Long, Long>? = null

    /**
     * The listener skipped forward by hand on a downloaded episode. If the stretch they skipped
     * sounds like an ad, the show's ad memory learns its wording, so the same ad is caught next time.
     */
    suspend fun noteSkip(episodeId: Long, fromMs: Long, toMs: Long) = withContext(Dispatchers.Default) {
        if (toMs <= fromMs || !repo.settings.current().detectAds) return@withContext
        val prev = lastSkip
        val from = if (prev != null && prev.first == episodeId && fromMs in prev.third - 5_000..prev.third + 5_000) prev.second else fromMs
        lastSkip = Triple(episodeId, from, toMs)
        val e = db.episodes().get(episodeId) ?: return@withContext
        val t = db.transcripts().get(episodeId)
        if (t?.status != TranscriptStatus.DONE || !TranscriptSource.matchesFile(t.source)) return@withContext
        val lines = segments(episodeId)
        val memory = adMemory(e.podcastId)
        val ad = memory.skippedAd(lines, from, toMs) ?: return@withContext
        learnAds(e.podcastId, memory, lines, listOf(ad))
    }

    /**
     * The listener went back into an ad that was skipped because it matched the show's past ads:
     * that wording may not be an ad, so forget it.
     */
    suspend fun noteUndo(episodeId: Long, span: AdSegment) = withContext(Dispatchers.Default) {
        val e = db.episodes().get(episodeId) ?: return@withContext
        val fromMemory = db.ads().forEpisode(episodeId)
            .any { it.source == AdDetector.SOURCE_KNOWN && it.startMs < span.endMs && span.startMs < it.endMs }
        if (!fromMemory) return@withContext
        val memory = adMemory(e.podcastId)
        if (memory.forget(segments(episodeId), span)) save(e.podcastId, memory)
    }

    /**
     * First time a show's ads are looked at: learn from ads already found in its earlier episodes,
     * so the memory is useful straight away rather than only after new episodes.
     */
    private suspend fun seedAdMemory(podcastId: Long, except: Long): AdMemory {
        val memory = AdMemory()
        for (id in db.ads().episodesWithAds(podcastId, except, limit = 30)) {
            val t = db.transcripts().get(id)
            if (t?.status != TranscriptStatus.DONE || !TranscriptSource.matchesFile(t.source)) continue
            val ads = db.ads().forEpisode(id).map { AdSegment(it.startMs, it.endMs, it.source, it.confidence) }
            memory.learn(segments(id), ads)
        }
        save(podcastId, memory)
        return memory
    }

    /** AI ads stay separate rows (so they're still known as AI next time), plus chapter ads they don't cover. */
    private fun withChapterAds(ai: List<AdSegment>, chapters: List<AdSegment>): List<AdSegment> =
        (ai + chapters.filter { c -> ai.none { it.startMs < c.endMs && c.startMs < it.endMs } }).sortedBy { it.startMs }

    private suspend fun writeAds(episodeId: Long, all: List<AdSegment>) =
        db.ads().replace(episodeId, all.map { AdSegmentEntity(0, episodeId, it.startMs, it.endMs, it.source, it.confidence) })

    suspend fun ads(episodeId: Long): List<AdSegment> =
        db.ads().forEpisode(episodeId).map { AdSegment(it.startMs, it.endMs, it.source, it.confidence) }

    /** Full-text search across every transcript, newest episodes first. */
    suspend fun search(input: String, limit: Int = 300): List<TranscriptHit> {
        val match = TranscriptSearch.ftsQuery(input) ?: return emptyList()
        val q = SimpleSQLiteQuery(
            """SELECT s.id AS segmentId, s.episodeId AS episodeId, s.startMs AS startMs, s.text AS text,
               e.title AS episodeTitle, p.title AS podcastTitle, COALESCE(e.imageUrl, p.imageUrl) AS artworkUrl,
               e.publishedAt AS publishedAt
               FROM transcript_fts f
               JOIN transcript_segments s ON s.id = f.docid
               JOIN episodes e ON e.id = s.episodeId
               JOIN podcasts p ON p.id = e.podcastId
               WHERE transcript_fts MATCH ?
               ORDER BY e.publishedAt DESC, s.startMs
               LIMIT $limit""",
            arrayOf(match),
        )
        return withContext(Dispatchers.IO) { runCatching { db.transcripts().search(q) }.getOrDefault(emptyList()) }
    }
}

fun TranscriptSegmentEntity.toModel() = TranscriptSegment(startMs, endMs, text, speaker)
