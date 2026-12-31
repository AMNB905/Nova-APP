package com.am.music.data.video

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 一条番剧观看记录：每部番只保留最近观看的一集与进度。 */
data class VideoWatchRecord(
    val bangumiId: Int,
    val title: String,
    val cover: String,
    val episode: Int,
    val episodeTitle: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

/**
 * 影视观看历史与断点续播的本地持久化。
 *
 * 存 SharedPreferences（JSON 数组），按最近观看倒序，最多 100 部；
 * 播放器定期写进度，影视首页「历史」和悬浮播放器直接读这里。
 */
class VideoHistoryRepository(context: Context) {

    private val prefs = context.getSharedPreferences("nova_video_history", Context.MODE_PRIVATE)
    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<VideoWatchRecord>> = _records.asStateFlow()

    @Synchronized
    fun saveProgress(
        bangumiId: Int,
        title: String,
        cover: String,
        episode: Int,
        episodeTitle: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (bangumiId <= 0 || episode <= 0) return
        val now = System.currentTimeMillis()
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val old = _records.value.firstOrNull { it.bangumiId == bangumiId }
        val record = VideoWatchRecord(
            bangumiId = bangumiId,
            title = title.ifBlank { old?.title.orEmpty().ifBlank { "番剧 $bangumiId" } },
            cover = cover.ifBlank { old?.cover.orEmpty() },
            episode = episode,
            episodeTitle = episodeTitle.ifBlank {
                if (old?.episode == episode) old.episodeTitle else ""
            },
            positionMs = if (safeDur > 0L) safePos.coerceAtMost(safeDur) else safePos,
            durationMs = safeDur,
            updatedAt = now,
        )
        val next = buildList {
            add(record)
            _records.value.forEach { if (it.bangumiId != bangumiId) add(it) }
        }.sortedByDescending { it.updatedAt }.take(100)
        _records.value = next
        persist(next)
    }

    fun recordFor(bangumiId: Int, episode: Int): VideoWatchRecord? {
        return _records.value.firstOrNull { it.bangumiId == bangumiId && it.episode == episode }
            ?: _records.value.firstOrNull { it.bangumiId == bangumiId }
    }

    fun latest(): VideoWatchRecord? = _records.value.firstOrNull()

    @Synchronized
    fun clear() {
        _records.value = emptyList()
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    private fun persist(records: List<VideoWatchRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.bangumiId)
                    put("title", r.title)
                    put("cover", r.cover)
                    put("ep", r.episode)
                    put("epTitle", r.episodeTitle)
                    put("pos", r.positionMs)
                    put("dur", r.durationMs)
                    put("at", r.updatedAt)
                },
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    private fun load(): List<VideoWatchRecord> {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id")
                    if (id <= 0) continue
                    add(
                        VideoWatchRecord(
                            bangumiId = id,
                            title = o.optString("title").ifBlank { "番剧 $id" },
                            cover = o.optString("cover"),
                            episode = o.optInt("ep", 1).coerceAtLeast(1),
                            episodeTitle = o.optString("epTitle"),
                            positionMs = o.optLong("pos").coerceAtLeast(0L),
                            durationMs = o.optLong("dur").coerceAtLeast(0L),
                            updatedAt = o.optLong("at"),
                        ),
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_RECORDS = "records"
    }
}
