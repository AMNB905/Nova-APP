package com.am.music.data.model

import android.net.Uri

enum class SongSource { LOCAL, ONLINE }

/** 在线音源平台；key 与后端路由前缀一致（/Music/qq/、/Music/wy/）。 */
enum class OnlinePlatform(val key: String, val label: String) {
    QQ("qq", "QQ音乐"),
    NETEASE("netease", "网易云"),
    QISHUI("qishui", "汽水"),
    BODIAN("bodian", "波点"),
    KUGOU("kugou", "酷狗"),
    /** 旧版酷狗概念版数据继续用 `kg:` 标识；入口已并入 [KUGOU]，仅用于兼容已保存曲目/歌单。 */
    KUGOU_CONCEPT("kg", "酷狗");

    /** 界面只展示的入口（酷狗标准版/概念版已合并）。 */
    val isPrimaryEntry: Boolean
        get() = this != KUGOU_CONCEPT

    /** 兼容旧数据时把概念版归到统一的酷狗入口。 */
    fun unified(): OnlinePlatform = if (this == KUGOU_CONCEPT) KUGOU else this

    companion object {
        val primaryEntries: List<OnlinePlatform> = entries.filter { it.isPrimaryEntry }

        fun fromKey(key: String?): OnlinePlatform? = entries.firstOrNull { it.key == key }

        fun unified(platform: OnlinePlatform?): OnlinePlatform? =
            if (platform == KUGOU_CONCEPT) KUGOU else platform
    }
}

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uri: Uri,
    val albumArtUri: Uri? = null,
    val source: SongSource = SongSource.LOCAL,
    val localPath: String? = null,
    val platform: OnlinePlatform? = null,
    val coverUrl: String? = null,
    val streamUrl: String? = null,
    /**
     * 本地缓存里已经有这首歌**完整**音频时，记下缓存对应的音质档位（mini/standard/hq/lossless…）。
     * 非空表示「可以脱网播」：此时 [uri] 只是个占位地址，真正读的是磁盘缓存。
     */
    val cachedQuality: String? = null,
    /**
     * 平台侧的**另一个 id**：QQ 的数字 songid（`extra.song_id`）。
     *
     * `id` 是 songmid（直链、歌词都按它走），但「相似歌曲」那个接口要的是数字 id，
     * 两套标识缺一不可。只在顺手能从接口读到的地方带上（榜单/每日推荐/歌单），
     * 落库不存它——查不到就不显示入口，而不是留个点了没反应的按钮。
     */
    /**
     * 已**下载**（不是播放缓存）的档位。非空时 [uri] 指向 filesDir 里的真实文件，
     * 不依赖直链、不依赖 LRU，离线一定放得出来。
     */
    val downloadedQuality: String? = null,
    /**
     * 平台侧的**另一个 id**：QQ 的数字 songid（`extra.song_id`）。
     *
     * `id` 是 songmid（直链、歌词都按它走），但「相似歌曲」那个接口要的是数字 id，
     * 两套标识缺一不可。只在顺手能从接口读到的地方带上（榜单/每日推荐/歌单），
     * 落库不存它——查不到就不显示入口，而不是留个点了没反应的按钮。
     */
    val sourceId: String? = null,
    /** 榜单名次（从 1 开始）；非榜单来源为空。 */
    val rank: Int? = null,
    /** 名次变化：正数上升、负数下降、0 持平、null 表示该榜单没有涨跌数据。 */
    val rankDelta: Int? = null,
    /** 是否新上榜。 */
    val rankNew: Boolean = false,
) {
    /**
     * 跨来源唯一键。本地保持原 MediaStore id（兼容既有收藏/歌单数据），
     * 在线为「平台:id」，避免网易数字 id 与本地 id 撞车。
     */
    val key: String
        get() = when {
            source == SongSource.LOCAL || platform == null -> id
            else -> "${platform.key}:$id"
        }

    val isOnline: Boolean
        get() = source == SongSource.ONLINE || platform != null

    /**
     * 界面与通知栏统一用的封面地址。
     *
     * 一张封面在两个字段里流转：[albumArtUri] 是本地曲（MediaStore 的 content://）和
     * 在线接口解析时顺手填好的；[coverUrl] 是同步到服务端的纯字符串。
     * 从服务端 JSON 还原回来的曲目（一起听房间、听歌成就的最近常听、云端曲库、
     * 视频转音乐缓存）只带得出 [coverUrl] —— 0.7.65 及之前播放页只读
     * [albumArtUri]，这些途径点进来的歌就只有音符占位、没有封面。
     *
     * 所以「显示哪张图」只走这一个口子：先 [albumArtUri]，没有再用 [coverUrl]。
     * `http://` 一律抬成 `https://`：targetSdk 34 默认禁明文，http 图床在 9.0+ 上
     * 连请求都发不出去（Coil 和自有下载器都一样），抬成 https 才有一半以上的机会能取到。
     */
    val artworkUri: Uri?
        get() {
            val raw = albumArtUri?.toString()
                ?: coverUrl?.takeIf { it.isNotBlank() }
                ?: return null
            return runCatching { Uri.parse(upgrade(raw)) }.getOrNull()
        }

    private fun upgrade(raw: String): String =
        if (raw.startsWith("http://")) "https://" + raw.removePrefix("http://") else raw
}
