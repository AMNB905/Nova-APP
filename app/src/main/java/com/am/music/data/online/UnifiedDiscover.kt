package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import java.util.Locale

/** 一页刷歌推荐流：曲目 + 下一次请求要带的游标。 */
data class PersonalizedFeedPage(
    val tracks: List<Song> = emptyList(),
    val nextSession: Int = 1,
    val hasMore: Boolean = false,
)

/**
 * 五个音源融合推荐页的纯数据合并规则：
 * - 热词：QQ + 网易云，去重后交错排列；
 * - 推荐歌单：网易云 + 酷狗，去重后交错排列；
 * - 每日推荐：QQ + 网易云 + 酷狗 + 波点，按「歌名 + 歌手」跨源去重后交错排列；
 * - 猜你喜欢：五个音源的刷歌推荐流按源交错，跨源同曲只保留先出现的那一首。
 *
 * 交错而不是整段拼接，是为了让首屏三行歌曲栏里不同音源均匀露出，而不是一整列都是同一家。
 */
internal object UnifiedDiscover {
    val hotSources: List<OnlinePlatform> = listOf(OnlinePlatform.QQ, OnlinePlatform.NETEASE)
    val playlistSources: List<OnlinePlatform> = listOf(OnlinePlatform.NETEASE, OnlinePlatform.KUGOU)
    val dailySources: List<OnlinePlatform> = listOf(
        OnlinePlatform.QQ,
        OnlinePlatform.NETEASE,
        OnlinePlatform.KUGOU,
        OnlinePlatform.BODIAN,
    )
    val feedSources: List<OnlinePlatform> get() = OnlinePlatform.primaryEntries

    private const val HOT_LIMIT = 14
    private const val PLAYLIST_LIMIT = 16
    private const val DAILY_LIMIT = 36
    internal const val FEED_MERGE_LIMIT = 36

    fun merge(
        hotBySource: Map<OnlinePlatform, List<String>>,
        playlistsBySource: Map<OnlinePlatform, List<OnlinePlaylist>>,
        dailyBySource: Map<OnlinePlatform, List<Song>>,
        reachable: Boolean? = null,
    ): DiscoverFeed {
        val hot = interleave(
            hotSources.map { hotBySource[it].orEmpty() },
            HOT_LIMIT,
        ) { normalizeText(it) }
        val playlists = interleave(
            playlistSources.map { playlistsBySource[it].orEmpty() },
            PLAYLIST_LIMIT,
        ) { "${it.platform.unified().key}:${it.id}" }
        val daily = interleave(
            dailySources.map { dailyBySource[it].orEmpty() },
            DAILY_LIMIT,
        ) { songKey(it) }
        return DiscoverFeed(
            hotKeywords = hot,
            playlists = playlists,
            dailySongs = daily,
            reachable = reachable,
        )
    }

    fun mergeFeeds(feeds: Map<OnlinePlatform, DiscoverFeed>): DiscoverFeed {
        val reachableValues = feeds.values.mapNotNull { it.reachable }
        return merge(
            hotBySource = feeds.mapValues { it.value.hotKeywords },
            playlistsBySource = feeds.mapValues { it.value.playlists },
            dailyBySource = feeds.mapValues { it.value.dailySongs },
            reachable = if (reachableValues.isEmpty()) null else reachableValues.any { it },
        )
    }

    fun mergePersonalized(
        tracksBySource: Map<OnlinePlatform, List<Song>>,
        limit: Int = FEED_MERGE_LIMIT,
        sources: List<OnlinePlatform> = feedSources,
    ): List<Song> = interleave(
        sources.map { tracksBySource[it].orEmpty() },
        limit,
    ) { songKey(it) }

    /** 跨音源同曲判断：只认规范化后的歌名 + 歌手，不比较平台自己的 id。 */
    fun songKey(song: Song): String = "${normalizeText(song.title)}|${normalizeText(song.artist)}"

    fun normalizeText(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

    private fun <T> interleave(lists: List<List<T>>, limit: Int, key: (T) -> String): List<T> {
        if (limit <= 0) return emptyList()
        val seen = HashSet<String>(limit * 2)
        val merged = ArrayList<T>(limit)
        val maxSize = lists.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxSize) {
            for (list in lists) {
                val item = list.getOrNull(index) ?: continue
                val itemKey = key(item)
                if (itemKey.isBlank() || !seen.add(itemKey)) continue
                merged += item
                if (merged.size >= limit) return merged
            }
        }
        return merged
    }
}
