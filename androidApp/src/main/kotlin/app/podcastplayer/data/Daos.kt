package app.podcastplayer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    @Query(
        """SELECT p.*,
           (SELECT COUNT(*) FROM episodes e WHERE e.podcastId = p.id AND e.played = 0) AS unplayedCount,
           (SELECT MAX(publishedAt) FROM episodes e WHERE e.podcastId = p.id) AS latestAt,
           (SELECT COALESCE(SUM(downloadedBytes), 0) FROM episodes e WHERE e.podcastId = p.id) AS downloadedBytes
           FROM podcasts p ORDER BY latestAt DESC"""
    )
    fun observeAllWithCounts(): Flow<List<PodcastWithCounts>>

    @Query("SELECT * FROM podcasts ORDER BY title COLLATE NOCASE")
    suspend fun all(): List<PodcastEntity>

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

    @Query("DELETE FROM podcasts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episodes WHERE podcastId = :podcastId ORDER BY publishedAt DESC")
    fun observeForPodcast(podcastId: Long): Flow<List<EpisodeEntity>>

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id = :id"""
    )
    fun observeWithPodcast(id: Long): Flow<EpisodeWithPodcast?>

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId WHERE e.id = :id"""
    )
    suspend fun getWithPodcast(id: Long): EpisodeWithPodcast?

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    fun observeLatest(limit: Int): Flow<List<EpisodeWithPodcast>>

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           WHERE e.downloadState = 3 ORDER BY e.publishedAt DESC"""
    )
    suspend fun downloaded(): List<EpisodeWithPodcast>

    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl
           FROM episodes e JOIN podcasts p ON p.id = e.podcastId
           ORDER BY e.publishedAt DESC LIMIT :limit"""
    )
    suspend fun latest(limit: Int): List<EpisodeWithPodcast>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun get(id: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<EpisodeEntity>

    @Query("SELECT * FROM episodes")
    suspend fun everything(): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE podcastId = :podcastId")
    suspend fun forPodcast(podcastId: Long): List<EpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(list: List<EpisodeEntity>): List<Long>

    @Update
    suspend fun update(e: EpisodeEntity)

    @Query("DELETE FROM episodes WHERE podcastId = :podcastId")
    suspend fun deleteForPodcast(podcastId: Long)

    @Query("UPDATE episodes SET positionMs = :positionMs, lastPlayedAt = :now WHERE id = :id")
    suspend fun savePosition(id: Long, positionMs: Long, now: Long)

    @Query("UPDATE episodes SET played = :played, playedAt = :at, positionMs = 0 WHERE id IN (:ids)")
    suspend fun setPlayed(ids: List<Long>, played: Boolean, at: Long?)

    @Query("UPDATE episodes SET favourite = :fav WHERE id = :id")
    suspend fun setFavourite(id: Long, fav: Boolean)

    @Query("UPDATE episodes SET chaptersJson = :json WHERE id = :id")
    suspend fun setChapters(id: Long, json: String)

    @Query(
        """UPDATE episodes SET downloadState = :state, downloadProgress = :progress,
           downloadPath = :path, downloadedBytes = :bytes, downloadError = :error WHERE id = :id"""
    )
    suspend fun setDownload(id: Long, state: Int, progress: Float, path: String?, bytes: Long, error: String?)

    @Query("UPDATE episodes SET downloadProgress = :progress WHERE id = :id")
    suspend fun setProgress(id: Long, progress: Float)

    @Query("SELECT COALESCE(SUM(downloadedBytes), 0) FROM episodes")
    fun observeDownloadedBytes(): Flow<Long>

    /** Marks everything published before [before] as played, e.g. right after an OPML import. */
    @Query("UPDATE episodes SET played = 1, playedAt = :now WHERE podcastId = :podcastId AND publishedAt < :before AND played = 0")
    suspend fun markOlderPlayed(podcastId: Long, before: Long, now: Long)
}

@Dao
interface QueueDao {
    @Query(
        """SELECT e.*, p.title AS podcastTitle, p.imageUrl AS podcastImageUrl, q.position AS position, q.source AS source
           FROM up_next q JOIN episodes e ON e.id = q.episodeId JOIN podcasts p ON p.id = e.podcastId
           ORDER BY q.position"""
    )
    fun observe(): Flow<List<QueuedEpisode>>

    @Query("SELECT episodeId FROM up_next ORDER BY position")
    fun observeIds(): Flow<List<Long>>

    @Query("SELECT episodeId FROM up_next ORDER BY position")
    suspend fun ids(): List<Long>

    @Query("SELECT * FROM up_next")
    suspend fun entries(): List<QueueEntry>

    @Query("DELETE FROM up_next")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<QueueEntry>)

    /** Replaces the whole queue with [ids] in order, keeping each entry's source. */
    @Transaction
    suspend fun replace(ids: List<Long>, sources: Map<Long, String>) {
        clear()
        insertAll(ids.mapIndexed { i, id -> QueueEntry(id, i, sources[id] ?: "user") })
    }
}

@Dao
interface PlaybackEventDao {
    @Insert
    suspend fun insert(e: PlaybackEventEntity)

    @Query("SELECT * FROM playback_events ORDER BY atMillis")
    suspend fun all(): List<PlaybackEventEntity>

    @Query("SELECT COUNT(*) FROM playback_events")
    fun observeCount(): Flow<Int>
}
