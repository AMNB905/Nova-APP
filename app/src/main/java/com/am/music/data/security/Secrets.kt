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
