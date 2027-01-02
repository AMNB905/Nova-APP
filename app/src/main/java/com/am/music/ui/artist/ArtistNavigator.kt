package com.am.music.ui.artist

import com.am.music.data.model.OnlinePlatform

/** QQ 音乐、网易云、波点、酷狗（标准版/概念版统一入口）、汽水音乐都有歌手页。 */
val OnlinePlatform.hasSingerApi: Boolean
    get() = this == OnlinePlatform.QQ || this == OnlinePlatform.NETEASE ||
        this == OnlinePlatform.BODIAN || this == OnlinePlatform.KUGOU ||
        this == OnlinePlatform.KUGOU_CONCEPT || this == OnlinePlatform.QISHUI

/**
 * 全局「看歌手」入口。
 *
 * 歌手名散落在所有列表行、播放页、⋮ 菜单里，逐个页面往下传回调要改几十个调用点。
 * 这里沿用 IslandNavigator 的做法：根布局注入一次导航闭包，
 * 其余地方直接调用 [open]，不用层层透传。
 * 没有注入（预览、单测）或音源不支持时返回 false，调用方据此决定要不要画可点样式。
 */
object ArtistNavigator {

    private var opener: ((OnlinePlatform, String) -> Unit)? = null

    fun bind(handler: ((OnlinePlatform, String) -> Unit)?) {
        opener = handler
    }

    /** 这个歌手名点得动吗：音源有歌手接口 + 名字非空 + 根布局已注入。 */
    fun canOpen(platform: OnlinePlatform?, artist: String?): Boolean =
        platform?.hasSingerApi == true && !artist.isNullOrBlank() && opener != null

    fun open(platform: OnlinePlatform?, artist: String?): Boolean {
        if (!canOpen(platform, artist)) return false
        opener?.invoke(platform!!.unified(), artist!!.trim())
        return true
    }

    /**
     * 合作曲的歌手字段拆成一个个名字。
     *
     * 两个音源都用「/」「、」拼多位歌手（`周杰伦/费玉清`），拿整串去搜歌手页是搜不到的。
     * 只认这两个分隔符：`Simon & Garfunkel`、`Earth, Wind & Fire` 这类本身带符号的组合名
     * 不能被拆坏，所以 `&`「,」都留着不切。
     */
    fun splitArtists(artist: String?): List<String> {
        if (artist.isNullOrBlank()) return emptyList()
        return artist.split('/', '、', '，', '；', ';', '|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
}