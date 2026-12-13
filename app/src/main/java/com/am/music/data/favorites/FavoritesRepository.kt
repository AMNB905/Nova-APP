package com.am.music.data.favorites

import android.content.Context
import com.am.music.data.db.FavoriteEntity
import com.am.music.data.db.FavoritesDao
import com.am.music.data.db.toFavoriteEntity
import com.am.music.data.db.toSong
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class FavoritesRepository(
    private val dao: FavoritesDao,
    context: Context? = null,
    private val newestFirstProvider: () -> Boolean = { true },
) {

    val favoriteIds: Flow<List<String>> = dao.observeIds()

    /** 收藏列表（含在线曲目）：本地曲目用传入的本地曲库刷新，其余按库里存的元数据还原。 */
    fun observeSongs(localLibrary: Map<String, Song>): Flow<List<Song>> =
        dao.observeAll().map { entries -> entries.mapNotNull { it.toSong(localLibrary) } }

    /** 同上，曲库给流：还没扫完也先出列表，扫完自动补齐本地歌的封面。 */
    fun observeSongs(localLibrary: StateFlow<Map<String, Song>>): Flow<List<Song>> =
        combine(dao.observeAll(), localLibrary) { entries, library ->
            entries.mapNotNull { it.toSong(library) }
        }

    suspend fun isFavorite(songId: String): Boolean = dao.isFavorite(songId)

    // ── 删除墓碑：修「本地移除后云同步把歌复活」——
    // 收藏云同步是并集合并，本地删掉的那首不发墓碑，下次同步会被云端补回来。
    // 墓碑记在 prefs（key → 删除时刻），推送时随 deletedFavorites 上云，加回时清除。

    private val tombPrefs = context?.getSharedPreferences("favorites_tombstones", Context.MODE_PRIVATE)

    private fun recordTombstone(songId: String) {
        tombPrefs?.edit()?.putLong(songId, System.currentTimeMillis())?.apply()
    }

    private fun clearTombstone(songId: String) {
        tombPrefs?.edit()?.remove(songId)?.apply()
    }

    private fun tombstonedIds(): Set<String> = tombPrefs?.all?.keys ?: emptySet()

    /** 推送云同步用：删除过的收藏（墓碑未过期的），服务端据此不再把歌复活。 */
    fun deletedFavoritesOnce(): List<Pair<String, Long>> =
        tombPrefs?.all?.map { (k, v) -> k to (v as? Long ?: 0L) }?.sortedBy { it.second } ?: emptyList()

    private suspend fun removeInternal(songId: String) {
        dao.remove(songId)
        recordTombstone(songId)
    }

    /** 一次清空：收藏页给「清空」，逐首点取消太慢。 */
    suspend fun clearAll() {
        val ids = allFavorites().map { it.songId }
        dao.clearAll()
        ids.forEach { recordTombstone(it) }
    }

    suspend fun toggle(songId: String): Boolean {
        return if (dao.isFavorite(songId)) {
            removeInternal(songId)
            false
        } else {
            dao.add(FavoriteEntity(songId, System.currentTimeMillis(), position = nextPositionForNew()))
            clearTombstone(songId)
            true
        }
    }

    /** 收藏时把曲目信息一起落库，这样在线曲目重开 App 也还在、也能播。 */
    suspend fun toggle(song: Song): Boolean {
        return if (dao.isFavorite(song.key)) {
            removeInternal(song.key)
            false
        } else {
            dao.add(song.toFavoriteEntity().copy(position = nextPositionForNew()))
            clearTombstone(song.key)
            true
        }
    }

    // ── 排序：position 升序，未排过的（0）按 addedAt 展示 ──────────────

    /** 新歌落位：新歌在上 → 最小 position-1；新歌在下 → 最大 position+1。 */
    private suspend fun nextPositionForNew(): Long = if (newestFirstProvider()) {
        (dao.minPosition() ?: 0L) - 1L
    } else {
        (dao.maxPosition() ?: 0L) + 1L
    }

    /** 拖动排序落库：展示顺序的第 index 首拿到 position = index。 */
    suspend fun reorder(songIds: List<String>) {
        songIds.forEachIndexed { index, id -> dao.updatePosition(id, index.toLong()) }
    }

    /** 「新加入在上 / 在下」切换：按 addedAt 整体重排一遍 position。 */
    suspend fun reorderByAddedAt(newestFirst: Boolean) {
        val rows = allFavorites()
        val sorted = if (newestFirst) rows.sortedByDescending { it.addedAt } else rows.sortedBy { it.addedAt }
        reorder(sorted.map { it.songId })
    }

    // ── 云同步专用（见 AccountManager）─────────────────────

    /** 一次性全量：同步推送时序列化用。 */
    suspend fun allFavorites(): List<FavoriteEntity> = dao.allFavoritesOnce()

    /** 云端拉回来的收藏直接落库（绕过 toggle 的「存在即删除」语义）；本地删过的（墓碑内）不再复活。 */
    suspend fun addFavorite(entity: FavoriteEntity) {
        if (entity.songId in tombstonedIds()) return
        dao.add(entity.copy(position = entity.position.takeIf { it != 0L } ?: nextPositionForNew()))
        clearTombstone(entity.songId)
    }
}
