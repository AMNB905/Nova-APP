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
