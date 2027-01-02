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
