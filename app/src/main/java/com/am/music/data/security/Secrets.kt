package com.am.music.data.security

import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * 接口地址、keyId、主密钥的「不明文」存放处。
 *
 * 现实前提：客户端代码只要被完整逆向，任何**随包分发**的密钥最终都能被取出，
 * 所以这里不假装能做到「不可提取」，只做两件有实际效果的事：
 *
 * 1. dex 里搜不到 `xiaorou.top`、那串 64 位密钥、`k2` 这类特征串——
 *    `strings`、jadx 全文搜索、崩溃日志里都拿不到现成答案；
 * 2. 解出来要跑一遍「按索引重排种子 → 逐条加盐派生密钥 → AES 解包」，
 *    必须读懂代码并动态跟进，成本远高于 grep。
 *
 * 真正的防线在服务端：票据绑定设备、激活有配额、可一键吊销、有审计日志。
 * 即密钥被挖出来也不等于能刷量——能不能用是服务端说了算。
 *
 * 每个 blob = base64(salt8 || AES-256-ECB/PKCS7(sha256(seed + salt)))
 */
internal object Secrets {

    private val SEED_PARTS = arrayOf(
        "b8e4", "3c7a", "d1f9", "56ab", "0e2d", "9f4c", "7a15", "e30b",
    )
    private val SEED_ORDER = intArrayOf(5, 2, 7, 0, 4, 1, 6, 3)

    private const val BASE_URL_BLOB = "BMdEvDf3RXXAV73Cmd+P07uXY2R9+Hhq0t4eige5SN4wv4KMtQaznQ=="
    private const val KEY_ID_BLOB = "XYH3CivkkTdU+bk4XSvGyOJbZpFAXKX2"
    private const val PATHS_BLOB = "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"
    private const val APP_SECRET_BLOB = "MeC3TYoSxW/GoiR7AVNOLWwbBv07YqeMTewjwpTCssd/vXRkRuubQ6LSUiGNfHJ/w+yTatl40/uw7NEPBX/YaSYPgGgQ40E/9LBqLJA+//pOiJ+GtTblnQ=="

    private val seed: ByteArray by lazy {
        val joined = buildString {
            for (index in SEED_ORDER) append(SEED_PARTS[index])
            append("|am|core")
        }
        MessageDigest.getInstance("SHA-256").digest(joined.toByteArray(Charsets.UTF_8))
    }

    val baseUrl: String by lazy { open(BASE_URL_BLOB) }
    val keyId: String by lazy { open(KEY_ID_BLOB) }
    val appSecret: String by lazy { open(APP_SECRET_BLOB) }

    /**
     * 接口路径表：`p01=qq/api/search` 这种「短 ID → 真实路径」的整表密文。
     *
     * 为什么连路径也藏：域名藏住了，但 `qq/api/search` 这种串留在 dex 里，
     * 逆向的人只要拿到域名就能把整套接口拼出来。改成表之后，dex 里只剩 `p01` 这类
     * 无语义短键，真实路径只在运行期内存里出现（可读进程内存的人仍然能拿到，
     * 但那已经需要 ptrace / 内存 dump，不再是 `strings` 级别的成本）。
     *
     * **加新接口时**：往表里追加 `pNN=真实路径`，重新加密整表替换 [PATHS_BLOB]，
     * 再在调用处用 `Secrets.path("pNN")`。
     */
    private val paths: Map<String, String> by lazy {
        open(PATHS_BLOB)
            .lineSequence()
            .mapNotNull { line ->
                val at = line.indexOf('=')
                if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim()
            }
            .toMap()
    }

    fun path(id: String): String = paths[id] ?: id

    private fun open(blob: String): String {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        val salt = raw.copyOfRange(0, 8)
        val body = raw.copyOfRange(8, raw.size)
        val key = MessageDigest.getInstance("SHA-256").digest(seed + salt)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }
}
