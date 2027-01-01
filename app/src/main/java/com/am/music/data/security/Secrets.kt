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
