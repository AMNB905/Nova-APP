package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import org.json.JSONObject

/**
 * 酷狗曲目身份：播放/歌词都要 hash，但高音质直链还依赖 album_audio_id 与 album_id。
 *
 * 三者压进 [com.am.music.data.model.Song.id]，收藏 / 歌单 / 最近播放 / 云库重启后仍能
 * 原样还原，不必扩展数据库列。分隔符用 `-`：hash 是 32 位十六进制、后两项是数字，
 * 不会与分隔符冲突，也不会污染导出文件名或一起听的 `id|source` 键。
 */
internal data class KugouTrackRef(
    val hash: String,
    val albumAudioId: String,
    val albumId: String,
)

internal object KugouTrackCodec {
    fun encode(hash: String, albumAudioId: String, albumId: String): String =
        listOf(hash.trim(), albumAudioId.trim(), albumId.trim()).joinToString("-")

    fun decode(songId: String): KugouTrackRef? {
        val parts = songId.split('-')
        val hash = parts.getOrNull(0)?.trim().orEmpty()
        if (hash.isBlank()) return null
        return KugouTrackRef(
            hash = hash,
            albumAudioId = parts.getOrNull(1)?.trim().orEmpty(),
            albumId = parts.getOrNull(2)?.trim().orEmpty(),
        )
    }
}

internal val OnlinePlatform.isKugou: Boolean
    get() = this == OnlinePlatform.KUGOU || this == OnlinePlatform.KUGOU_CONCEPT

/** 酷狗后端按版本各五个端点，路径表里连续编号 p50–p59；歌手接口在 p60–p67。 */
internal enum class KugouEndpoint {
    SEARCH,
    LINK,
    LYRICS,
    HEALTH,
    DAILY,
}

internal enum class KugouEdition(val label: String) {
    STANDARD("标准版"),
    CONCEPT("概念版");

    fun other(): KugouEdition = if (this == STANDARD) CONCEPT else STANDARD
}

internal fun kugouPath(edition: KugouEdition, endpoint: KugouEndpoint): String {
    val base = if (edition == KugouEdition.CONCEPT) 55 else 50
    return apiPath(String.format(Locale.US, "p%02d", base + endpoint.ordinal))
}

/** 酷狗高潮点端点：路径表 p98（标准版）/ p99（概念版），两版后端同一处理器。 */
internal fun kugouClimaxPath(edition: KugouEdition): String =
    apiPath(if (edition == KugouEdition.CONCEPT) "p99" else "p98")

/** 酷狗刷歌推荐流：路径表 p104（标准版）/ p105（概念版）。 */
internal fun kugouFeedPath(edition: KugouEdition): String =
    apiPath(if (edition == KugouEdition.CONCEPT) "p105" else "p104")

/** 酷狗主题电台：路径表 p108（标准版）/ p109（概念版）。 */
internal fun kugouThemePath(edition: KugouEdition): String =
    apiPath(if (edition == KugouEdition.CONCEPT) "p109" else "p108")

internal fun kugouArtistPathId(edition: KugouEdition, offset: Int): String {
    val base = if (edition == KugouEdition.CONCEPT) 64 else 60
    return String.format(Locale.US, "p%02d", base + offset)
}

/** 酷狗排行榜端点：路径表 p77–p80（标准版 list/song，概念版 list/song）。 */
internal enum class KugouRankEndpoint {
    LIST,
    SONG,
}

internal fun kugouRankPath(edition: KugouEdition, endpoint: KugouRankEndpoint): String {
    val base = if (edition == KugouEdition.CONCEPT) 79 else 77
    return apiPath(String.format(Locale.US, "p%02d", base + endpoint.ordinal))
}

/** 酷狗推荐歌单端点：路径表 p81（标准版）/ p82（概念版）。 */
internal fun kugouRecommendPath(edition: KugouEdition): String =
    apiPath(if (edition == KugouEdition.CONCEPT) "p82" else "p81")

internal data class KugouHealth(
    val ok: Boolean,
    val loggedIn: Boolean,
    val vip: Boolean,
) {
    /** 可用性排序：标准版/概念版同等条件下优先标准版（由 [chooseKugouEdition] 保证）。 */
    val score: Int
        get() = when {
            !ok -> 0
            loggedIn && vip -> 3
            loggedIn -> 2
            else -> 1
        }
}

internal fun parseKugouHealth(body: String?): KugouHealth {
    if (body.isNullOrBlank()) return KugouHealth(false, false, false)
    return runCatching {
        val json = JSONObject(body)
        val data = json.optJSONObject("data") ?: json
        val code = json.optInt("code", 200)
        val ok = data.optBoolean("ok", code == 200 || code == 0)
        val loggedIn = if (data.has("loggedIn")) data.optBoolean("loggedIn", false) else ok
        val vip = data.optBoolean("vip", false) || data.optInt("vipType", 0) > 0
        KugouHealth(ok, loggedIn, vip)
    }.getOrDefault(KugouHealth(false, false, false))
}

internal fun chooseKugouEdition(standard: KugouHealth, concept: KugouHealth): KugouEdition =
    if (concept.score > standard.score) KugouEdition.CONCEPT else KugouEdition.STANDARD

/**
 * 酷狗统一入口的路由器：标准版与概念版共用一个「酷狗」入口，按账号登录/会员状态自动选路。
 *
 * - 两个版本的 health 并发探测，结果缓存 60 秒；同分优先标准版；
 * - 请求失败或返回不可播（如试听）时自动回退另一半，成功的一版提升为偏好；
 * - 旧版概念版曲目（`kg:` 键）不单独存路由，仍走同一套选择与回退。
 */
internal class KugouRouter(
    private val http: MusicHttp,
) {
    @Volatile
    private var preferred: KugouEdition? = null

    @Volatile
    private var cached: Map<KugouEdition, KugouHealth> = emptyMap()

    @Volatile
    private var checkedAtMs: Long = 0L

    private suspend fun probe(): Map<KugouEdition, KugouHealth> = coroutineScope {
        val now = System.currentTimeMillis()
        if (cached.isNotEmpty() && now - checkedAtMs < HEALTH_TTL_MS) {
            return@coroutineScope cached
        }
        val standardJob = async {
            parseKugouHealth(http.request(kugouPath(KugouEdition.STANDARD, KugouEndpoint.HEALTH), emptyMap()))
        }
        val conceptJob = async {
            parseKugouHealth(http.request(kugouPath(KugouEdition.CONCEPT, KugouEndpoint.HEALTH), emptyMap()))
        }
        val map = mapOf(
            KugouEdition.STANDARD to standardJob.await(),
            KugouEdition.CONCEPT to conceptJob.await(),
        )
        cached = map
        checkedAtMs = now
        preferred = chooseKugouEdition(map.getValue(KugouEdition.STANDARD), map.getValue(KugouEdition.CONCEPT))
        map
    }

    suspend fun pick(): KugouEdition {
        probe()
        return preferred ?: KugouEdition.STANDARD
    }

    fun markPreferred(edition: KugouEdition) {
        preferred = edition
        checkedAtMs = System.currentTimeMillis()
    }

    suspend fun isReachable(): Boolean = probe().values.any { it.ok }

    suspend fun <T : Any> withFallback(block: suspend (KugouEdition) -> T?): T? {
        val first = pick()
        val firstResult = try {
            block(first)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (firstResult != null) return firstResult
        val second = first.other()
        val secondResult = try {
            block(second)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (secondResult != null) markPreferred(second)
        return secondResult
    }

    companion object {
        private const val HEALTH_TTL_MS = 60_000L
    }
}

/** App 四档音质 → 酷狗接口认可的参数；自动档取最高并让服务端逐级降档。 */
internal fun kugouQualityParam(quality: String): String =
    when (quality.trim().lowercase(Locale.US)) {
        "flac", "lossless", "sq" -> "flac"
        "320", "320k", "high", "hq" -> "320"
        "128", "128k", "standard" -> "128"
        else -> "highest"
    }

/**
 * 酷狗播放直链原样保留 http/https。
 *
 * 概念版 CDN（`fs.youthandroid2.kugou.com`）不支持 HTTPS：证书域名不匹配，强行抬成
 * https 会握手失败放不出声；普通歌曲的 http 直链同样能正常返回音频。
 * 明文权限只对 `kugou.com` 域名放开，见 `res/xml/network_security_config.xml`。
 */
internal fun kugouStreamUrl(raw: String): String? {
    val value = raw.trim()
    return value.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}

/** 酷狗取链重试间隔：首次立即发，失败后隔 400ms、1s 各再试一次。 */
internal val KUGOU_LINK_RETRY_DELAYS_MS = longArrayOf(0L, 400L, 1_000L)

/** 酷狗取链单次读超时：后端整条取链最多等 18 秒兜底，给足余量拿到它的真实结果。 */
internal const val KUGOU_LINK_READ_TIMEOUT_MS = 25_000

/** 一次取链等了这么久还没结果（多半是超时/断网），就不再续试。 */
internal const val KUGOU_LINK_SLOW_ATTEMPT_MS = 12_000L

/** 重试总预算：超过这个时长直接收手，避免点歌长时间干等。 */
internal const val KUGOU_LINK_RETRY_BUDGET_MS = 30_000L

/**
 * 酷狗取链的「带重试取回」。
 *
 * 酷狗上游偶发超时/风控（后端按 424 返回）或链路抖动时，单次失败就直接弹
 * 「连不上服务器，检查下网络」太脆，这里按 [delaysMs] 最多试 3 次（失败后隔 400ms、1s）；
 * 总耗时控制在 [budgetMs] 内，某次请求等了超过 [slowAttemptMs] 就不再续试，免得点歌干等。
 *
 * [isReady] 判断响应体是否真的带了完整可播地址（非试听、http/https 直链）。
 * 返回第一份能用的响应体；都不行时返回最后一次拿到的响应体，交给调用方按取不到地址处理。
 */
internal suspend fun fetchKugouLinkBody(
    request: suspend () -> String?,
    isReady: (String) -> Boolean,
    delaysMs: LongArray = KUGOU_LINK_RETRY_DELAYS_MS,
    slowAttemptMs: Long = KUGOU_LINK_SLOW_ATTEMPT_MS,
    budgetMs: Long = KUGOU_LINK_RETRY_BUDGET_MS,
): String? {
    val startedAt = System.nanoTime()
    var lastBody: String? = null
    for ((attempt, delayMs) in delaysMs.withIndex()) {
        if (delayMs > 0) delay(delayMs)
        if (attempt > 0 && elapsedMs(startedAt) >= budgetMs) break
        val attemptStartedAt = System.nanoTime()
        val body = request()
        val cost = elapsedMs(attemptStartedAt)
        if (body != null) {
            lastBody = body
            if (isReady(body)) return body
        }
        if (cost >= slowAttemptMs) break
    }
    return lastBody
}

private fun elapsedMs(startedAtNs: Long): Long = (System.nanoTime() - startedAtNs) / 1_000_000

/** 酷狗识曲单次读超时：后端识曲最长等 30 秒兜底，客户端给足余量拿到它的真实结果。 */
internal const val KUGOU_RECOGNIZE_READ_TIMEOUT_MS = 35_000

/**
 * 两路并发、先出结果先用：听歌识曲同时打 QQ 与酷狗，谁先听出有效歌曲就用谁。
 *
 * [first] / [second] 同时在 [scope] 上起跑。先返回的一路非空 → 立即用它，另一路取消不再等
 * （两路都跑在阻塞 IO 上，取消打断不了已经发出去的请求，但不会拖住调用方）；
 * 先结束的一路是空结果（没听出来/失败）→ 继续等另一路；两路都没结果才返回 null。
 */
internal suspend fun <T : Any> raceFirstNonNull(
    scope: CoroutineScope,
    first: suspend () -> T?,
    second: suspend () -> T?,
): T? {
    val firstJob = scope.async { safeRecognizeCall(first) }
    val secondJob = scope.async { safeRecognizeCall(second) }
    return try {
        val (done, value) = select<Pair<Deferred<T?>, T?>> {
            firstJob.onAwait { firstJob to it }
            secondJob.onAwait { secondJob to it }
        }
        value ?: (if (done === firstJob) secondJob else firstJob).await()
    } finally {
        firstJob.cancel()
        secondJob.cancel()
    }
}

private suspend fun <T : Any> safeRecognizeCall(block: suspend () -> T?): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}