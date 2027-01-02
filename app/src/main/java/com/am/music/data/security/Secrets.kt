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
