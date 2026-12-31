package app.podcastplayer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Every episode column except the show notes, which are large (often several KB of HTML each)
 * and only needed on the episode page. Lists load thousands of rows and are re-read whenever
 * any episode changes, so they leave the notes out.
 */
private const val EP =
    "e.id, e.podcastId, e.guid, e.title, e.audioUrl, e.mimeType, e.sizeBytes, e.publishedAt, e.durationSec, " +
        "NULL AS showNotes, e.link, e.imageUrl, e.season, e.episodeNumber, e.episodeType, e.chaptersUrl, " +
        "e.chaptersJson, e.transcriptsJson, e.personsJson, e.positionMs, e.played, e.playedAt, e.lastPlayedAt, " +
        "e.favourite, e.stars, e.downloadState, e.downloadPath, e.downloadedBytes, e.downloadProgress, e.downloadError, e.addedAt"

@Dao
interface PodcastDao {
    @Query(
        """SELECT p.*,
           (SELECT COUNT(*) FROM episodes e WHERE e.podcastId = p.id AND e.played = 0) AS unplayedCount,
           (SELECT MAX(publishedAt) FROM episodes e WHERE e.podcastId = p.id) AS latestAt,
           (SELECT COALESCE(SUM(downloadedBytes), 0) FROM episodes e WHERE e.podcastId = p.id) AS downloadedBytes,
           (SELECT COUNT(*) FROM transcripts t JOIN episodes e ON e.id = t.episodeId WHERE e.podcastId = p.id AND t.status = 3) AS transcriptCount,
           (SELECT COUNT(*) FROM episodes e WHERE e.podcastId = p.id) AS episodeCount
           FROM podcasts p WHERE p.subscribedAt > 0 ORDER BY latestAt DESC"""
    )
    fun observeAllWithCounts(): Flow<List<PodcastWithCounts>>

    /** Every podcast row, including shows kept only for an episode picked from guest search. */
    @Query("SELECT * FROM podcasts ORDER BY title COLLATE NOCASE")
    suspend fun all(): List<PodcastEntity>

    /** Podcasts actually subscribed to (refreshed, exported, listed). */
    @Query("SELECT * FROM podcasts WHERE subscribedAt > 0 ORDER BY title COLLATE NOCASE")
    suspend fun subscribed(): List<PodcastEntity>

    @Query("SELECT * FROM podcasts WHERE id = :id")
    fun observe(id: Long): Flow<PodcastEntity?>

    @Query("SELECT * FROM podcasts WHERE id = :id")
    suspend fun get(id: Long): PodcastEntity?

    @Query("SELECT * FROM podcasts WHERE feedUrl = :url")
    suspend fun byFeedUrl(url: String): PodcastEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(p: PodcastEntity): Long

    @Update
    suspend fun update(p: PodcastEntity)

    /**
     * What a feed refresh learned. Only these columns are written, so settings changed while
     * the feed was downloading (speed, folder, auto-download…) are not overwritten.
     */
    @Query(
        """UPDATE podcasts SET title = :title, author = :author, description = :description, imageUrl = :imageUrl,
           link = :link, feedUrl = :feedUrl, lastRefreshedAt = :at, lastRefreshError = NULL WHERE id = :id"""
    )
    suspend fun setFeedInfo(id: Long, title: String, author: String?, description: String?, imageUrl: String?, link: String?, feedUrl: String, at: Long)

    @Query("UPDATE podcasts SET autoAddToUpNext = :on WHERE feedUrl = :feedUrl")
    suspend fun setAutoAdd(feedUrl: String, on: Boolean)

    @Query("UPDATE podcasts SET lastRefreshedAt = :at, lastRefreshError = NULL WHERE id = :id")
    suspend fun setRefreshed(id: Long, at: Long)

    @Query("UPDATE podcasts SET lastRefreshError = :error WHERE id = :id")
    suspend fun setRefreshError(id: Long, error: String?)

    @Query("DELETE FROM podcasts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EpisodeDao {
    @Query("SELECT $EP FROM episodes e WHERE e.podcastId = :podcastId ORDER BY e.publishedAt DESC")
    fun observeForPodcast(podcastId: Long): Flow<List<EpisodeEntity>>

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id = :id"""
    )
    fun observeWithPodcast(id: Long): Flow<EpisodeWithPodcast?>

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id = :id"""
    )
    suspend fun getWithPodcast(id: Long): EpisodeWithPodcast?

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    fun observeLatest(limit: Int): Flow<List<EpisodeWithPodcast>>

    /** Episodes from every podcast published since a moment, newest first (the "New" feed). */
    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.publishedAt >= :since AND p.subscribedAt > 0 ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    fun observeSince(since: Long, limit: Int): Flow<List<EpisodeWithPodcast>>

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.downloadState = 3 ORDER BY e.publishedAt DESC"""
    )
    suspend fun downloaded(): List<EpisodeWithPodcast>

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    suspend fun latest(limit: Int): List<EpisodeWithPodcast>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun get(id: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE podcastId = :podcastId AND (guid = :guid OR audioUrl = :audioUrl) LIMIT 1")
    suspend fun find(podcastId: Long, guid: String, audioUrl: String): EpisodeEntity?

    /** Candidates for guest search; [like] is a LIKE pattern, refined in code. */
    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.personsJson LIKE :like OR e.title LIKE :like OR e.showNotes LIKE :like
           ORDER BY e.publishedAt DESC LIMIT 600"""
    )
    suspend fun mentioning(like: String): List<EpisodeWithPodcast>

    @Query("SELECT * FROM episodes WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<EpisodeEntity>

    /** Episodes played or started since [since], for sharing with the PC player. */
    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.lastPlayedAt > :since OR e.playedAt > :since
           ORDER BY MAX(IFNULL(e.lastPlayedAt, 0), IFNULL(e.playedAt, 0)) DESC LIMIT :limit"""
    )
    suspend fun touchedSince(since: Long, limit: Int): List<EpisodeWithPodcast>

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.favourite = 1 ORDER BY e.id"""
    )
    suspend fun favourites(): List<EpisodeWithPodcast>

    @Query("SELECT id FROM episodes WHERE favourite = 1 ORDER BY id")
    suspend fun favouriteIds(): List<Long>

    /** Release times for working out how much of each show gets played. */
    @Query("SELECT podcastId, publishedAt FROM episodes WHERE publishedAt >= :since")
    suspend fun releasesSince(since: Long): List<ReleaseRow>

    /** The few columns the storage rules need, for every episode. */
    @Query("SELECT id, podcastId, publishedAt, downloadState, downloadedBytes, downloadPath, played, favourite, lastPlayedAt FROM episodes")
    suspend fun storageRows(): List<EpisodeStorageRow>

    /** With show notes (the list queries leave them out). */
    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id IN (:ids)"""
    )
    suspend fun withPodcastAndNotesByIds(ids: List<Long>): List<EpisodeWithPodcast>

    @Query("SELECT COUNT(*) FROM episodes WHERE podcastId = :podcastId")
    suspend fun countForPodcast(podcastId: Long): Int

    /** Without show notes. */
    @Query("SELECT $EP FROM episodes e WHERE e.podcastId = :podcastId")
    suspend fun forPodcast(podcastId: Long): List<EpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(list: List<EpisodeEntity>): List<Long>

    /** Where each of a show's episodes is loaded from, to notice the ones the feed moved. */
    @Query("SELECT guid, audioUrl FROM episodes WHERE podcastId = :podcastId")
    suspend fun addresses(podcastId: Long): List<EpisodeAddressRow>

    /**
     * What the feed now says about an episode the phone already has. Listening and downloads are
     * left alone, what the feed no longer mentions is kept, and chapters fetched from another
     * address are dropped. Nothing is written when nothing changed: every write makes the lists
     * on screen load again.
     */
    @Query(
        """UPDATE episodes SET title = :title, audioUrl = :audioUrl, mimeType = IFNULL(:mimeType, mimeType),
           sizeBytes = IFNULL(:sizeBytes, sizeBytes), durationSec = IFNULL(:durationSec, durationSec),
           showNotes = IFNULL(:showNotes, showNotes), link = IFNULL(:link, link), imageUrl = IFNULL(:imageUrl, imageUrl),
           season = IFNULL(:season, season), episodeNumber = IFNULL(:episodeNumber, episodeNumber),
           episodeType = IFNULL(:episodeType, episodeType), chaptersUrl = IFNULL(:chaptersUrl, chaptersUrl),
           chaptersJson = CASE WHEN :chaptersJson IS NOT NULL THEN :chaptersJson
                               WHEN IFNULL(:chaptersUrl, chaptersUrl) IS NOT chaptersUrl THEN NULL
                               ELSE chaptersJson END,
           transcriptsJson = IFNULL(:transcriptsJson, transcriptsJson), personsJson = IFNULL(:personsJson, personsJson)
           WHERE podcastId = :podcastId AND guid = :guid AND (
           title IS NOT :title OR audioUrl IS NOT :audioUrl OR IFNULL(:mimeType, mimeType) IS NOT mimeType
           OR IFNULL(:durationSec, durationSec) IS NOT durationSec OR IFNULL(:showNotes, showNotes) IS NOT showNotes
           OR IFNULL(:link, link) IS NOT link OR IFNULL(:imageUrl, imageUrl) IS NOT imageUrl
           OR IFNULL(:season, season) IS NOT season OR IFNULL(:episodeNumber, episodeNumber) IS NOT episodeNumber
           OR IFNULL(:episodeType, episodeType) IS NOT episodeType OR IFNULL(:chaptersUrl, chaptersUrl) IS NOT chaptersUrl
           OR IFNULL(:chaptersJson, chaptersJson) IS NOT chaptersJson
           OR IFNULL(:transcriptsJson, transcriptsJson) IS NOT transcriptsJson OR IFNULL(:personsJson, personsJson) IS NOT personsJson)"""
    )
    suspend fun setFeedInfo(
        podcastId: Long, guid: String, title: String, audioUrl: String, mimeType: String?, sizeBytes: Long?, durationSec: Long?,
        showNotes: String?, link: String?, imageUrl: String?, season: Int?, episodeNumber: Int?, episodeType: String?,
        chaptersUrl: String?, chaptersJson: String?, transcriptsJson: String?, personsJson: String?,
    )

    /** [setFeedInfo] for several episodes, as one change. */
    @Transaction
    suspend fun setAllFeedInfo(rows: List<EpisodeEntity>) {
        for (r in rows) {
            setFeedInfo(
                r.podcastId, r.guid, r.title, r.audioUrl, r.mimeType, r.sizeBytes, r.durationSec, r.showNotes, r.link, r.imageUrl,
                r.season, r.episodeNumber, r.episodeType, r.chaptersUrl, r.chaptersJson, r.transcriptsJson, r.personsJson,
            )
        }
    }

    @Update
    suspend fun update(e: EpisodeEntity)

    @Query("DELETE FROM episodes WHERE podcastId = :podcastId")
    suspend fun deleteForPodcast(podcastId: Long)

    @Query("UPDATE episodes SET positionMs = :positionMs, lastPlayedAt = :now WHERE id = :id")
    suspend fun savePosition(id: Long, positionMs: Long, now: Long)

    @Query("UPDATE episodes SET played = :played, playedAt = :at, positionMs = 0 WHERE id IN (:ids)")
    suspend fun setPlayed(ids: List<Long>, played: Boolean, at: Long?)

    /** All of the listener's own state at once, from a backup. */
    @Query("UPDATE episodes SET played = :played, playedAt = :playedAt, lastPlayedAt = :lastPlayedAt, positionMs = :positionMs, favourite = :stars > 0, stars = :stars WHERE id = :id")
    suspend fun setPlace(id: Long, played: Boolean, playedAt: Long?, lastPlayedAt: Long?, positionMs: Long, stars: Int)

    @Query("UPDATE episodes SET favourite = :stars > 0, stars = :stars WHERE id = :id")
    suspend fun setStars(id: Long, stars: Int)

    @Query("UPDATE episodes SET chaptersJson = :json WHERE id = :id")
    suspend fun setChapters(id: Long, json: String)

    @Query(
        """UPDATE episodes SET downloadState = :state, downloadProgress = :progress,
           downloadPath = :path, downloadedBytes = :bytes, downloadError = :error WHERE id = :id"""
    )
    suspend fun setDownload(id: Long, state: Int, progress: Float, path: String?, bytes: Long, error: String?)

    /**
     * Marks an episode as waiting to download, unless it is downloading or already downloaded:
     * a plan made a moment ago must not undo what a download has done since.
     */
    @Query("UPDATE episodes SET downloadState = 1, downloadProgress = 0, downloadError = NULL WHERE id = :id AND downloadState NOT IN (2, 3)")
    suspend fun markQueued(id: Long): Int

    /** The listener wants these after all: a download they deleted counts as never made. */
    @Query("UPDATE episodes SET downloadState = 0 WHERE id IN (:ids) AND downloadState = 5")
    suspend fun forgetRemoved(ids: List<Long>)

    @Query("UPDATE episodes SET downloadProgress = :progress WHERE id = :id")
    suspend fun setProgress(id: Long, progress: Float)

    /** A download the system stopped: back to [state], unless something else has changed it since. */
    @Query("UPDATE episodes SET downloadState = :state, downloadProgress = 0 WHERE id = :id AND downloadState = 2")
    suspend fun downloadStopped(id: Long, state: Int)

    @Query("SELECT COALESCE(SUM(downloadedBytes), 0) FROM episodes")
    fun observeDownloadedBytes(): Flow<Long>

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id IN (:ids)"""
    )
    suspend fun withPodcastByIds(ids: List<Long>): List<EpisodeWithPodcast>

    @Query("SELECT id, podcastId, title, publishedAt, durationSec, played, positionMs, favourite, downloadState, episodeType FROM episodes")
    fun observeFacts(): Flow<List<EpisodeFactsRow>>

    @Query("SELECT id, podcastId, title, publishedAt, durationSec, played, positionMs, favourite, downloadState, episodeType FROM episodes")
    suspend fun facts(): List<EpisodeFactsRow>

    @Query("SELECT id, podcastId, title, publishedAt, durationSec, played, positionMs, favourite, downloadState, episodeType FROM episodes WHERE id IN (:ids)")
    suspend fun factsFor(ids: List<Long>): List<EpisodeFactsRow>

    @Query("SELECT id, showNotes FROM episodes WHERE id IN (:ids)")
    suspend fun notesFor(ids: List<Long>): List<EpisodeNotesRow>

    /**
     * Clears "played" on episodes that were never listened to or marked played by hand
     * (no playback events at all). Older versions marked an imported back catalogue played.
     */
    @Query("UPDATE episodes SET played = 0, playedAt = NULL WHERE played = 1 AND id NOT IN (SELECT DISTINCT episodeId FROM playback_events)")
    suspend fun unmarkPlayedWithoutHistory(): Int
}

@Dao
interface QueueDao {
    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl, q.position AS position, q.source AS source, q.expiresAt AS expiresAt
           FROM up_next q JOIN episodes e ON e.id = q.episodeId JOIN podcasts p ON p.id = e.podcastId
           ORDER BY q.position"""
    )
    fun observe(): Flow<List<QueuedEpisode>>

    @Query("SELECT episodeId FROM up_next ORDER BY position")
    fun observeIds(): Flow<List<Long>>

    /** Up Next episodes that are downloaded, and where. */
    @Query("SELECT q.episodeId AS episodeId, e.downloadPath AS path FROM up_next q JOIN episodes e ON e.id = q.episodeId WHERE e.downloadState = 3")
    fun observeFiles(): Flow<List<QueuedFile>>

    @Query("SELECT episodeId FROM up_next ORDER BY position")
    suspend fun ids(): List<Long>

    @Query("SELECT * FROM up_next")
    suspend fun entries(): List<QueueEntry>

    @Query("DELETE FROM up_next")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<QueueEntry>)

    /** Replaces the whole queue with [ids] in order; [old] supplies each entry's source and expiry. */
    @Transaction
    suspend fun replace(ids: List<Long>, old: Map<Long, QueueEntry>) {
        clear()
        insertAll(ids.mapIndexed { i, id -> (old[id] ?: QueueEntry(id, i)).copy(episodeId = id, position = i) })
    }
}

@Dao
interface PlaybackEventDao {
    @Insert
    suspend fun insert(e: PlaybackEventEntity)

    @Insert
    suspend fun insertAll(list: List<PlaybackEventEntity>)

    @Query("SELECT * FROM playback_events ORDER BY atMillis")
    suspend fun all(): List<PlaybackEventEntity>

    @Query("SELECT * FROM playback_events WHERE atMillis >= :since")
    suspend fun since(since: Long): List<PlaybackEventEntity>

    @Query("UPDATE playback_events SET episodeId = :to WHERE episodeId = :from")
    suspend fun move(from: Long, to: Long)

    @Query("SELECT COUNT(*) FROM playback_events")
    fun observeCount(): Flow<Int>

    /** When the listening log starts; null if it is empty. */
    @Query("SELECT MIN(atMillis) FROM playback_events")
    suspend fun firstAt(): Long?
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY position, id")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY position, id")
    suspend fun all(): List<PlaylistEntity>

    @Query("SELECT playlistId, COUNT(*) AS n FROM playlist_entries GROUP BY playlistId")
    fun observeCounts(): Flow<List<PlaylistCount>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observe(id: Long): Flow<PlaylistEntity?>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun get(id: Long): PlaylistEntity?

    @Insert
    suspend fun insert(p: PlaylistEntity): Long

    @Update
    suspend fun update(p: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query(
        """SELECT $EP, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl, x.position AS position, x.source AS source, x.expiresAt AS expiresAt
           FROM playlist_entries x JOIN episodes e ON e.id = x.episodeId JOIN podcasts p ON p.id = e.podcastId
           WHERE x.playlistId = :playlistId ORDER BY x.position"""
    )
    fun observeEntries(playlistId: Long): Flow<List<QueuedEpisode>>

    @Query("SELECT * FROM playlist_entries WHERE playlistId = :playlistId ORDER BY position")
    suspend fun entries(playlistId: Long): List<PlaylistEntry>

    @Query("SELECT DISTINCT episodeId FROM playlist_entries")
    fun observeEntryEpisodeIds(): Flow<List<Long>>

    @Query("SELECT * FROM playlist_entries")
    suspend fun allEntries(): List<PlaylistEntry>

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun clearEntries(playlistId: Long)

    @Query("DELETE FROM playlist_entries WHERE episodeId IN (:episodeIds)")
    suspend fun removeEpisodesEverywhere(episodeIds: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<PlaylistEntry>)

    /** Replaces a playlist's entries with [ids] in order; [old] supplies each entry's source and expiry. */
    @Transaction
    suspend fun replaceEntries(playlistId: Long, ids: List<Long>, old: Map<Long, PlaylistEntry>) {
        clearEntries(playlistId)
        insertEntries(ids.mapIndexed { i, id -> (old[id] ?: PlaylistEntry(playlistId, id, i)).copy(playlistId = playlistId, episodeId = id, position = i) })
    }

    @Transaction
    suspend fun delete(id: Long) {
        clearEntries(id)
        deletePlaylist(id)
    }
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM rules ORDER BY position, id")
    fun observeAll(): Flow<List<RuleEntity>>

    @Query("SELECT * FROM rules ORDER BY position, id")
    suspend fun all(): List<RuleEntity>

    @Query("SELECT * FROM rules WHERE id = :id")
    suspend fun get(id: Long): RuleEntity?

    @Insert
    suspend fun insert(r: RuleEntity): Long

    @Update
    suspend fun update(r: RuleEntity)

    @Query("DELETE FROM rules WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcripts WHERE episodeId = :episodeId")
    fun observe(episodeId: Long): Flow<TranscriptEntity?>

    @Query("SELECT * FROM transcripts WHERE episodeId = :episodeId")
    suspend fun get(episodeId: Long): TranscriptEntity?

    @Query("SELECT * FROM transcripts")
    suspend fun all(): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE status = 2")
    fun observeWorking(): Flow<List<TranscriptEntity>>

    @Query("SELECT COUNT(*) FROM transcripts WHERE status = 3")
    fun observeDoneCount(): Flow<Int>

    /** Every episode's transcript state, for the badges on episode lists. */
    @Query("SELECT episodeId, status FROM transcripts")
    fun observeStatuses(): Flow<List<TranscriptStatusRow>>

    @Upsert
    suspend fun upsert(t: TranscriptEntity)

    @Query("UPDATE transcripts SET progress = :progress, updatedAt = :now WHERE episodeId = :episodeId")
    suspend fun setProgress(episodeId: Long, progress: Float, now: Long = System.currentTimeMillis())

    @Query("UPDATE transcripts SET source = :source, updatedAt = :now WHERE episodeId = :episodeId")
    suspend fun setSource(episodeId: Long, source: String, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM transcripts WHERE episodeId = :episodeId")
    suspend fun delete(episodeId: Long)

    /** The listener wants a transcript after all: one they deleted counts as never made. */
    @Query("DELETE FROM transcripts WHERE episodeId = :episodeId AND status = 5")
    suspend fun forgetDeleted(episodeId: Long)

    /** Work interrupted by a crash or reboot goes back in the queue. */
    @Query("UPDATE transcripts SET status = 1 WHERE status = 2")
    suspend fun requeueStuck()

    @Query("SELECT * FROM transcript_segments WHERE episodeId = :episodeId ORDER BY position")
    fun observeSegments(episodeId: Long): Flow<List<TranscriptSegmentEntity>>

    @Query("SELECT * FROM transcript_segments WHERE episodeId = :episodeId ORDER BY position")
    suspend fun segments(episodeId: Long): List<TranscriptSegmentEntity>

    /** Full-text search; the query joins the transcript_fts table, which Room doesn't know about. */
    @RawQuery(observedEntities = [TranscriptSegmentEntity::class])
    suspend fun search(query: SupportSQLiteQuery): List<TranscriptHit>
}

@Dao
interface AdDao {
    @Query("SELECT * FROM ad_segments WHERE episodeId = :episodeId ORDER BY startMs")
    fun observe(episodeId: Long): Flow<List<AdSegmentEntity>>

    @Query("SELECT * FROM ad_segments WHERE episodeId = :episodeId ORDER BY startMs")
    suspend fun forEpisode(episodeId: Long): List<AdSegmentEntity>

    @Query("DELETE FROM ad_segments WHERE episodeId = :episodeId")
    suspend fun clear(episodeId: Long)

    /** A show's episodes that already have ads found, newest first (to seed its ad memory). */
    @Query(
        """SELECT DISTINCT a.episodeId FROM ad_segments a JOIN episodes e ON e.id = a.episodeId
           WHERE e.podcastId = :podcastId AND a.episodeId != :except ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    suspend fun episodesWithAds(podcastId: Long, except: Long, limit: Int): List<Long>

    @Insert
    suspend fun insertAll(list: List<AdSegmentEntity>)

    @Transaction
    suspend fun replace(episodeId: Long, list: List<AdSegmentEntity>) {
        clear(episodeId)
        if (list.isNotEmpty()) insertAll(list)
    }
}

@Dao
interface ClipDao {
    @Query("SELECT * FROM clips ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips ORDER BY createdAt DESC")
    suspend fun all(): List<ClipEntity>

    @Query("SELECT DISTINCT episodeId FROM clips ORDER BY episodeId")
    suspend fun episodeIds(): List<Long>

    @Query("SELECT * FROM clips WHERE episodeId = :episodeId ORDER BY startMs")
    fun observeForEpisode(episodeId: Long): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips WHERE id = :id")
    suspend fun get(id: Long): ClipEntity?

    @Insert
    suspend fun insert(c: ClipEntity): Long

    @Update
    suspend fun update(c: ClipEntity)

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface StatsDao {
    /** Every episode with history, clips or a star, plus archived ones from unsubscribed podcasts. */
    @Query(
        """SELECT e.id AS id, e.podcastId AS podcastId, p.title AS podcastTitle, e.title AS title, e.durationSec AS durationSec,
                  e.publishedAt AS publishedAt, e.played AS played, e.favourite AS favourite, e.guid AS guid, p.feedUrl AS feedUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.favourite = 1 OR e.id IN (SELECT episodeId FROM playback_events) OR e.id IN (SELECT episodeId FROM clips)
           UNION ALL
           SELECT a.episodeId AS id, NULL AS podcastId, a.podcastTitle AS podcastTitle, a.title AS title, a.durationSec AS durationSec,
                  a.publishedAt AS publishedAt, a.played AS played, a.favourite AS favourite, a.guid AS guid, a.feedUrl AS feedUrl
           FROM episode_archive a WHERE a.episodeId NOT IN (SELECT id FROM episodes)"""
    )
    suspend fun episodes(): List<StatsEpisodeRow>

    /** Episodes with listening state worth carrying to another app or device. */
    @Query("SELECT $EP FROM episodes e WHERE e.played = 1 OR e.positionMs > 0 OR e.favourite = 1")
    suspend fun episodesWithState(): List<EpisodeEntity>

    @Query("SELECT * FROM episode_archive")
    suspend fun archived(): List<EpisodeArchiveEntity>

    @Query("DELETE FROM episode_archive WHERE episodeId = :id")
    suspend fun unarchive(id: Long)

    @Upsert
    suspend fun archive(list: List<EpisodeArchiveEntity>)

    @Query("SELECT DISTINCT episodeId FROM playback_events")
    suspend fun episodeIdsWithEvents(): List<Long>
}

@Dao
interface InsightDao {
    @Query("SELECT * FROM episode_insights WHERE episodeId = :episodeId")
    fun observe(episodeId: Long): Flow<EpisodeInsightEntity?>

    @Upsert
    suspend fun save(insight: EpisodeInsightEntity)

    /** The summary, and the start of the show notes, for a line on what each episode is about. */
    @Query(
        """SELECT e.id AS id, i.summary AS summary, CASE WHEN i.summary IS NULL THEN substr(e.showNotes, 1, :notes) END AS notes
           FROM episodes e LEFT JOIN episode_insights i ON i.episodeId = e.id WHERE e.id IN (:ids)"""
    )
    suspend fun about(ids: List<Long>, notes: Int): List<AboutRow>

    @Query("DELETE FROM episode_insights WHERE episodeId = :episodeId")
    suspend fun delete(episodeId: Long)
}
