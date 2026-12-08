package com.am.music.playback

import android.content.Context
import android.net.Uri
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.model.SongSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「上次听到哪」的落盘。
 *
 * 进程被系统杀掉后播放器什么都不剩，下次打开只能从零开始。这里只存两样东西：
 * 最近一次的歌 + 队列 + 位置，启动时按原样摆回去，点播放就从上次那句接着放。
 *
 * 存 JSON 而不是序列化框架：Song 字段不多，用系统自带的 org.json 足够，
 * 也省掉给 model 加注解、给整个工程加插件的代价。
 */
object PlaybackResume {

    private const val PREFS = "playback_resume"
    private const val KEY_SONG = "song"
    private const val KEY_POSITION = "position"
    private const val KEY_QUEUE = "queue"
    private const val KEY_INDEX = "index"

    /**
     * 队列最多存这么多首。
     *
     * 之前是 120：700 首的歌单被杀进程后只剩「当前前 40 + 后 80」，用户直接感知为「队列丢了」。
     * 队列 JSON 只在队列本身变化时写（位置更新只写一个 long），2000 首 ≈ 几百 KB，
     * 冷启动解析一次几十毫秒，换来「重启后队列还是原来那条」。
     */
    const val MAX_QUEUE = 2000

    data class Snapshot(
        val queue: List<Song>,
        val index: Int,
        val positionMs: Long,
    )

    private var savedQueueHash: Int = 0
    private var savedIndex: Int = -1

    fun save(context: Context, song: Song?, positionMs: Long, queue: List<Song>, index: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (song == null) {
            prefs.edit().clear().apply()
            savedQueueHash = 0
            savedIndex = -1
            return
        }
        val trimmed = queue.take(MAX_QUEUE)
        val safeIndex = index.coerceIn(0, (trimmed.size - 1).coerceAtLeast(0))
        val hash = trimmed.hashCode()
        val editor = prefs.edit().putLong(KEY_POSITION, positionMs.coerceAtLeast(0L))
        val queueChanged = hash != savedQueueHash || !prefs.contains(KEY_QUEUE)
        // 在同一个队列里切歌时队列哈希不变，但「当前是第几首」变了；
        // 只按队列哈希写会把 KEY_INDEX 永远停在第一次的值，重启就接着放错的那首。
        if (queueChanged || safeIndex != savedIndex) {
            savedQueueHash = hash
            savedIndex = safeIndex
            editor.putInt(KEY_INDEX, safeIndex).putString(KEY_SONG, song.toJson().toString())
        }
        if (queueChanged) {
            editor.putString(KEY_QUEUE, JSONArray().apply {
                trimmed.forEach { put(it.toJson()) }
            }.toString())
        }
        editor.apply()
    }

    fun load(context: Context): Snapshot? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = runCatching { JSONArray(prefs.getString(KEY_QUEUE, null) ?: return null) }.getOrNull()
            ?: return null
        if (array.length() == 0) return null
        val queue = buildList {
            for (i in 0 until array.length()) {
                runCatching { array.getJSONObject(i).toSong() }.getOrNull()?.let { add(it) }
            }
        }
        if (queue.isEmpty()) return null
        val index = prefs.getInt(KEY_INDEX, 0).coerceIn(0, queue.size - 1)
        return Snapshot(queue, index, prefs.getLong(KEY_POSITION, 0L))
    }

    private fun Song.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("uri", uri.toString())
        put("source", source.name)
        artworkUri?.let { put("albumArtUri", it.toString()) }
        localPath?.let { put("localPath", it) }
        platform?.let { put("platform", it.key) }
        coverUrl?.let { put("coverUrl", it) }
        streamUrl?.let { put("streamUrl", it) }
        cachedQuality?.let { put("cachedQuality", it) }
        downloadedQuality?.let { put("downloadedQuality", it) }
        sourceId?.let { put("sourceId", it) }
    }

    private fun JSONObject.toSong(): Song = Song(
        id = getString("id"),
        title = getString("title"),
        artist = getString("artist"),
        album = optString("album", ""),
        durationMs = optLong("durationMs", 0L),
        uri = Uri.parse(optString("uri", "")),
        albumArtUri = (optString("albumArtUri", null) ?: optString("coverUrl", null))
            ?.takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) },
        source = SongSource.entries.firstOrNull { it.name == optString("source") } ?: SongSource.LOCAL,
        localPath = optString("localPath", null),
        platform = OnlinePlatform.fromKey(optString("platform", null)),
        coverUrl = optString("coverUrl", null),
        streamUrl = optString("streamUrl", null),
        cachedQuality = optString("cachedQuality", null),
        downloadedQuality = optString("downloadedQuality", null),
        sourceId = optString("sourceId", null),
    )
}
