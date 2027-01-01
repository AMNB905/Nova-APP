package com.am.music.data.cache

import com.am.music.util.toHex
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 接口原文 + 过期时间的内存 LRU + 磁盘二级缓存：
 * 内存不切线程，磁盘读写全部放 IO 线程；过期清理节流并按时间淘汰，避免越用越卡。
 */
internal class ResponseTtlCache(
    private val dir: File?,
    version: String = "",
    private val maxMemoryEntries: Int = 128,
    private val maxDiskFiles: Int = 200,
) {
    private data class Entry(val expiresAt: Long, val text: String)

    private val versionPrefix = if (version.isEmpty()) "" else "v=$version|"
    private val lock = Any()
    private val memory = object : LinkedHashMap<String, Entry>(maxMemoryEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > maxMemoryEntries
    }
    private val lastSweepAt = AtomicLong(0L)
    private val digest = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    fun key(path: String, params: Map<String, String>): String {
        val raw = buildString {
            append(versionPrefix)
            append(path)
            params.toSortedMap().forEach { (k, v) ->
                append('|').append(k).append('=').append(v)
            }
        }
        val md = digest.get()!!
        md.reset()
        return md.digest(raw.toByteArray(Charsets.UTF_8)).toHex()
    }

    /** 先查内存（命中不切线程）；未命中再去磁盘读，磁盘 IO 永远在 IO 线程。 */
    suspend fun read(key: String, now: Long = System.currentTimeMillis()): String? {
        synchronized(lock) {
            memory[key]?.let { entry ->
                if (entry.expiresAt > now) return entry.text
                memory.remove(key)
            }
        }
        val folder = dir ?: return null
        return withContext(Dispatchers.IO) {
            val file = File(folder, key)
            if (!file.isFile) return@withContext null
            val text = runCatching { file.readText() }.getOrNull() ?: return@withContext null
            val split = text.indexOf('\n')
            if (split <= 0) return@withContext null
            val expiresAt = text.substring(0, split).toLongOrNull() ?: return@withContext null
            val body = text.substring(split + 1)
            if (expiresAt <= now) {
                runCatching { file.delete() }
                return@withContext null
            }
            synchronized(lock) { memory[key] = Entry(expiresAt, body) }
            body
        }
    }

    /** 写内存立即可见，磁盘写入放到 IO 线程并做临时文件原子替换。 */
    suspend fun write(key: String, text: String, expiresAt: Long) {
        synchronized(lock) { memory[key] = Entry(expiresAt, text) }
        val folder = dir ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                if (!folder.exists()) folder.mkdirs()
                val file = File(folder, key)
                val tmp = File(folder, "$key.tmp")
                val payload = "$expiresAt\n$text"
                tmp.writeText(payload)
                if (!tmp.renameTo(file)) {
                    file.writeText(payload)
                    tmp.delete()
                }
                trimDisk(folder)
            }
        }
    }

    /**
     * 目录整理：每 60 秒最多一次，先删过期项和 .tmp，超过上限再按时间淘汰最旧的。
     */
    private fun trimDisk(folder: File) {
        val now = System.currentTimeMillis()
        val last = lastSweepAt.get()
        if (now - last < SWEEP_INTERVAL_MS || !lastSweepAt.compareAndSet(last, now)) return
        val files = folder.listFiles() ?: return
        if (files.size <= maxDiskFiles) return
        val now2 = System.currentTimeMillis()
        for (f in files) {
            if (f.name.endsWith(".tmp")) {
                f.delete()
                continue
            }
            // 只读第一行过期时间，别把整章正文读进内存只为判断是否过期。
            val head = runCatching {
                f.bufferedReader().use { it.readLine()?.toLongOrNull() }
            }.getOrNull()
            if (head == null || head <= now2) f.delete()
        }
        val remaining = folder.listFiles() ?: return
        if (remaining.size <= maxDiskFiles) return
        remaining.sortedBy { it.lastModified() }
            .take(remaining.size - maxDiskFiles)
            .forEach { runCatching { it.delete() } }
    }

    fun bytes(): Long {
        val folder = dir ?: return 0L
        if (!folder.isDirectory) return 0L
        return runCatching {
            folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun clear() {
        synchronized(lock) { memory.clear() }
        val folder = dir ?: return
        runCatching { folder.listFiles()?.forEach { it.deleteRecursively() } }
    }

    private companion object {
        const val SWEEP_INTERVAL_MS = 60_000L
    }
}
