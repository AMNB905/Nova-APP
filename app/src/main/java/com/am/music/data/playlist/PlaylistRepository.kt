package com.am.music.data.playlist

import com.am.music.data.db.PlaylistDao
import com.am.music.data.db.PlaylistEntity
import com.am.music.data.db.PlaylistSongEntity
import com.am.music.data.db.PlaylistWithCount
import com.am.music.data.db.toPlaylistSongEntity
import com.am.music.data.db.toSong
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class PlaylistRepository(
    private val dao: PlaylistDao,
    /** 「最新在上」开关（来自 SettingsRepository）；true 时新歌插到歌单最前面。 */
    private val newestFirstProvider: () -> Boolean = { false },
) {

    fun observePlaylists(): Flow<List<PlaylistWithCount>> = dao.observePlaylistsWithCount()

    fun observePlaylist(playlistId: Long): Flow<PlaylistEntity?> = dao.observePlaylist(playlistId)

    fun observeSongIds(playlistId: Long): Flow<List<String>> = dao.observeSongIds(playlistId)

    /** 歌单曲目（含在线曲目），本地曲目用传入的本地曲库刷新。 */
    fun observeSongs(playlistId: Long, localLibrary: Map<String, Song>): Flow<List<Song>> =
        dao.observeSongs(playlistId).map { rows -> rows.mapNotNull { it.toSong(localLibrary) } }

    /** 同上，曲库给流：曲库没扫完也先出内容，扫完自动补齐本地歌封面。 */
    fun observeSongs(playlistId: Long, localLibrary: StateFlow<Map<String, Song>>): Flow<List<Song>> =
        combine(dao.observeSongs(playlistId), localLibrary) { rows, library ->
            rows.mapNotNull { it.toSong(library) }
        }

    suspend fun create(name: String): Long =
        dao.create(PlaylistEntity(name = uniqueName(name, excludeId = -1L), createdAt = System.currentTimeMillis()))

    /**
     * 建一个带曲目的歌单（导入用）。
     *
     * 曲目按传入顺序落 position；同一首歌重复出现时只留第一条（`playlist_songs` 的主键是
     * 「歌单 + songId」，上游歌单里重复收同一首是常事，重复插会被 REPLACE 顶掉并打乱顺序）。
     */
    suspend fun createWithSongs(name: String, songs: List<Song>, isPublic: Boolean = false): Long {
        val now = System.currentTimeMillis()
        val unique = songs.distinctBy { it.key }
        val rows = unique.mapIndexed { index, song ->
            song.toPlaylistSongEntity(playlistId = 0, position = index).copy(addedAt = now)
        }
        return dao.createWithSongs(
            PlaylistEntity(name = name, createdAt = now, isPublic = isPublic),
            rows,
        )
    }

    suspend fun rename(playlistId: Long, name: String) =
        dao.rename(playlistId, uniqueName(name, excludeId = playlistId))

    /**
     * 同名歌单在墙上只能靠封面区分，「添加到歌单」里也是两行一样的字，很容易加错。
     * 撞名就追加「 (2)」「 (3)」，和导入路径用的是同一套后缀逻辑。
     */
    private suspend fun uniqueName(raw: String, excludeId: Long): String {
        val name = raw.trim().ifEmpty { "未命名歌单" }
        val existing = runCatching { dao.namesExcept(excludeId) }.getOrDefault(emptyList())
        if (name !in existing) return name
        var suffix = 2
        while ("$name ($suffix)" in existing) suffix++
        return "$name ($suffix)"
    }

    /** 自定义封面：传 null = 恢复默认（海报墙退回第一首歌的封面）。文件生命周期由调用方管。 */
    suspend fun setCover(playlistId: Long, path: String?) = dao.updateCoverPath(playlistId, path)

    /** 主页公开开关（本地标记；云端由 AccountManager 同步）。 */
    suspend fun setPublic(playlistId: Long, public: Boolean) = dao.setPublic(playlistId, public)

    suspend fun delete(playlistId: Long) {
        // 先清子表再删主表，顺序反了 FK 还没机会级联
        dao.clearSongs(playlistId)
        dao.delete(playlistId)
    }

    suspend fun addSong(playlistId: Long, song: Song) {
        // 已在歌单里就跳过：REPLACE 会把它删掉再插到队尾，把用户排好的顺序打乱
        if (dao.hasSong(playlistId, song.key) > 0) return
        val position = nextPosition(playlistId)
        dao.addSong(song.toPlaylistSongEntity(playlistId, position))
    }

    suspend fun addSong(playlistId: Long, songId: String) {
        if (dao.hasSong(playlistId, songId) > 0) return
        val position = nextPosition(playlistId)
        dao.addSong(
            PlaylistSongEntity(
                playlistId = playlistId,
                songId = songId,
                position = position,
                addedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun removeSong(playlistId: Long, songId: String) = dao.removeSong(playlistId, songId)

    suspend fun reorder(playlistId: Long, songIds: List<String>) =
        dao.updatePositions(playlistId, songIds)

    /** 追加位置：普通模式排队尾；「最新在上」模式插到当前最前面（min-1）。 */
    private suspend fun nextPosition(playlistId: Long): Int =
        if (newestFirstProvider()) (dao.minPosition(playlistId) ?: 0) - 1
        else dao.songCount(playlistId)

    suspend fun playlistIdsFor(songId: String): List<Long> = dao.playlistIdsFor(songId)

    // ── 云同步专用（见 AccountManager）─────────────────────

    /** 一次性歌单全量：同步推送时序列化用。 */
    suspend fun playlistsOnce(): List<PlaylistEntity> = dao.playlistsOnce()

    /** 一次性曲目全量（含元数据列）：同步推送时序列化用。 */
    suspend fun songsOnce(playlistId: Long): List<PlaylistSongEntity> = dao.songsOnce(playlistId)
}
