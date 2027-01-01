package com.am.music.data.mc

import com.am.music.util.toHex

import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** 一次小说预下载的实时进度；done 只计成功落盘的章节，failed 计失败章节。 */
data class PredownloadState(
    val active: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val finished: Boolean = false,
)

/**
 * 小说预下载的本地仓库：把书籍目录与章节正文落到独立目录（filesDir/mc_predownload），
 * 不走普通缓存的 TTL，清理设置页可以单独清掉。文件名用内容键的 SHA-256，避免路径问题。
 */
class McPredownloadStore(private val dir: File) {

    fun putBook(book: McBook) {
        write(bookFile(book.sourceId, book.id), book.toJson().toString())
    }

    fun readBook(sourceId: String, bookId: String): McBook? {
        val text = read(bookFile(sourceId, bookId)) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return runCatching { parseBook(obj) }.getOrNull()?.takeIf { it.id.isNotEmpty() }
    }

    fun putChapter(sourceId: String, bookId: String, chapterId: String, content: McChapterContent) {
        write(chapterFile(sourceId, bookId, chapterId), content.toJson().toString())
    }

    fun readChapter(sourceId: String, bookId: String, chapterId: String): McChapterContent? {
        val text = read(chapterFile(sourceId, bookId, chapterId)) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return runCatching { parseChapterContent(obj) }.getOrNull()
    }

    fun hasChapter(sourceId: String, bookId: String, chapterId: String): Boolean =
        chapterFile(sourceId, bookId, chapterId).isFile

    fun bytes(): Long {
        if (!dir.isDirectory) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    @Synchronized
    fun clear() {
        runCatching { dir.deleteRecursively() }
    }

    private fun bookFile(sourceId: String, bookId: String): File = File(dir, "book_${hash("$sourceId/$bookId")}")

    private fun chapterFile(sourceId: String, bookId: String, chapterId: String): File =
        File(dir, "chapter_${hash("$sourceId/$bookId/$chapterId")}")

    private fun read(file: File): String? {
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    @Synchronized
    private fun write(file: File, text: String) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    private fun hash(raw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray())
            .toHex()
}

/**
 * 小说预下载任务管理器：进程级运行，按 4 章并发拉取正文并写入 [McPredownloadStore]。
 * 已下载章节自动跳过；取消或失败后再次开始会从缺口继续。
 *
 * 同一本书只保留一个当前任务：重新开始会取消旧任务，旧任务的手尾不会覆盖新状态，
 * 也不会把新任务从任务表里误删；清空预下载会等所有在途任务停下后再删文件。
 */
class McPredownloadManager(
    private val api: McApi,
    private val store: McPredownloadStore,
    private val scope: CoroutineScope,
) {
    private val _states = MutableStateFlow<Map<String, PredownloadState>>(emptyMap())
    val states: StateFlow<Map<String, PredownloadState>> = _states.asStateFlow()

    private val lock = Any()
    private val clearMutex = Mutex()
    /** 每本书当前最新的任务。 */
    private val jobs = ConcurrentHashMap<String, Job>()
    /** 仍在运行的全部任务（含已被新任务顶替、还在收尾的旧任务），清空时一起取消并等待。 */
    private val allJobs: MutableSet<Job> =
        Collections.newSetFromMap(ConcurrentHashMap<Job, Boolean>())
    private var clearing = false

    fun start(book: McBook, chapters: List<McChapter>) {
        if (book.isManga) return
        val targets = chapters.filter { it.id.isNotBlank() && !it.locked }
        if (targets.isEmpty()) return
        val key = book.key
        synchronized(lock) {
            if (clearing) return
            jobs.remove(key)?.cancel()
            _states.update { map ->
                map + (key to PredownloadState(
                    active = true,
                    total = targets.size,
                    done = 0,
                    failed = 0,
                    finished = false,
                ))
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val self = coroutineContext[Job] ?: return@launch
                var done = 0
                var failed = 0
                try {
                    store.putBook(book)
                    done = targets.count { store.hasChapter(book.sourceId, book.id, it.id) }
                    updateStateFor(key, self) { it.copy(active = true, done = done, failed = failed) }
                    val pending = targets.filter { !store.hasChapter(book.sourceId, book.id, it.id) }
                    pending.chunked(CONCURRENCY).forEach { batch ->
                        coroutineScope {
                            val results = batch.map { chapter ->
                                async {
                                    val content = try {
                                        api.chapter(book.sourceId, book.id, chapter.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        null
                                    }
                                    if (content != null) {
                                        store.putChapter(book.sourceId, book.id, chapter.id, content)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }.awaitAll()
                            results.forEach { ok ->
                                if (ok) done++ else failed++
                            }
                            updateStateFor(key, self) {
                                it.copy(active = true, done = done, failed = failed)
                            }
                        }
                    }
                    updateStateFor(key, self) {
                        it.copy(active = false, done = done, failed = failed, finished = true)
                    }
                } catch (e: CancellationException) {
                    updateStateFor(key, self) {
                        it.copy(active = false, done = done, failed = failed, finished = false)
                    }
                    throw e
                } catch (e: Exception) {
                    updateStateFor(key, self) {
                        it.copy(active = false, done = done, failed = failed, finished = true)
                    }
                } finally {
                    jobs.remove(key, self)
                    allJobs.remove(self)
                }
            }
            jobs[key] = job
            allJobs.add(job)
            job.start()
        }
    }

    fun cancel(bookKey: String) {
        synchronized(lock) {
            if (clearing) return
            val job = jobs.remove(bookKey)
            job?.cancel()
            if (job != null) {
                _states.update { map ->
                    val state = map[bookKey] ?: return@update map
                    if (!state.active) map else map + (bookKey to state.copy(active = false, finished = false))
                }
            }
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            if (clearing) return
            val keys = jobs.keys.toList()
            keys.forEach { key ->
                jobs.remove(key)?.cancel()
                _states.update { map ->
                    val state = map[key] ?: return@update map
                    if (!state.active) map else map + (key to state.copy(active = false, finished = false))
                }
            }
        }
    }

    /** 取消全部任务，等在途写入全部收尾后再清掉预下载文件与进度状态。 */
    suspend fun clearAll() = clearMutex.withLock {
        val running: List<Job>
        synchronized(lock) {
            clearing = true
            running = allJobs.toList()
            jobs.clear()
            _states.value = emptyMap()
        }
        try {
            running.forEach { it.cancel() }
            running.joinAll()
            synchronized(lock) { store.clear() }
        } finally {
            synchronized(lock) { clearing = false }
        }
    }

    /** 只有任务仍是这本书的「当前任务」时才允许改状态，避免被取消的旧任务覆盖新任务。 */
    private fun updateStateFor(key: String, job: Job, transform: (PredownloadState) -> PredownloadState) {
        synchronized(lock) {
            if (jobs[key] !== job) return
            _states.update { map ->
                val old = map[key] ?: PredownloadState()
                map + (key to transform(old))
            }
        }
    }

    private companion object {
        const val CONCURRENCY = 4
    }
}

