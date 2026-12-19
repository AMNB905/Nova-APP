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
