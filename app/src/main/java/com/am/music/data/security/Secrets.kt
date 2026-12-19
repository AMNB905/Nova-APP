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
    private const val PATHS_BLOB = "/mak0wox5H5sym8uKXAEc6+FWwaOtx/GfRnIvDlHTbQQZcifapcN/T4we0H7QASlvOwg0ZHAezmkfXSbKmGD+TAAn0ASj0MajndX8TfpqJy4YEhhCcJUvDBtipr8XfALsIh+ThZDYq2yXw+0U0mUL4czPiLgJRZDHOQjNEKtAtAffo7DT1e7G8SLA9s5QUCiAxPB45bP8qOJ9/TxCF3yXdhEGw3EmJVRWps+pCfwVdbF+iz70kwUysIGq0+MH2eTYqJEG8iKbdIc69PTvxhIEmx1cP+1rP1GrOMP4/0tG9M2hmOHpj99j84/vX3iuxu1hGY/0Tu/mnNvLPww1a16X1vJ59URP3v4SX5QOE/Y4SxAu2G7EVvmahQIoSf7lSun5eIBQsVQ+oqx+6Pv3IY1xmQDHyNkJi9h6+hTG9A8duNq+9RIVeb8AqXnzNINe2fXMN1ZQ9rsm/Q+2cY+7qOda14A5zu8T5svH8wOnB2TAlGIlndlj/6XlI+JlxcwoU9D1ufwfqO+QWoWvBWChPoZeG9TEqx5F3SdyUQwddWaAiFIpDWuTUiM2VwsPfE430BKgt741sam7p3GDgEJ6TIYaFvfSDoGp7c4fLa4XdmEv8CyyvnNWOKfsPVlu9NFwpyyX6fRzzodbLcBYiOl8sSIxKaRMXFVDLxsG2O7nhwXheZb5LkrbrsimLv1yIZYWgmGpT5OXt6yu3Nlochkoh+74vCMLREJWl3qEb9D47b9K17n3f8zMiTkl1otIQrMcFQ6uteNjpy5ZWh0Sb0BIaqgP1/wIBrAe8Cg/5GTlyCjuwKI0TPGb9AoBce/l3ahxfhU4RylveAuqPmoYc8Jl1ih6uvvT/rWKOUMs1dE4UEtkAd9iRcZZoVH9o3KgQi02ICxwv/HnQRZ0TesOSwIDbSLnO+2DxqDJpRoPpQxnwIaIWz5YDDRLyvUEtMcJfmdAo4yWeIDS3BgpetRAdZii0NI3Hko1BM9sQYxeruGey7Z6vk1cxPvOAf1o1KR6//koP7G1TreAaL+BpVOpGSNLbk9k3e/AiMhHb/a5hn0cpGr0EHXXM3pvH6oN1ToReakICw2FskZCJ0E5b92tknYPvrtOnvro9DGCY/z+sQMRMffdPl2tgBVz7wHXywzA9SuWfpBf9bwJvT0Y0WI5ZblKe+FuI114Q1iiBMhWQ/GEe6iBirj15vpwg0PvhmWblDknG5l2z26NPGlwVMqzxSjY2qxBM+HfheX/oqED4pDX8GQZSjEWzTJJ9td5XkmW2k0EpnYCf/cTXlIXalOhSXOtHm5nHS+EeLALhv08AuKZ1p91eYn3nkA6tAIFlt8pthZAgXUiiVebAJS2oTyeqB3WCSAToM4VKCH20xp5dmru8DUiCOa7xSBd1IEIv+//5bK/IS+CFSOjqG1hjcII/OJKWqQHGVMox6IMTkX3bb6N8dBtaPWKgrDmV8m3I85splkDzE6LN6USj/ZQWaxQG8hf12+2r3pGi2IDZRzPjAtFFRYLjw+BkxDFgsjgxnc/6/5ivoNYKLx8pAbpFFRfA37NrqjwIy4M5wUCkNnqPS9s0XXMJBTxZbe/egfelEr68g94FwIU2UhFCI7JlMDhs0rdRcJ+bJ2hnh1SKUGC+X5ppSJDGfyXSrwQHI519mhRywMCnkAlZkcIyouWeBiDPp7Z6ZiDf9ZEudSIl8BTY3ri0yOhoz+qBYxb4ZzDFBgqH74eyiHEM3x/hJlNpTaQCM30zrcjnSf4Gf2e6OJTpUQgoCPAaR4sqZ+CBN8aq3dP1j8Mn3RBIpQkcuRgj/X9pt6TzkDkus6bfRRbXmMwxaBcMqjnanazpk/UySL20InkroAtmTVFdPRxPAnvZLLbTd3V+p0UNDiXGYrjztTiCEmCI8ywMGEa+LX2zPig7g7mMTU7efDv6gHv0ZQRe2S2wvtntoFH8HtEaByw0LM"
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
