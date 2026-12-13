package com.am.music.data.recent

import com.am.music.data.db.RecentSongEntity
import com.am.music.data.db.RecentSongsDao
import com.am.music.data.db.toRecentSongEntity
import com.am.music.data.db.toSong
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** 一条播放记录：歌 + 什么时候听的。最近页要按天分段，所以时间得跟着走。 */
data class PlayedSong(val song: Song, val playedAt: Long)

class RecentlyPlayedRepository(private val dao: RecentSongsDao) {

    val count: Flow<Int> = dao.observeCount()

    /** 全部历史，不截断：听过的每一首都在，靠 [RecentSongEntity.playedAt] 排序。 */
    fun observeSongs(localLibrary: Map<String, Song>): Flow<List<Song>> =
        dao.observeRecent().map { rows -> rows.mapNotNull { it.toSong(localLibrary) } }

    /**
     * 本地曲库是流的时候用这个：曲库还没扫完也能先出列表（在线歌不依赖曲库，
     * 本地歌用库里存的 uri 兜底），扫完再自动重发一遍，把封面补齐。
     */
    fun observeSongs(localLibrary: StateFlow<Map<String, Song>>): Flow<List<Song>> =
        combine(dao.observeRecent(), localLibrary) { rows, library ->
            rows.mapNotNull { it.toSong(library) }
        }

    fun observeEntries(localLibrary: Map<String, Song>): Flow<List<PlayedSong>> =
        dao.observeRecent().map { rows ->
            rows.mapNotNull { entity -> entity.toSong(localLibrary)?.let { PlayedSong(it, entity.playedAt) } }
        }

    /** 同上，供「最近听过」页首帧直接出内容。 */
    fun observeEntries(localLibrary: StateFlow<Map<String, Song>>): Flow<List<PlayedSong>> =
        combine(dao.observeRecent(), localLibrary) { rows, library ->
            rows.mapNotNull { entity -> entity.toSong(library)?.let { PlayedSong(it, entity.playedAt) } }
        }

    suspend fun record(song: Song) {
        if (song.key.isBlank()) return
        dao.record(song.toRecentSongEntity())
    }

    suspend fun clear() = dao.clear()
}
