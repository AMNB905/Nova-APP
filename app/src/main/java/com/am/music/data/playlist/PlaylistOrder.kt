package com.am.music.data.playlist

/**
 * 歌单页的自定义顺序，对应 Coda 的 LibraryPlaylistOrder：
 * - 存的是歌单 id，按用户拖出来的先后，一行一个；
 * - 还没排过的新歌单（或导入后才出现的）排在最前，其余按已保存的先后；
 * - 空列表就是默认顺序（新歌单在前）。
 */
object PlaylistOrder {

    fun decode(raw: String?): List<Long> =
        raw.orEmpty().lineSequence().mapNotNull { it.trim().toLongOrNull() }.toList()

    fun encode(ids: List<Long>): String = ids.joinToString("\n")

    fun <T> apply(stored: List<Long>, entries: List<T>, id: (T) -> Long): List<T> {
        if (stored.isEmpty()) return entries
        val rank = stored.withIndex().associate { (index, value) -> value to index }
        val unplaced = entries.filter { rank[id(it)] == null }
        val placed = entries.filter { rank[id(it)] != null }.sortedBy { rank[id(it)] }
        return unplaced + placed
    }
}