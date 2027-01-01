package com.am.music.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ListeningStatsDao {

    @Query("SELECT * FROM listen_stats")
    abstract fun observeAll(): Flow<List<ListenStatEntity>>

    @Query("SELECT * FROM listen_stats")
    abstract suspend fun getAll(): List<ListenStatEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(entity: ListenStatEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAll(entities: List<ListenStatEntity>)

    /** 命中已有桶就累加；返回 0 表示这个「日期 + 小时 + 歌曲」还没落过库。 */
    @Query(
        "UPDATE listen_stats SET " +
            "durationMs = durationMs + :deltaMs, " +
            "title = :title, artist = :artist, album = :album, " +
            "coverUrl = :coverUrl, uri = :uri, lastPlayedAt = :lastPlayedAt " +
            "WHERE dayKey = :dayKey AND hour = :hour AND songKey = :songKey"
    )
    abstract suspend fun increment(
        dayKey: String,
        hour: Int,
        songKey: String,
        title: String,
        artist: String,
        album: String,
        coverUrl: String?,
        uri: String?,
        deltaMs: Long,
        lastPlayedAt: Long,
    ): Int

    @Transaction
    open suspend fun addDuration(
        dayKey: String,
        hour: Int,
        songKey: String,
        title: String,
        artist: String,
        album: String,
        coverUrl: String?,
        uri: String?,
        deltaMs: Long,
        lastPlayedAt: Long,
    ) {
        val updated = increment(
            dayKey = dayKey,
            hour = hour,
            songKey = songKey,
            title = title,
            artist = artist,
            album = album,
            coverUrl = coverUrl,
            uri = uri,
            deltaMs = deltaMs,
            lastPlayedAt = lastPlayedAt,
        )
        if (updated == 0) {
            insert(
                ListenStatEntity(
                    dayKey = dayKey,
                    hour = hour,
                    songKey = songKey,
                    title = title,
                    artist = artist,
                    album = album,
                    coverUrl = coverUrl,
                    uri = uri,
                    durationMs = deltaMs,
                    lastPlayedAt = lastPlayedAt,
                )
            )
        }
    }

    @Query("DELETE FROM listen_stats")
    abstract suspend fun clear()
}