package com.am.music.data.online

import com.am.music.data.security.SecuritySession
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * 业务请求的统一出口：签名头、401 重签、单飞、超时都在这里。
 *
 * 其余失败按原逻辑返回 null，调用方各自降级。
 *
 * 同时在飞的同一条 `path?query` 只会有一条：后到的调用等它的结果（单飞）。
 * 首页、歌单、预取、封面预热经常在同一刻要同一份数据，去重之后既少打接口，
 * 也不会因为上游限流把几条都拖死。
 */
internal class MusicHttp(
    private val baseUrl: String,
    private val security: SecuritySession?,
) {

    /**
     * 同一条请求的单飞表：同一个 `path?query` 只允许一条在飞，后来的等它的结果。
     *
     * 这一层是「并发承受能力」的地基——首页、歌单抽屉、预取、封面预热会在同一刻
     * 各自要同一份数据，没有它就会同一条接口被并发打三四次，既慢又容易被上游限流。
     */
    private val inflight = ConcurrentHashMap<String, Deferred<String?>>()

    /** 单飞协程的作用域：不跟随调用方的生命周期，调用方取消也不会把公共请求打断。 */
    private val apiScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun request(
        path: String,
        params: Map<String, String>,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): String? {
        val query = buildQuery(params)
        val key = "$path?$query"
        inflight[key]?.let { running ->
            runCatching { running.await() }.getOrNull()?.let { return it }
        }
        val job = apiScope.async { execute("GET", path, query, null, readTimeoutMs) }
        inflight[key] = job
        return try {
            job.await()
        } catch (e: Exception) {
            null
        } finally {
            inflight.remove(key, job)
        }
    }

    suspend fun post(
        path: String,
        params: Map<String, String>,
        body: ByteArray,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): String? = execute("POST", path, buildQuery(params), body, readTimeoutMs)

    private fun buildQuery(params: Map<String, String>): String =
        params.entries
            .filter { it.value.isNotEmpty() }
            .joinToString("&") { "${it.key}=${encode(it.value)}" }

    private suspend fun execute(
        method: String,
        path: String,
        query: String,
        body: ByteArray?,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): String? {
        val fullUrl = baseUrl + path + if (query.isEmpty()) "" else "?$query"
        val signer = security
        repeat(2) { attempt ->
            val headers = if (signer == null) {
                emptyMap()
            } else {
                runCatching { signer.headersFor(method, path, query, body) }
                    .getOrDefault(emptyMap())
            }
            val result = try {
                send(method, fullUrl, headers, body, readTimeoutMs)
            } catch (e: Exception) {
                return null
            }
            when {
                result.first in 200..299 -> return result.second
                result.first == 401 && signer != null && attempt == 0 -> signer.invalidate()
                else -> return null
            }
        }
        return null
    }

    private fun send(
        method: String,
        fullUrl: String,
        headers: Map<String, String>,
        body: ByteArray?,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Pair<Int, String?> {
        val connection = URL(fullUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-store")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (method != "GET") {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                val payload = body ?: ByteArray(0)
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            // 成功读完不调用 disconnect()：保留 keep-alive 连接给下一次接口 /
            // 播放直链解析复用，省掉频繁重新握手（TLS）的开销。
            return code to text
        } catch (e: Exception) {
            runCatching { connection.disconnect() }
            throw e
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000

        /** 歌单全量取回（几百首要服务端逐首拉）单独给的长超时。 */
        const val PLAYLIST_TIMEOUT_MS = 90_000

        private const val USER_AGENT = "AMMusic/0.6.41 (Android)"
    }
}
