package com.am.music.data.model

/**
 * 榜单条目。
 *
 * [id] 是各平台固定不变的榜单标识（QQ/波点是 topid/榜单 id，网易云/汽水是歌单/榜单 id，
 * 酷狗是 rankid）。完整目录由服务端统一接口返回；[RankingBoards] 里的本地列表只作为
 * 目录尚未加载完成时的首屏兜底。
 */
data class RankingBoard(
    val id: String,
    val name: String,
    val note: String = "",
    val platform: OnlinePlatform = OnlinePlatform.NETEASE,
    /** 榜单分组码（各平台自定的分类序号，按服务端返回顺序排列）。 */
    val group: Int = 0,
    val groupName: String = "",
    val description: String = "",
    val coverUrl: String? = null,
    val updateFrequency: String = "",
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val updatedAt: String = "",
) {
    /** 缓存 / 去重用的唯一键：两个平台的数字 id 会撞，所以加平台前缀。 */
    val key: String get() = "${platform.key}:$id"
}

object RankingBoards {

    /** 网易云核心榜（playlist id 长期固定），目录未返回前先用这 4 个。 */
    val NETEASE: List<RankingBoard> = listOf(
        RankingBoard(id = "19723756", name = "飙升榜", note = "此刻增长最快", platform = OnlinePlatform.NETEASE, groupName = "官方榜"),
        RankingBoard(id = "3778678", name = "热歌榜", note = "全网最热", platform = OnlinePlatform.NETEASE, groupName = "官方榜"),
        RankingBoard(id = "3779629", name = "新歌榜", note = "最新发布", platform = OnlinePlatform.NETEASE, groupName = "官方榜"),
        RankingBoard(id = "2884035", name = "原创榜", note = "独立音乐", platform = OnlinePlatform.NETEASE, groupName = "官方榜"),
    )

    /** QQ 音乐核心榜（topid 取自 y.qq.com 官方榜单），目录未返回前先用这 4 个。 */
    val QQ: List<RankingBoard> = listOf(
        RankingBoard(id = "62", name = "飙升榜", note = "此刻涨得最快", platform = OnlinePlatform.QQ, groupName = "巅峰榜"),
        RankingBoard(id = "26", name = "热歌榜", note = "全网最热", platform = OnlinePlatform.QQ, groupName = "巅峰榜"),
        RankingBoard(id = "27", name = "新歌榜", note = "最新发布", platform = OnlinePlatform.QQ, groupName = "巅峰榜"),
        RankingBoard(id = "4", name = "流行指数榜", note = "流行度加权", platform = OnlinePlatform.QQ, groupName = "巅峰榜"),
    )

    /** 汽水音乐 4 个官方榜，目录接口未返回前兜底。 */
    val QISHUI: List<RankingBoard> = listOf(
        RankingBoard(
            id = "7036274230471712007", name = "热歌榜", note = "每日更新 · 50 首",
            platform = OnlinePlatform.QISHUI, groupName = "官方榜",
            description = "汽水音乐内每日热度最高的50首歌，每日更新", updateFrequency = "每日更新", trackCount = 50,
        ),
        RankingBoard(
            id = "7060812597884869927", name = "新歌榜", note = "每日更新 · 50 首",
            platform = OnlinePlatform.QISHUI, groupName = "官方榜",
            description = "汽水音乐新歌榜，每日更新", updateFrequency = "每日更新", trackCount = 50,
        ),
        RankingBoard(
            id = "7061475546400005410", name = "欧美热歌榜", note = "每周更新 · 50 首",
            platform = OnlinePlatform.QISHUI, groupName = "官方榜",
            description = "汽水音乐欧美热歌榜，每周更新", updateFrequency = "每周更新", trackCount = 50,
        ),
        RankingBoard(
            id = "7415959718721494311", name = "音乐人歌曲榜", note = "每周更新 · 50 首",
            platform = OnlinePlatform.QISHUI, groupName = "官方榜",
            description = "抖音音乐人开放平台上传歌曲，综合每周站内热度进行排序展示", updateFrequency = "每周更新", trackCount = 50,
        ),
    )

    /** 波点音乐热门原生榜，目录接口未返回前兜底。 */
    val BODIAN: List<RankingBoard> = listOf(
        RankingBoard(id = "16", name = "热歌榜", note = "热门歌曲", platform = OnlinePlatform.BODIAN, group = 0, groupName = "置顶位"),
        RankingBoard(id = "17", name = "新歌榜", note = "最新上架", platform = OnlinePlatform.BODIAN, group = 0, groupName = "置顶位"),
        RankingBoard(id = "93", name = "飙升榜", note = "热度飙升", platform = OnlinePlatform.BODIAN, group = 1, groupName = "热力榜"),
        RankingBoard(id = "104", name = "华语流行榜", note = "华语热歌", platform = OnlinePlatform.BODIAN, group = 1, groupName = "热力榜"),
    )

    val ALL: List<RankingBoard> = NETEASE + QQ + QISHUI + BODIAN

    /** 本地兜底列表；完整目录由服务端接口动态返回。 */
    fun of(platform: OnlinePlatform): List<RankingBoard> = when (platform.unified()) {
        OnlinePlatform.QQ -> QQ
        OnlinePlatform.NETEASE -> NETEASE
        OnlinePlatform.QISHUI -> QISHUI
        OnlinePlatform.BODIAN -> BODIAN
        else -> emptyList()
    }
}
