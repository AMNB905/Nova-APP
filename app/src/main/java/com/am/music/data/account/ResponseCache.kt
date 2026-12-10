package com.am.music.data.account

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * 账户接口「只读响应」的原始 JSON 快照，专门用来给页面铺首帧。
 *
 * 为什么存原始 JSON 而不是解析后的模型：会话、私聊、公开主页、房间列表这些模型
 * 都只有 `fromJson`，没有 `toJson`。为了秒开去手写一遍序列化，既啰嗦又容易和
 * 服务端字段脱节。直接在 HTTP 底座上按请求键落原文，读的时候复用各自的
 * `fromJson`，永远和线上字段同源。
 *
 * 两层：进程内 Map（同进程第二次进页面零 IO）+ `cacheDir/api_cache/<scope>/`
 * 文件（冷启动也有）。按登录用户分目录，切换账号/登出不会串号。
 *
 * 只缓存 GET（以及显式指定键的只读 POST），写操作一律不进缓存：缓存的是"上
 * 一次看到的样子"，写操作的真值要等界面自己乐观更新后由服务端来对齐。
 */
class ResponseCache(context: Context) {

    companion object {
        /** 超过这个天数的快照不再当首帧用（社交数据变化快，太旧反而误导）。 */
        private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    }

    private val root = File(context.cacheDir, "api_cache")
    private val memory = HashMap<String, String>()

    @Volatile
    private var scope: String = "guest"

    /** 换账号：清内存，文件按目录天然隔离。 */
    fun setScope(owner: String) {
        val next = owner.ifBlank { "guest" }
        if (next == scope) return
        scope = next
        synchronized(memory) { memory.clear() }
    }

    fun put(key: String, text: String) {
        if (key.isBlank() || text.isBlank()) return
        synchronized(memory) { memory[key] = text }
        runCatching {
            val file = fileOf(key)
            file.parentFile?.mkdirs()
            file.writeText(text)
        }
    }

    fun get(key: String): String? {
        synchronized(memory) { memory[key] }?.let { return it }
        return runCatching {
            val file = fileOf(key)
            if (!file.isFile) return null
            if (System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS) {
                runCatching { file.delete() }
                return null
            }
            file.readText().also { synchronized(memory) { memory[key] = it } }
        }.getOrNull()
    }

    /** 启动时把常用页面预读进内存，进页那一帧就不用碰磁盘。 */
    fun warm(keys: Collection<String>) {
        keys.filter { it.isNotBlank() }.forEach { get(it) }
    }

    fun clear() {
        synchronized(memory) { memory.clear() }
        runCatching { root.deleteRecursively() }
    }

    private fun fileOf(key: String): File = File(File(root, scope), hash(key) + ".json")

    private fun hash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
