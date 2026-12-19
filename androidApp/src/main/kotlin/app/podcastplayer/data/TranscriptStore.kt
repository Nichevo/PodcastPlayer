package app.podcastplayer.data

import androidx.sqlite.db.SimpleSQLiteQuery
import app.podcastplayer.core.ads.AdDetector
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

    suspend fun delete(episodeId: Long) = withContext(Dispatchers.IO) {
        val sql = db.openHelper.writableDatabase
        db.runInTransaction(Runnable {
            sql.execSQL("DELETE FROM transcript_fts WHERE docid IN (SELECT id FROM transcript_segments WHERE episodeId = ?)", arrayOf(episodeId))
            sql.execSQL("DELETE FROM transcript_segments WHERE episodeId = ?", arrayOf(episodeId))
        })
        db.transcripts().delete(episodeId)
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
        if (!settings.detectAds) { db.ads().clear(episodeId); return@withContext }
        val t = db.transcripts().get(episodeId)
        val fromChapters = AdDetector.fromChapters(repo.chapters(e), e.durationSec?.times(1000))
        val fileTranscript = t?.status == TranscriptStatus.DONE && TranscriptSource.matchesFile(t.source)
        if (fileTranscript && PcAiAds.checked(t?.detail)) {
            // The PC's language model already read this transcript: keep its ads over the rules.
            val ai = db.ads().forEpisode(episodeId).filter { it.source == AdDetector.SOURCE_AI }
                .map { AdSegment(it.startMs, it.endMs, it.source, it.confidence) }
            return@withContext writeAds(episodeId, withChapterAds(ai, fromChapters))
        }
        val fromTranscript = if (fileTranscript) AdDetector.detect(segments(episodeId)) else emptyList()
        writeAds(episodeId, AdDetector.combine(fromTranscript, fromChapters))
    }

    /** Ads found by the PC's language model (the transcript must be saved with PcAiAds.detail first). */
    suspend fun saveAiAds(episodeId: Long, ai: List<AdSegment>) = withContext(Dispatchers.Default) {
        val settings = repo.settings.current()
        val e = db.episodes().get(episodeId) ?: return@withContext
        if (!settings.detectAds) return@withContext
        writeAds(episodeId, withChapterAds(ai, AdDetector.fromChapters(repo.chapters(e), e.durationSec?.times(1000))))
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
