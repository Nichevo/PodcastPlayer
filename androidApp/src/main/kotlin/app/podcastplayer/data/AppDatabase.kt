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
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
    abstract fun episodes(): EpisodeDao
    abstract fun queue(): QueueDao
    abstract fun events(): PlaybackEventDao
    abstract fun playlists(): PlaylistDao
    abstract fun rules(): RuleDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "podcastplayer.db")
                .addMigrations(MIGRATION_1_2)
                .build()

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
    }
}
