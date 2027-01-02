package com.am.music.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FavoriteEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        RecentSongEntity::class,
        DownloadEntity::class,
        ListenStatEntity::class,
    ],
    version = 9,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun favoritesDao(): FavoritesDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun recentSongsDao(): RecentSongsDao
    abstract fun downloadsDao(): DownloadsDao
    abstract fun listeningStatsDao(): ListeningStatsDao

    companion object {

        /**
         * 1 → 2：给收藏表和歌单曲目表补上曲目信息列。
         * 旧行只有 songId，新列一律 NULL/0，读取时仍会走「本地曲库反查」这条老路径，不会丢数据。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("favorites", "playlist_songs").forEach { table ->
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `platform` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `title` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `artist` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `album` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `durationMs` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `coverUrl` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `uri` TEXT")
                }
            }
        }

        /** 2 → 3：新增「最近播放」表（与收藏/歌单同一套曲目信息列）。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recent_songs` (" +
                        "`songId` TEXT NOT NULL, " +
                        "`playedAt` INTEGER NOT NULL, " +
                        "`platform` TEXT, " +
                        "`title` TEXT, " +
                        "`artist` TEXT, " +
                        "`album` TEXT, " +
                        "`durationMs` INTEGER NOT NULL DEFAULT 0, " +
                        "`coverUrl` TEXT, " +
                        "`uri` TEXT, " +
                        "PRIMARY KEY(`songId`))"
                )
            }
        }

        /** 3 → 4：新增「下载」表（一档音质一行，主键 (songKey, quality)，多档可共存）。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (" +
                        "`songKey` TEXT NOT NULL, " +
                        "`quality` TEXT NOT NULL, " +
                        "`songId` TEXT NOT NULL, " +
                        "`platform` TEXT, " +
                        "`sourceId` TEXT, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`album` TEXT NOT NULL, " +
                        "`durationMs` INTEGER NOT NULL DEFAULT 0, " +
                        "`coverUrl` TEXT, " +
                        "`fileName` TEXT NOT NULL, " +
                        "`bytes` INTEGER NOT NULL, " +
                        "`kbps` INTEGER NOT NULL DEFAULT 0, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`songKey`, `quality`))"
                )
            }
        }

        /** 4 → 5：歌单加一列自定义封面路径；旧行是 NULL，正好等于「没设过，用第一首」。 */
        /** 5 → 6：收藏表加 position 自定义排序列（0 = 未排过，按加入时间展示）。 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `favorites` ADD COLUMN `position` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 6 → 7：歌单加一列「是否公开到主页」；旧行默认私有，不会突然把歌单露出去。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlists` ADD COLUMN `isPublic` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlists` ADD COLUMN `coverPath` TEXT")
            }
        }

        /** 7 → 8：新增听歌统计表（按本地日期 + 小时 + 歌曲累计真实收听时长）。 */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listen_stats` (" +
                        "`dayKey` TEXT NOT NULL, " +
                        "`hour` INTEGER NOT NULL, " +
                        "`songKey` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`album` TEXT NOT NULL, " +
                        "`coverUrl` TEXT, " +
                        "`uri` TEXT, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`lastPlayedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`dayKey`, `hour`, `songKey`))"
                )
            }
        }

        /** 8 → 9：回忆坐标——听歌统计桶补播放次数与首次播放时刻，旧行默认 0。 */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `listen_stats` ADD COLUMN `playCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `listen_stats` ADD COLUMN `firstPlayedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "am_music.db")
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                )
                .build()
    }
}
