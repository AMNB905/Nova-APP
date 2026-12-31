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
