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
