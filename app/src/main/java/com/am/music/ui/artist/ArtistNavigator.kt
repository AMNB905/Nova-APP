package com.am.music.ui.artist

import com.am.music.data.model.OnlinePlatform

/** 目前只有 QQ 音乐和网易云有歌手接口；汽水 / 波点没有歌手主页。 */
val OnlinePlatform.hasSingerApi: Boolean
    get() = this == OnlinePlatform.QQ || this == OnlinePlatform.NETEASE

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
        opener?.invoke(platform!!, artist!!.trim())
        return true
    }
}