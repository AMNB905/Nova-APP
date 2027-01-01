package com.am.music.data.cover

import com.am.music.util.toHex

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 裁剪参数：以「正方形视窗」为基准，1f = 正好铺满；offsets 是视窗宽度的比例。 */
data class CoverTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/**
 * 一首歌的自定义封面（0.7.44）。
 *
 * 文件都复制进应用私有目录（`filesDir/covers/`），不长期持有相册的 content:// 权限：
 * 用户清相册、卸载图库都不影响播放页那张封面；卸载 App 时随私有目录一起清掉。
 *
 * 0.7.45 起只支持图片：0.7.44 的视频封面用 TextureView 播放，不同机型上取景会错位，
 * 已整体移除；旧版本留下的 `.mp4` 文件在读取时当没配过封面处理并顺手清掉。
 */
data class CustomCover(
    val songKey: String,
    val path: String,
    val transform: CoverTransform,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("path", path)
        .put("scale", transform.scale.toDouble())
        .put("dx", transform.offsetX.toDouble())
        .put("dy", transform.offsetY.toDouble())

    fun fileExists(): Boolean = runCatching { File(path).isFile }.getOrDefault(false)

    fun fileUri(): Uri = Uri.fromFile(File(path))

    companion object {
        fun fromJson(songKey: String, o: JSONObject): CustomCover? {
            // 0.7.44 存的视频封面（video=true）直接视为无效
            if (o.optBoolean("video")) return null
            val path = o.optString("path")
            if (path.isBlank()) return null
            return CustomCover(
                songKey = songKey,
                path = path,
                transform = CoverTransform(
                    scale = o.optDouble("scale", 1.0).toFloat(),
                    offsetX = o.optDouble("dx", 0.0).toFloat(),
                    offsetY = o.optDouble("dy", 0.0).toFloat(),
                ),
            )
        }
    }
}

/**
 * 「歌曲封面修改」的本地存储（0.7.46 起是**进程内单例**）。
 *
 * 只按 songKey 存一条覆盖：同一首歌换了图再换就等于替换，恢复默认就删掉这一条。
 * 数据量很小（一条几十字节 + 一个文件），用 SharedPreferences 足够，不引数据库。
 *
 * 为什么做成单例 + [StateFlow]：以前只有播放页自己 `get()` 一次，改完封面后
 * 迷你播放器、队列、歌单列表、通知栏还是旧图，得杀进程重进才刷新。
 * 现在「谁改谁广播」，所有展示封面的地方订阅同一份 map，改完当场全局生效。
 */
class CoverOverrideStore private constructor(private val context: Context) {

    companion object {
        private const val PREFS = "am_custom_covers"
        private const val KEY_MAP = "covers"

        @Volatile
        private var instance: CoverOverrideStore? = null

        /** 全进程唯一实例；所有页面拿到的都是同一份数据。 */
        fun of(context: Context): CoverOverrideStore =
            instance ?: synchronized(this) {
                instance ?: CoverOverrideStore(context.applicationContext).also { instance = it }
            }

        /** 给播放内核用：某首歌当前的自定义封面文件（没有就 null）。 */
        fun artworkFor(songKey: String): Uri? = instance?.get(songKey)?.fileUri()
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** songKey → 自定义封面。UI 订阅它，保存/清除后整棵树自动重组。 */
    private val _covers = MutableStateFlow(load())
    val covers: StateFlow<Map<String, CustomCover>> = _covers.asStateFlow()

    fun get(songKey: String): CustomCover? = _covers.value[songKey]

    /** 把用户选的图片复制进私有目录，返回落盘后的文件。 */
    fun importFile(uri: Uri, songKey: String): File? {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val target = File(dir, "${hash(songKey)}.jpg")
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
        }.isSuccess
        if (!ok) return null
        // 顺手清掉旧版视频封面留下的 mp4
        File(dir, "${hash(songKey)}.mp4").delete()
        return target
    }

    fun save(songKey: String, path: String, transform: CoverTransform) {
        val cover = CustomCover(songKey, path, transform)
        publish(_covers.value.toMutableMap().apply { put(songKey, cover) })
    }

    fun clear(songKey: String) {
        val old = _covers.value[songKey]
        publish(_covers.value.toMutableMap().apply { remove(songKey) })
        old?.path?.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
    }

    private fun publish(next: Map<String, CustomCover>) {
        writeMap(next)
        _covers.value = next
    }

    private fun load(): Map<String, CustomCover> {
        val raw = runCatching { JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val result = LinkedHashMap<String, CustomCover>()
        var dirty = false
        raw.keys().forEach { key ->
            val o = raw.optJSONObject(key) ?: return@forEach
            val cover = CustomCover.fromJson(key, o)
            if (cover == null || !cover.fileExists()) {
                // 文件被系统清理 / 旧版视频封面：静默回落到默认封面
                dirty = true
                o.optString("path").takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
            } else {
                result[key] = cover
            }
        }
        if (dirty) writeMap(result)
        return result
    }

    private fun writeMap(map: Map<String, CustomCover>) {
        val json = JSONObject()
        map.forEach { (key, cover) -> json.put(key, cover.toJson()) }
        prefs.edit().putString(KEY_MAP, json.toString()).apply()
    }

    private fun hash(key: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return bytes.toHex()
    }
}

