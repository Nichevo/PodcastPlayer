package app.podcastplayer.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PodcastEntity::class, EpisodeEntity::class, QueueEntry::class, PlaybackEventEntity::class,
        PlaylistEntity::class, PlaylistEntry::class, RuleEntity::class,
        TranscriptEntity::class, TranscriptSegmentEntity::class, AdSegmentEntity::class, ClipEntity::class,
        EpisodeArchiveEntity::class, EpisodeInsightEntity::class,
    ],
    version = 8,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
    abstract fun episodes(): EpisodeDao
    abstract fun queue(): QueueDao
    abstract fun events(): PlaybackEventDao
    abstract fun playlists(): PlaylistDao
    abstract fun rules(): RuleDao
    abstract fun transcripts(): TranscriptDao
    abstract fun ads(): AdDao
    abstract fun clips(): ClipDao
    abstract fun stats(): StatsDao
    abstract fun insights(): InsightDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "podcastplayer.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) = createSearchTable(db)
                })
                .build()

        /**
         * Full-text index over transcript lines (docid = transcript_segments.id). Room doesn't
         * manage it, so it is created here on every open and kept in step by TranscriptStore.
         */
        fun createSearchTable(db: SupportSQLiteDatabase) {
            try {
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS transcript_fts USING fts4(text, tokenize=unicode61)")
            } catch (e: Exception) {
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS transcript_fts USING fts4(text)")
            }
        }

        /** Phase 2: playlists, auto-add rules, expiry and per-podcast trim. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE podcasts ADD COLUMN trimIntroSec INTEGER")
                db.execSQL("ALTER TABLE podcasts ADD COLUMN trimOutroSec INTEGER")
                db.execSQL("ALTER TABLE podcasts ADD COLUMN expireAfterDays INTEGER")
                db.execSQL("ALTER TABLE up_next ADD COLUMN expiresAt INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, smart INTEGER NOT NULL, queryJson TEXT, download INTEGER NOT NULL, " +
                        "position INTEGER NOT NULL, createdAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS playlist_entries (playlistId INTEGER NOT NULL, episodeId INTEGER NOT NULL, " +
                        "position INTEGER NOT NULL, source TEXT NOT NULL, expiresAt INTEGER, PRIMARY KEY(playlistId, episodeId))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_entries_episodeId ON playlist_entries (episodeId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS rules (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, " +
                        "enabled INTEGER NOT NULL, position INTEGER NOT NULL, conditionsJson TEXT NOT NULL, actionJson TEXT NOT NULL)"
                )
            }
        }

        /** Phase 3: transcripts, transcript search, detected ads, clips and per-podcast ad skipping. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE podcasts ADD COLUMN autoSkipAds INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS transcripts (episodeId INTEGER NOT NULL, status INTEGER NOT NULL, source TEXT, " +
                        "detail TEXT, timed INTEGER NOT NULL, progress REAL NOT NULL, error TEXT, segmentCount INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL, PRIMARY KEY(episodeId))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS transcript_segments (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "episodeId INTEGER NOT NULL, position INTEGER NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, " +
                        "text TEXT NOT NULL, speaker TEXT)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transcript_segments_episodeId ON transcript_segments (episodeId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS ad_segments (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, episodeId INTEGER NOT NULL, " +
                        "startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, source TEXT NOT NULL, confidence REAL NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ad_segments_episodeId ON ad_segments (episodeId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS clips (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, episodeId INTEGER NOT NULL, " +
                        "startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, text TEXT NOT NULL, note TEXT, audioPath TEXT, " +
                        "createdAt INTEGER NOT NULL, podcastTitle TEXT NOT NULL, episodeTitle TEXT NOT NULL, episodeGuid TEXT NOT NULL, " +
                        "feedUrl TEXT NOT NULL, episodeLink TEXT, artworkUrl TEXT)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_clips_episodeId ON clips (episodeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_clips_createdAt ON clips (createdAt)")
                createSearchTable(db)
            }
        }

        /** Phase 4: keep the names of unsubscribed episodes that have listening history. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS episode_archive (episodeId INTEGER NOT NULL, podcastTitle TEXT NOT NULL, " +
                        "feedUrl TEXT NOT NULL, title TEXT NOT NULL, guid TEXT NOT NULL, durationSec INTEGER, " +
                        "publishedAt INTEGER NOT NULL, played INTEGER NOT NULL, favourite INTEGER NOT NULL, PRIMARY KEY(episodeId))"
                )
            }
        }

        /** Record which output device (car, earbuds, speaker) each playback event went to. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playback_events ADD COLUMN device TEXT")
            }
        }

        /** Podcast folders and per-podcast new-episode notifications. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE podcasts ADD COLUMN folder TEXT")
                db.execSQL("ALTER TABLE podcasts ADD COLUMN notifyNew INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Up to five stars. An episode that was a favourite gets all of them. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episodes ADD COLUMN stars INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE episodes SET stars = 5 WHERE favourite = 1")
            }
        }

        /** On-device chapters and summaries. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS episode_insights (episodeId INTEGER NOT NULL, summary TEXT, " +
                        "chaptersJson TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(episodeId))"
                )
            }
        }
    }
}
