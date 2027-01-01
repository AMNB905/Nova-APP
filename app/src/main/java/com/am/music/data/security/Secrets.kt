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
