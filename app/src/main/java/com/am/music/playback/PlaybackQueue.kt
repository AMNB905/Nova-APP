package com.am.music.playback

import com.am.music.data.model.Song

/** 窗口里的一项：拿 Media3 的下标去查虚拟队列的下标（两者不是一个坐标系）。 */
internal data class WinItem(val vIndex: Int, val song: Song)

/**
 * 队列的两层坐标系。
 *
 * - [virtual]：用户心里的整条队列（整张歌单 / 搜索结果 / 榜单的全量），
 *   顺序、增删、拖动排序都作用在这一层；
 * - [win]：真正交到 Media3 手里、已经签好直链的那一段窗口。
 *
 * 这个类只保存数据与纯坐标换算（按 key 重算窗口下标），
 * 播放器调用与补料逻辑仍在 [PlaybackManager] / QueueFiller / QueueEditor 里。
 */
internal class PlaybackQueue {

    /** 用户意义上的整条队列。 */
    var virtual: List<Song> = emptyList()

    /** 当前曲目在 [virtual] 里的位置。 */
    var index: Int = -1

    /** 交给 Media3 的那一段（顺序必须与播放器里一致）。 */
    val win: MutableList<WinItem> = mutableListOf()

    /** 打乱模式下保留一份原始顺序，关掉打乱要能还原。 */
    var unshuffled: List<Song>? = null

    fun controllerIndexOf(virtualIndex: Int): Int =
        win.indexOfFirst { it.vIndex == virtualIndex }

    /** 增删 / 排序之后，窗口里每一项的虚拟坐标都要按 key 重新对一遍。 */
    fun reindexWindowByKey() {
        val positions = virtual.mapIndexed { i, s -> s.key to i }.toMap()
        val fixed = win.mapNotNull { item ->
            positions[item.song.key]?.let { WinItem(it, item.song) }
        }
        win.clear()
        win += fixed
    }
}
