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
