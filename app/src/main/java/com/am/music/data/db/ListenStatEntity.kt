package com.am.music.data.db

import androidx.room.Entity

/**
 * 听歌统计明细：按「本地日期 + 小时 + 歌曲」聚合成一行累计时长。
 *
 * 不存流水账：同一首歌在同一小时听着实时长不断增加，只更新这一行，
 * 表体积只跟听过的歌和天数有关。日期用本地时区的 yyyy-MM-dd，跨时区/改时区时
 * 按发生时刻所在时区落桶，查询按日期字符串范围筛即可。
 */
@Entity(
    tableName = "listen_stats",
    primaryKeys = ["dayKey", "hour", "songKey"],
)
data class ListenStatEntity(
    val dayKey: String,
    val hour: Int,
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val uri: String?,
    val durationMs: Long,
    val lastPlayedAt: Long,
)