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
